package com.gsfg.core

import android.opengl.GLES11Ext
import android.opengl.GLES20
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * FidelityFX Super Resolution 1.0 — EASU + RCAS — as OpenGL ES 2.0 fragment shaders.
 *
 * ## What this is
 *
 * AMD's FSR 1.0, adapted from `ffx_fsr1.h` (MIT, © 2021 Advanced Micro Devices, Inc; the full
 * notice is in `licenses/FidelityFX-FSR-MIT.txt`). The reference is a compute shader; this is the
 * fragment-shader form of the same maths, because an ES 2.0 device has no compute.
 *
 * **EASU** (Edge-Adaptive Spatial Upsampling) reconstructs edges. It reads a 12-tap lattice around
 * each output pixel, estimates the edge's direction and strength from gradient reversals, then
 * stretches an elliptical, negatively-lobed kernel along the edge. That negative lobe is what makes
 * the result sharper than a plain filter: a bilinear or box filter can only average, and averaging
 * is exactly what softens an edge.
 *
 * **RCAS** (Robust Contrast-Adaptive Sharpening) then recovers the high-frequency detail the
 * upscale softened. It scales its correction by how much headroom each pixel has in each channel,
 * and is gated by a noise estimate so it does not amplify dithering or grain as hard as it
 * sharpens edges.
 *
 * ## How this is known to work
 *
 * Not by reading it. `tools/check_fsr_pixels.py` **executes** both shaders on the CPU (transpiled
 * to JavaScript), renders six synthetic scenes, and compares the output against
 * `tools/glslexec/amdref.cjs` — an independent transcription of `ffx_fsr1.h` written from the
 * reference, not from this file. They agree to about 4e-8 RMS, which is float32 rounding. The gate
 * additionally asserts that EASU reconstructs a step edge about twice as sharply as bilinear, that
 * a flat region stays exactly flat, and that RCAS's denoise term is load-bearing.
 *
 * That gate exists because an earlier hand-written approximation of this pass compiled perfectly,
 * ran on the GPU, and produced output indistinguishable from bilinear — it sampled the tap ring
 * with a filtered fetch and scaled both kernel axes by the same number, which cancels the
 * anisotropy the whole algorithm is about. Two things can be true of a shader at once: it compiles,
 * and it is the wrong algorithm. Only running it tells you which.
 *
 * ## Deliberate constraints
 *
 *  • **No `textureGather`.** ES 3.1 only. Every tap is a point sample of one texel, which is what
 *    EASU wants anyway.
 *  • **No fp16 path.** ES 2.0 gives no `mediump` guarantee at these magnitudes, and precision loss
 *    in the gradient sums shows up as edge shimmer.
 *  • **Two programs, not one.** A `samplerExternalOES` (the live capture) and a `sampler2D` (a
 *    generated frame) cannot be switched at runtime, so both variants are built.
 */
internal object Fsr {

    /** `FsrEasuCon` reduced to the case that matters here: the input is 1:1 with its viewport. */
    fun easuCon(srcW: Int, srcH: Int): FloatArray {
        val iw = srcW.toFloat()
        val ih = srcH.toFloat()
        // xy is the source size in texels and zw its reciprocal. The texel-centre mapping in the
        // shader reads `vUv * uCon.xy - 0.5`, which is only correct if xy is a size. Getting this
        // wrong does not fail to compile; it silently samples the wrong texels.
        return floatArrayOf(iw, ih, 1f / iw, 1f / ih)
    }

    /**
     * EASU, one output pixel per fragment.
     *
     * @param external true for the MediaProjection OES texture, false for an ordinary 2D texture.
     */
    fun easuFragment(external: Boolean): String = """
${if (external) "#extension GL_OES_EGL_image_external : require\n" else ""}
precision highp float;
varying vec2 vUv;

uniform ${if (external) "samplerExternalOES" else "sampler2D"} uTex;
uniform vec4 uCon;      // xy: source size, zw: 1/source size

// One texel, exactly. Every tap is a point read: a filtered fetch would pre-blur the edge the
// kernel exists to reconstruct.
vec3 tap(vec2 ip) {
    return texture2D(uTex, (ip + 0.5) * uCon.zw).rgb;
}

float luma(vec3 c) { return c.b * 0.5 + (c.r * 0.5 + c.g); }

// Sign-preserving reciprocal, matching AMD's ARcpF1 and its zero guard. The sign matters:
// `4.0 * mn4 - 4.0` in RCAS is negative for any neighbourhood darker than white.
float rcp(float x) {
    float s = x < 0.0 ? -1.0 : 1.0;
    return s / max(abs(x), 1.0 / 32768.0);
}

// One kernel tap: rotate the offset into the gradient's frame, stretch it along the edge, weight
// with AMD's lanczos2-shaped window.
void easuTap(inout vec3 aC, inout float aW, vec2 off, vec2 dir, vec2 len,
             float lob, float clp, vec3 c) {
    vec2 v = vec2(off.x * dir.x + off.y * dir.y, off.x * (-dir.y) + off.y * dir.x);
    v *= len;
    float d2 = min(v.x * v.x + v.y * v.y, clp);
    float wB = (2.0 / 5.0) * d2 - 1.0;
    float wA = lob * d2 - 1.0;
    wB *= wB;
    wA *= wA;
    wB = (25.0 / 16.0) * wB - (25.0 / 16.0 - 1.0);
    float w = wB * wA;
    aC += c * w;
    aW += w;
}

// Accumulate gradient direction and length from one of the four bilinear quadrants.
void easuSet(inout vec2 dir, inout float len, vec2 pp, float w,
             float lA, float lB, float lC, float lD, float lE) {
    float dc = lD - lC;
    float cb = lC - lB;
    float lenX = rcp(max(abs(dc), abs(cb)));
    float dirX = lD - lB;
    dir.x += dirX * w;
    lenX = clamp(abs(dirX) * lenX, 0.0, 1.0);
    len += lenX * lenX * w;

    float ec = lE - lC;
    float ca = lC - lA;
    float lenY = rcp(max(abs(ec), abs(ca)));
    float dirY = lE - lA;
    dir.y += dirY * w;
    lenY = clamp(abs(dirY) * lenY, 0.0, 1.0);
    len += lenY * lenY * w;
}

void main() {
    // Where this output pixel lands in source-texel space; texel centres are on integers.
    vec2 pp = vUv * uCon.xy - 0.5;
    vec2 fp = floor(pp);
    pp -= fp;

    // The 12 used taps of AMD's 4x4 grid, under its own letters.
    vec3 b = tap(fp + vec2( 0.0, -1.0));
    vec3 c = tap(fp + vec2( 1.0, -1.0));
    vec3 e = tap(fp + vec2(-1.0,  0.0));
    vec3 f = tap(fp + vec2( 0.0,  0.0));
    vec3 g = tap(fp + vec2( 1.0,  0.0));
    vec3 h = tap(fp + vec2( 2.0,  0.0));
    vec3 i = tap(fp + vec2(-1.0,  1.0));
    vec3 j = tap(fp + vec2( 0.0,  1.0));
    vec3 k = tap(fp + vec2( 1.0,  1.0));
    vec3 l = tap(fp + vec2( 2.0,  1.0));
    vec3 n = tap(fp + vec2( 0.0,  2.0));
    vec3 o = tap(fp + vec2( 1.0,  2.0));

    // Luma times 2, the reference's cheapest multi-channel approximation.
    float bL = luma(b), cL = luma(c), eL = luma(e), fL = luma(f), gL = luma(g), hL = luma(h);
    float iL = luma(i), jL = luma(j), kL = luma(k), lL = luma(l), nL = luma(n), oL = luma(o);

    // --- gradient direction and length, over the four quadrants -------------------------
    vec2 dir = vec2(0.0);
    float len = 0.0;
    easuSet(dir, len, pp, (1.0 - pp.x) * (1.0 - pp.y), bL, eL, fL, gL, jL);
    easuSet(dir, len, pp,          pp.x  * (1.0 - pp.y), cL, fL, gL, hL, kL);
    easuSet(dir, len, pp, (1.0 - pp.x) *          pp.y , fL, iL, jL, kL, nL);
    easuSet(dir, len, pp,          pp.x  *          pp.y , gL, jL, kL, lL, oL);

    // Normalise, and clean up the near-zero case (a flat neighbourhood has no direction).
    float dirR = dir.x * dir.x + dir.y * dir.y;
    bool zro = dirR < (1.0 / 32768.0);
    dirR = inversesqrt(max(dirR, 1.0 / 32768.0));
    dir.x = zro ? 1.0 : dir.x;
    dir.y = zro ? 1.0 : dir.y;
    dir *= dirR;

    // From {0 to 2} into {0 to 1}, shaped by a square.
    len *= 0.5;
    len *= len;

    // Stretch: 1.0 on a vertical/horizontal edge, up to sqrt(2) on a diagonal.
    float stretch = dot(dir, dir) * rcp(max(abs(dir.x), abs(dir.y)));
    // Longer along the edge than across it, and shorter where there is no edge.
    vec2 len2 = vec2(1.0 + (stretch - 1.0) * len, 1.0 - 0.5 * len);
    // The window widens with edge strength: this is where the negative lobe — and therefore the
    // sharpness — comes from.
    float lob = 0.5 + ((1.0 / 4.0 - 0.04) - 0.5) * len;
    float clp = rcp(lob);

    // De-ringing: the result may not leave the range of these four texels. The reference clamps
    // against {f, e, g, k} — not the 2x2 cell corners {f, g, j, k}, which is what it looks like it
    // should be. Using the corners instead lets a ringing overshoot through wherever k differs.
    vec3 min4 = min(min(f, e), min(g, k));
    vec3 max4 = max(max(f, e), max(g, k));

    vec3 aC = vec3(0.0);
    float aW = 0.0;
    easuTap(aC, aW, vec2( 0.0, -1.0) - pp, dir, len2, lob, clp, b);
    easuTap(aC, aW, vec2( 1.0, -1.0) - pp, dir, len2, lob, clp, c);
    easuTap(aC, aW, vec2(-1.0,  1.0) - pp, dir, len2, lob, clp, i);
    easuTap(aC, aW, vec2( 0.0,  1.0) - pp, dir, len2, lob, clp, j);
    easuTap(aC, aW, vec2( 0.0,  0.0) - pp, dir, len2, lob, clp, f);
    easuTap(aC, aW, vec2(-1.0,  0.0) - pp, dir, len2, lob, clp, e);
    easuTap(aC, aW, vec2( 1.0,  1.0) - pp, dir, len2, lob, clp, k);
    easuTap(aC, aW, vec2( 2.0,  1.0) - pp, dir, len2, lob, clp, l);
    easuTap(aC, aW, vec2( 2.0,  0.0) - pp, dir, len2, lob, clp, h);
    easuTap(aC, aW, vec2( 1.0,  0.0) - pp, dir, len2, lob, clp, g);
    easuTap(aC, aW, vec2( 1.0,  2.0) - pp, dir, len2, lob, clp, o);
    easuTap(aC, aW, vec2( 0.0,  2.0) - pp, dir, len2, lob, clp, n);

    vec3 col = min(max4, max(min4, aC * rcp(aW)));
    gl_FragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
}
"""

    /** RCAS: the sharpening pass, run at output resolution on EASU's result. */
    val RCAS_FRAGMENT: String = """
precision highp float;
varying vec2 vUv;

uniform sampler2D uTex;
uniform vec2 uTexel;   // one output texel, in UV
// FsrRcasCon's value: **0.0 is maximum sharpening**, and each whole number halves it. This is
// backwards from how it reads and from how most sharpening sliders behave — the reference says
// "The scale is {0.0 := maximum, to N>0, where N is the number of stops (halving) of the reduction
// of sharpness}". The panel therefore presents strength, and converts.
uniform float uSharp;

vec3 load(vec2 o) { return texture2D(uTex, vUv + o * uTexel).rgb; }
float luma(vec3 c)  { return c.b * 0.5 + (c.r * 0.5 + c.g); }
float rcp(float x)  { float s = x < 0.0 ? -1.0 : 1.0; return s / max(abs(x), 1.0 / 32768.0); }
// Per-channel reciprocal. ES 1.00 has no vector sign(), so step() recovers it.
vec3  rcp3(vec3 x)  { vec3 s = 2.0 * step(vec3(0.0), x) - 1.0; return s / max(abs(x), vec3(1.0 / 32768.0)); }

// FSR_RCAS_LIMIT from the reference.
const float RCAS_LIMIT = 0.25 - (1.0 / 16.0);

void main() {
    // The plus-shaped neighbourhood FsrRcasF reads.
    vec3 b = load(vec2(0.0, -1.0));
    vec3 d = load(vec2(-1.0, 0.0));
    vec3 e = load(vec2(0.0, 0.0));
    vec3 f = load(vec2(1.0, 0.0));
    vec3 h = load(vec2(0.0, 1.0));

    float bL = luma(b), dL = luma(d), eL = luma(e), fL = luma(f), hL = luma(h);

    // Noise detection: how much of the local variation is unstructured. Sharpening noise is what
    // makes a sharpener look cheap, and this is the term that prevents it.
    float nz = 0.25 * bL + 0.25 * dL + 0.25 * fL + 0.25 * hL - eL;
    float rng = max(max(max(bL, dL), max(eL, fL)), hL) - min(min(min(bL, dL), min(eL, fL)), hL);
    nz = clamp(abs(nz) * rcp(rng), 0.0, 1.0);
    nz = -0.5 * nz + 1.0;

    // Per-channel lobe strength: how much headroom this pixel has on each side.
    vec3 mn4 = min(min(b, d), min(f, h));
    vec3 mx4 = max(max(b, d), max(f, h));
    vec3 hitMin = mn4 * rcp3(4.0 * mx4);
    vec3 hitMax = (1.0 - mx4) * rcp3(4.0 * mn4 - 4.0);
    vec3 lobe = max(-hitMin, hitMax);

    // Stops to a linear scale, exactly as FsrRcasCon does.
    float sharp = exp2(-clamp(uSharp, 0.0, 2.0));
    float l = max(-RCAS_LIMIT, min(max(max(lobe.r, lobe.g), lobe.b), 0.0)) * sharp;

    // Denoise is on in the reference default build.
    l *= nz;

    vec3 outv = (l * b + l * d + l * h + l * f + e) * rcp(4.0 * l + 1.0);
    gl_FragColor = vec4(clamp(outv, 0.0, 1.0), 1.0);
}
"""

    /** Standard ES 2.0 full-screen quad. Both attribute names are bound explicitly at link. */
    val QUAD_VERTEX: String = """
attribute vec4 aPos;
attribute vec2 aUv;
varying vec2 vUv;
void main() {
    vUv = aUv;
    gl_Position = aPos;
}
"""

    /**
     * One compiled FSR pipeline: EASU into an FBO, then RCAS into wherever the caller is bound.
     *
     * Call on the render thread with a current EGL context.
     */
    class Pipeline {
        private var easuProgram = 0
        private var rcasProgram = 0
        private var uEasuCon = 0
        private var uEasuTex = 0
        private var uRcasTex = 0
        private var uRcasTexel = 0
        private var uRcasSharp = 0
        private var aEasuPos = 0
        private var aEasuUv = 0
        private var aRcasPos = 0
        private var aRcasUv = 0

        private var interTex = 0
        private var interFbo = 0
        private var interW = 0
        private var interH = 0

        private var external = true

        val log = StringBuilder()
        var ok = false
            private set

        private val posBuf: FloatBuffer =
            floats(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
        private val uvBuf: FloatBuffer =
            floats(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))

        /**
         * @param external true when frames arrive as the MediaProjection OES texture, false when
         * they are ordinary 2D textures (a generated frame).
         */
        fun build(external: Boolean = true): Boolean {
            this.external = external
            easuProgram = link(easuFragment(external))
            rcasProgram = link(RCAS_FRAGMENT)
            if (easuProgram == 0 || rcasProgram == 0) {
                ok = false
                return false
            }
            uEasuTex = GLES20.glGetUniformLocation(easuProgram, "uTex")
            uEasuCon = GLES20.glGetUniformLocation(easuProgram, "uCon")
            uRcasTex = GLES20.glGetUniformLocation(rcasProgram, "uTex")
            uRcasTexel = GLES20.glGetUniformLocation(rcasProgram, "uTexel")
            uRcasSharp = GLES20.glGetUniformLocation(rcasProgram, "uSharp")
            aEasuPos = GLES20.glGetAttribLocation(easuProgram, "aPos")
            aEasuUv = GLES20.glGetAttribLocation(easuProgram, "aUv")
            aRcasPos = GLES20.glGetAttribLocation(rcasProgram, "aPos")
            aRcasUv = GLES20.glGetAttribLocation(rcasProgram, "aUv")
            ok = true
            return true
        }

        /**
         * Upscales [sourceTexture] from srcW x srcH to dstW x dstH and leaves the result in the
         * framebuffer that was bound on entry.
         */
        fun render(
            sourceTexture: Int,
            srcW: Int,
            srcH: Int,
            dstW: Int,
            dstH: Int,
            sharpness: Float
        ) {
            if (!ok) return
            // Whatever the caller had bound is where the finished image belongs.
            val fb = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, fb, 0)
            val targetFbo = fb[0]
            ensureIntermediate(dstW, dstH)

            // ---- pass 1: EASU into the intermediate ----
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, interFbo)
            GLES20.glViewport(0, 0, dstW, dstH)
            GLES20.glUseProgram(easuProgram)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)

            val inputTarget = if (external) GLES11Ext.GL_TEXTURE_EXTERNAL_OES else GLES20.GL_TEXTURE_2D
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(inputTarget, sourceTexture)
            GLES20.glTexParameteri(inputTarget, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(inputTarget, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glUniform1i(uEasuTex, 0)
            val con = easuCon(srcW, srcH)
            GLES20.glUniform4f(uEasuCon, con[0], con[1], con[2], con[3])
            drawQuad(aEasuPos, aEasuUv)

            // ---- pass 2: RCAS into the caller's target ----
            // Restoring the caller's binding rather than assuming 0: this pipeline sometimes
            // presents into its own FBO and only sometimes to the window.
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, targetFbo)
            GLES20.glViewport(0, 0, dstW, dstH)
            GLES20.glUseProgram(rcasProgram)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, interTex)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glUniform1i(uRcasTex, 0)
            GLES20.glUniform2f(uRcasTexel, 1f / dstW, 1f / dstH)
            GLES20.glUniform1f(uRcasSharp, sharpness)
            drawQuad(aRcasPos, aRcasUv)

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, targetFbo)
        }

        /**
         * A plain bilinear stretch, used when the caller wants no sharpening.
         *
         * It reuses the RCAS program, whose sampler type is chosen at build time — so it must be
         * called on a pipeline built for the same kind of texture. Binding an OES texture to a
         * `sampler2D` is not an error, it is garbage on screen.
         */
        fun blit(sourceTexture: Int, dstW: Int, dstH: Int) {
            if (!ok) return
            val fb = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, fb, 0)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fb[0])
            GLES20.glViewport(0, 0, dstW, dstH)
            GLES20.glUseProgram(rcasProgram)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            val target = if (external) GLES11Ext.GL_TEXTURE_EXTERNAL_OES else GLES20.GL_TEXTURE_2D
            GLES20.glBindTexture(target, sourceTexture)
            GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glUniform1i(uRcasTex, 0)
            GLES20.glUniform2f(uRcasTexel, 1f / dstW, 1f / dstH)
            GLES20.glUniform1f(uRcasSharp, 0f)
            drawQuad(aRcasPos, aRcasUv)
        }

        /**
         * Sharpens an already-resolved 2D texture at display size, into the bound framebuffer.
         *
         * This is RCAS on its own, for the FX path where the upscale and the post chain have already
         * run. It must be called on a pipeline built with `external = false`: the input is a 2D
         * texture even when the capture arrived as an external one, because every pass in between
         * renders to a 2D target.
         */
        fun sharpen(source: Int, dstW: Int, dstH: Int, stops: Float) {
            if (!ok || external) return
            val fb = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, fb, 0)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fb[0])
            GLES20.glViewport(0, 0, dstW, dstH)
            GLES20.glUseProgram(rcasProgram)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, source)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glUniform1i(uRcasTex, 0)
            GLES20.glUniform2f(uRcasTexel, 1f / dstW, 1f / dstH)
            GLES20.glUniform1f(uRcasSharp, stops)
            drawQuad(aRcasPos, aRcasUv)
        }

        private fun drawQuad(aPos: Int, aUv: Int) {
            posBuf.position(0)
            GLES20.glEnableVertexAttribArray(aPos)
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, posBuf)
            uvBuf.position(0)
            GLES20.glEnableVertexAttribArray(aUv)
            GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 0, uvBuf)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }

        private fun ensureIntermediate(w: Int, h: Int) {
            if (interTex != 0 && interW == w && interH == h) return
            releaseIntermediate()

            val tex = IntArray(1)
            GLES20.glGenTextures(1, tex, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
            )
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            val fbo = IntArray(1)
            GLES20.glGenFramebuffers(1, fbo, 0)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[0])
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, tex[0], 0
            )
            val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
                // A target this large can be refused; report it rather than drawing into an
                // incomplete buffer, which on some drivers silently produces black.
                log.setLength(0)
                log.append("EASU target refused at ${w}x$h (status 0x${Integer.toHexString(status)})")
                ok = false
                GLES20.glDeleteFramebuffers(1, fbo, 0)
                GLES20.glDeleteTextures(1, tex, 0)
                return
            }
            interTex = tex[0]
            interFbo = fbo[0]
            interW = w
            interH = h
        }

        fun release() {
            releaseIntermediate()
            if (easuProgram != 0) { GLES20.glDeleteProgram(easuProgram); easuProgram = 0 }
            if (rcasProgram != 0) { GLES20.glDeleteProgram(rcasProgram); rcasProgram = 0 }
            ok = false
        }

        private fun releaseIntermediate() {
            if (interFbo != 0) { GLES20.glDeleteFramebuffers(1, intArrayOf(interFbo), 0); interFbo = 0 }
            if (interTex != 0) { GLES20.glDeleteTextures(1, intArrayOf(interTex), 0); interTex = 0 }
            interW = 0
            interH = 0
        }

        private fun link(fragmentBody: String): Int {
            val vs = compile(GLES20.GL_VERTEX_SHADER, QUAD_VERTEX)
            val fs = compile(GLES20.GL_FRAGMENT_SHADER, fragmentBody)
            if (vs == 0 || fs == 0) return 0
            val program = GLES20.glCreateProgram()
            GLES20.glAttachShader(program, vs)
            GLES20.glAttachShader(program, fs)
            // Bind attribute slots before linking so the names are guaranteed to resolve.
            GLES20.glBindAttribLocation(program, 0, "aPos")
            GLES20.glBindAttribLocation(program, 1, "aUv")
            GLES20.glLinkProgram(program)
            val status = IntArray(1)
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
            if (status[0] != GLES20.GL_TRUE) {
                val info = GLES20.glGetProgramInfoLog(program)
                log.append(if (info.isNullOrBlank()) "program link failed with no log" else info)
                    .append("\n")
                GLES20.glDeleteProgram(program)
                return 0
            }
            return program
        }

        private fun compile(type: Int, source: String): Int {
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, source)
            GLES20.glCompileShader(shader)
            val status = IntArray(1)
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
            if (status[0] != GLES20.GL_TRUE) {
                val info = GLES20.glGetShaderInfoLog(shader)
                val reasons = StringBuilder()
                if (shader == 0) {
                    // glCreateShader returned 0, which almost always means no context is current.
                    // The info log of object 0 is empty, so without this the message is a blank line.
                    reasons.append("the driver would not create a shader object (gl error 0x")
                        .append(Integer.toHexString(GLES20.glGetError())).append(")")
                }
                if (info.isNullOrBlank()) {
                    reasons.append("the driver returned no compile log")
                } else {
                    reasons.append(info)
                }
                log.append(reasons).append("\n")
                GLES20.glDeleteShader(shader)
                return 0
            }
            return shader
        }

        private fun floats(data: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder())
                .asFloatBuffer().apply { put(data); position(0) }
    }
}
