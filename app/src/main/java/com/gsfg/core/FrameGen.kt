package com.gsfg.core

import android.opengl.GLES11Ext
import android.opengl.GLES20
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Frame generation: a synthesised image between two rendered frames.
 *
 * ## What this is, stated plainly
 *
 * This is **motion-compensated interpolation**, not a neural network. It estimates a per-block motion
 * field between the previous frame and the current one, warps both toward the midpoint, and blends
 * by match confidence. On a moving camera it holds up; a large object moving over a static
 * background ghosts, which is the known weakness of every block-matching interpolator.
 *
 * It is **not** GameSir's GSFG. GSFG is a learned model shipped as Vulkan compute shaders with
 * half-precision weights baked into them. Those weights are GameSir's property; this project does
 * not have them, will not acquire them, and therefore does not use that name on screen. The panel
 * says "motion interpolation (not neural)" wherever this runs, and `tools/check_framegen.py` fails
 * the build if that wording disappears.
 *
 * ## Why optical flow rather than a learned model
 *
 * The frame has to be ready inside the display interval. Published mobile figures put neural video
 * interpolation at tens of milliseconds per frame at 480p — 319 ms/frame for a well-known ncnn RIFE
 * port — against a 16.7 ms budget that also has to contain the upscale and the present. Block
 * matching at reduced resolution costs a small fraction of that and degrades predictably: it loses
 * accuracy, it does not miss a deadline.
 *
 * ## Passes
 *
 *  1. **COPY** — snapshot the incoming frame (which may be an OES texture) into a 2D history pair.
 *  2. **DOWN** — both frames to `SAD_SCALE` resolution, as luma.
 *  3. **SEARCH** — one fragment *per block*: find the integer offset whose 3x3 reduced-luma patch
 *     best matches the previous frame. Output is the vector, packed into 0..1, plus the match error.
 *  4. **SYNTH** — warp both full-resolution frames by their share of the motion and blend.
 *
 * The motion texture is one texel per block, not per pixel. That is what keeps the search affordable
 * — a 9x9 window of 3x3 patches is 729 fetches, and paying that once per block instead of once per
 * reduced pixel is a factor of `BLOCK^2`. Synthesis then reads the field with linear filtering, so
 * the per-pixel vectors are smooth even though the field is coarse.
 */
internal object FrameGen {

    /** Motion is estimated at 1/SAD_SCALE resolution in each axis. 2 keeps 2-pixel motion visible. */
    const val SAD_SCALE = 2

    /** Search radius, in reduced-resolution pixels. Reaches +/- (SAD_SCALE * SEARCH_RADIUS) px. */
    const val SEARCH_RADIUS = 4

    /** Block size in reduced pixels. One motion vector is produced per block. */
    const val BLOCK = 4

    /** Reduced pixels covered by one motion texel. */
    const val BLOCK_SPAN = SAD_SCALE * BLOCK

    /**
     * A straight copy into the history texture.
     *
     * Two variants, because an ES 2.0 sampler type is fixed at compile time: the incoming frame is
     * normally a `samplerExternalOES` from MediaProjection, but a frame that came back out of this
     * pipeline is an ordinary `sampler2D`. Declaring `sampler2D` and binding an OES texture to it is
     * not a compile error and not a link error — it samples garbage on most drivers, so the variant
     * has to be chosen at build time rather than hoped for.
     */
    fun copyFragment(external: Boolean): String = """
${if (external) "#extension GL_OES_EGL_image_external : require\n" else ""}
precision highp float;
varying vec2 vUv;
uniform ${if (external) "samplerExternalOES" else "sampler2D"} uTex;
void main() {
    gl_FragColor = vec4(texture2D(uTex, vUv).rgb, 1.0);
}
"""

    /** Reduces a frame to matching resolution and converts it to luma in all three channels. */
    val DOWN_FRAGMENT: String = """
precision highp float;
varying vec2 vUv;
uniform sampler2D uTex;
void main() {
    // Luma, weighted as the FSR shaders weight it so both passes agree on brightness.
    vec3 c = texture2D(uTex, vUv).rgb;
    float l = c.b * 0.5 + (c.r * 0.5 + c.g);
    gl_FragColor = vec4(l, l, l, 1.0);
}
"""

    /**
     * The motion search: one fragment per block, so `vUv` already *is* this block's centre.
     *
     * The window is walked in order of increasing distance from zero. On a tie — a flat region,
     * where every offset matches equally well — the winner is then the zero vector, which means "no
     * motion" and is the only safe answer. Walking from the corner of the window instead wins with a
     * confident maximum-magnitude vector in every flat area of the screen.
     *
     * Only the *current* frame is offset by the candidate vector. Comparing both frames at the same
     * shifted position makes every candidate's difference identical — a motion search that can never
     * find motion, which still compiles, runs, and returns plausible-looking vectors.
     */
    val SEARCH_FRAGMENT: String = """
precision highp float;
varying vec2 vUv;
uniform sampler2D uPrev;    // previous frame, reduced, luma
uniform sampler2D uCur;     // current frame, reduced, luma
uniform vec2 uStep;         // one reduced-resolution texel, in UV
uniform float uRadius;      // search radius in reduced pixels

void main() {
    vec2 block = vUv;

    float best = 1e9;
    vec2 bestVec = vec2(0.0);

    // Rings outward from the centre. The bound is a literal because ES 1.00 requires constant loop
    // bounds; uRadius only gates which candidates are allowed.
    for (int ring = 0; ring <= 4; ring++) {
      for (int y = -4; y <= 4; y++) {
        for (int x = -4; x <= 4; x++) {
            int shell = max(abs(x), abs(y));
            if (shell != ring) continue;
            if (float(x * x + y * y) > uRadius * uRadius) continue;

            vec2 off = vec2(float(x), float(y)) * uStep;
            float d = 0.0;
            // 3x3 reduced-luma patch, centred on the block.
            for (int by = -1; by <= 1; by++) {
                for (int bx = -1; bx <= 1; bx++) {
                    vec2 base = block + vec2(float(bx), float(by)) * uStep;
                    d += abs(texture2D(uCur, base + off).r - texture2D(uPrev, base).r);
                }
            }
            // Strictly less than: on a tie the earlier candidate — nearer the centre — wins.
            if (d < best) {
                best = d;
                bestVec = vec2(float(x), float(y));
            }
        }
      }
    }

    // A vector in reduced pixels, packed to 0..1 so an RGBA8 target can hold it.
    vec2 packed = (bestVec + vec2(uRadius)) / (2.0 * uRadius);
    // Match error, normalised by the number of samples in the patch.
    gl_FragColor = vec4(packed, clamp(best / 9.0, 0.0, 1.0), 1.0);
}
"""

    /**
     * Synthesis at time `uT` between the two frames.
     *
     * Both frames are warped toward `uT` by their share of the motion. The blend weight comes from
     * the match error: a confident block interpolates at `uT`; an unconfident one falls back toward
     * the nearer original, which is a visible stutter rather than an invented image. Ghosting where
     * the fallback engages is expected and is why the panel says this is not neural.
     */
    val SYNTH_FRAGMENT: String = """
precision highp float;
varying vec2 vUv;
uniform sampler2D uPrev;
uniform sampler2D uCur;
uniform sampler2D uMotion;   // packed vectors + error, one texel per block
uniform vec2 uScale;         // reduced pixel -> UV, at output resolution
uniform float uT;            // 0..1 between prev and cur
uniform float uRadius;
uniform float uConfidence;   // error above which the warp is not trusted

void main() {
    // Linear filtering turns the per-block field into a per-pixel one.
    vec4 packed = texture2D(uMotion, vUv);
    vec2 motion = (packed.rg * 2.0 - 1.0) * uRadius;
    float err = packed.b;

    vec2 dUv = motion * uScale;

    vec3 a = texture2D(uPrev, clamp(vUv - dUv * uT, 0.0, 1.0)).rgb;
    vec3 b = texture2D(uCur,  clamp(vUv + dUv * (1.0 - uT), 0.0, 1.0)).rgb;

    float conf = clamp(1.0 - err / max(uConfidence, 1.0 / 255.0), 0.0, 1.0);
    float w = mix(step(0.5, uT), uT, conf);

    gl_FragColor = vec4(mix(a, b, w), 1.0);
}
"""

    /**
     * One frame generator at output resolution.
     *
     * Call [build] with a current EGL context, then [push] each real frame and [interpolate] for a
     * synthesised one. Everything must happen on the thread that owns the context.
     */
    class Engine(val width: Int, val height: Int) {
        private var copyOesProgram = 0
        private var copy2dProgram = 0
        private var copyActive = 0
        private var downProgram = 0
        private var searchProgram = 0
        private var synthProgram = 0

        private var aCopyPos = 0
        private var aCopyUv = 0
        private var uCopyTex = 0
        private var aDownPos = 0
        private var aDownUv = 0
        private var uDownTex = 0
        private var aSearchPos = 0
        private var aSearchUv = 0
        private var uSearchPrev = 0
        private var uSearchCur = 0
        private var uSearchStep = 0
        private var uSearchRadius = 0
        private var aSynthPos = 0
        private var aSynthUv = 0
        private var uSynthPrev = 0
        private var uSynthCur = 0
        private var uSynthMotion = 0
        private var uSynthScale = 0
        private var uSynthT = 0
        private var uSynthRadius = 0
        private var uSynthConfidence = 0

        private var prevTex = 0
        private var curTex = 0
        private var outTex = 0
        private var prevFbo = 0
        private var curFbo = 0
        private var outFbo = 0

        private var prevSmall = 0
        private var curSmall = 0
        private var motionTex = 0
        private var smallFboA = 0
        private var smallFboB = 0
        private var motionFbo = 0

        /** Reduced resolution, where the luma pair is matched. */
        private val reducedW = (width / SAD_SCALE).coerceAtLeast(BLOCK)
        private val reducedH = (height / SAD_SCALE).coerceAtLeast(BLOCK)

        /** One texel per block — the motion field's resolution. */
        private val blocksW = (reducedW / BLOCK).coerceAtLeast(1)
        private val blocksH = (reducedH / BLOCK).coerceAtLeast(1)

        val log = StringBuilder()
        var ok = false
            private set

        /** Frames synthesised so far, for the panel to report a measured number. */
        var generated = 0
            private set

        private var framesPushed = 0

        private val posBuf: FloatBuffer =
            floats(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
        private val uvBuf: FloatBuffer =
            floats(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))

        fun build(): Boolean {
            copyOesProgram = link(copyFragment(external = true))
            copy2dProgram = link(copyFragment(external = false))
            downProgram = link(DOWN_FRAGMENT)
            searchProgram = link(SEARCH_FRAGMENT)
            synthProgram = link(SYNTH_FRAGMENT)
            if (copyOesProgram == 0 || copy2dProgram == 0 || downProgram == 0 ||
                searchProgram == 0 || synthProgram == 0
            ) {
                ok = false
                return false
            }
            uCopyTex = GLES20.glGetUniformLocation(copyOesProgram, "uTex")
            uDownTex = GLES20.glGetUniformLocation(downProgram, "uTex")
            uSearchPrev = GLES20.glGetUniformLocation(searchProgram, "uPrev")
            uSearchCur = GLES20.glGetUniformLocation(searchProgram, "uCur")
            uSearchStep = GLES20.glGetUniformLocation(searchProgram, "uStep")
            uSearchRadius = GLES20.glGetUniformLocation(searchProgram, "uRadius")
            uSynthPrev = GLES20.glGetUniformLocation(synthProgram, "uPrev")
            uSynthCur = GLES20.glGetUniformLocation(synthProgram, "uCur")
            uSynthMotion = GLES20.glGetUniformLocation(synthProgram, "uMotion")
            uSynthScale = GLES20.glGetUniformLocation(synthProgram, "uScale")
            uSynthT = GLES20.glGetUniformLocation(synthProgram, "uT")
            uSynthRadius = GLES20.glGetUniformLocation(synthProgram, "uRadius")
            uSynthConfidence = GLES20.glGetUniformLocation(synthProgram, "uConfidence")
            aCopyPos = GLES20.glGetAttribLocation(copyOesProgram, "aPos")
            aCopyUv = GLES20.glGetAttribLocation(copyOesProgram, "aUv")
            aDownPos = GLES20.glGetAttribLocation(downProgram, "aPos")
            aDownUv = GLES20.glGetAttribLocation(downProgram, "aUv")
            aSearchPos = GLES20.glGetAttribLocation(searchProgram, "aPos")
            aSearchUv = GLES20.glGetAttribLocation(searchProgram, "aUv")
            aSynthPos = GLES20.glGetAttribLocation(synthProgram, "aPos")
            aSynthUv = GLES20.glGetAttribLocation(synthProgram, "aUv")
            if (!allocate()) {
                ok = false
                return false
            }
            ok = true
            return true
        }

        /**
         * Pushes a new frame in; the previous frame becomes `prev`.
         *
         * [sourceTexture] may be an OES texture (straight from capture) or a 2D one. Both are copied
         * into `curTex`, so the rest of the pipeline only ever sees 2D textures.
         */
        fun push(sourceTexture: Int, external: Boolean) {
            if (!ok) return
            val bound = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, bound, 0)

            val swapTex = prevTex
            prevTex = curTex
            curTex = swapTex
            val swapFbo = prevFbo
            prevFbo = curFbo
            curFbo = swapFbo

            // Pick the program whose sampler type matches the texture actually being bound.
            copyActive = if (external) copyOesProgram else copy2dProgram
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, curFbo)
            GLES20.glViewport(0, 0, width, height)
            GLES20.glUseProgram(copyActive)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            val target = if (external) GLES11Ext.GL_TEXTURE_EXTERNAL_OES else GLES20.GL_TEXTURE_2D
            GLES20.glBindTexture(target, sourceTexture)
            GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glUniform1i(uCopyTex, 0)
            drawQuad(aCopyPos, aCopyUv)

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, bound[0])
            framesPushed++
        }

        /** True once two frames have been pushed. */
        fun hasPair(): Boolean = ok && framesPushed >= 2

        /**
         * The two most recent real frames, newest last.
         *
         * Exposed because the neural path needs the same pair the motion search uses, and copying
         * them again would mean a second full-resolution copy per frame for no benefit. Returns
         * (0, 0) before there is a pair.
         */
        fun latestPair(): Pair<Int, Int> = if (hasPair()) Pair(prevTex, curTex) else Pair(0, 0)

        /**
         * Renders the frame at time [t] between the two most recent frames.
         *
         * @return the texture holding it, or 0 if there is not yet a pair.
         */
        fun interpolate(t: Float): Int {
            if (!ok || framesPushed < 2) return 0
            val bound = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, bound, 0)

            downTo(prevTex, smallFboA)
            downTo(curTex, smallFboB)

            // ---- search: one fragment per block ----
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, motionFbo)
            GLES20.glViewport(0, 0, blocksW, blocksH)
            GLES20.glUseProgram(searchProgram)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, prevSmall)
            GLES20.glUniform1i(uSearchPrev, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, curSmall)
            GLES20.glUniform1i(uSearchCur, 1)
            GLES20.glUniform2f(uSearchStep, 1f / reducedW, 1f / reducedH)
            GLES20.glUniform1f(uSearchRadius, SEARCH_RADIUS.toFloat())
            drawQuad(aSearchPos, aSearchUv)

            // ---- synthesis at output resolution ----
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, outFbo)
            GLES20.glViewport(0, 0, width, height)
            GLES20.glUseProgram(synthProgram)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, prevTex)
            GLES20.glUniform1i(uSynthPrev, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, curTex)
            GLES20.glUniform1i(uSynthCur, 1)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, motionTex)
            GLES20.glUniform1i(uSynthMotion, 2)
            // One reduced pixel is SAD_SCALE output pixels, so this converts a reduced-pixel vector
            // to a UV offset at output resolution.
            GLES20.glUniform2f(uSynthScale, SAD_SCALE.toFloat() / width, SAD_SCALE.toFloat() / height)
            GLES20.glUniform1f(uSynthT, t.coerceIn(0f, 1f))
            GLES20.glUniform1f(uSynthRadius, SEARCH_RADIUS.toFloat())
            // 9 absolute luma levels of mean patch error, out of 255. Beyond that the match is not
            // trusted and the nearer original frame is used instead.
            GLES20.glUniform1f(uSynthConfidence, 9f / 255f)
            drawQuad(aSynthPos, aSynthUv)

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, bound[0])
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            generated++
            return outTex
        }

        fun release() {
            if (prevTex != 0) GLES20.glDeleteTextures(3, intArrayOf(prevTex, curTex, outTex), 0)
            if (prevSmall != 0) GLES20.glDeleteTextures(3, intArrayOf(prevSmall, curSmall, motionTex), 0)
            if (prevFbo != 0) GLES20.glDeleteFramebuffers(3, intArrayOf(prevFbo, curFbo, outFbo), 0)
            if (smallFboA != 0) GLES20.glDeleteFramebuffers(3, intArrayOf(smallFboA, smallFboB, motionFbo), 0)
            listOf(copyOesProgram, copy2dProgram, downProgram, searchProgram, synthProgram).forEach {
                if (it != 0) GLES20.glDeleteProgram(it)
            }
            copyOesProgram = 0
            copy2dProgram = 0
            copyActive = 0
            downProgram = 0
            searchProgram = 0
            synthProgram = 0
            prevTex = 0
            curTex = 0
            outTex = 0
            prevSmall = 0
            curSmall = 0
            motionTex = 0
            prevFbo = 0
            curFbo = 0
            outFbo = 0
            smallFboA = 0
            smallFboB = 0
            motionFbo = 0
            framesPushed = 0
            ok = false
        }

        private fun downTo(source: Int, fbo: Int) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
            GLES20.glViewport(0, 0, reducedW, reducedH)
            GLES20.glUseProgram(downProgram)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, source)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            // Clamping matters here: the search samples outside the frame at the edges, and wrapping
            // would pull in the opposite side of the screen as if it were motion.
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glUniform1i(uDownTex, 0)
            drawQuad(aDownPos, aDownUv)
        }

        private fun allocate(): Boolean {
            val frames = IntArray(3)
            GLES20.glGenTextures(3, frames, 0)
            if (frames.any { it == 0 }) return false
            prevTex = frames[0]
            curTex = frames[1]
            outTex = frames[2]
            allocTexture(prevTex, width, height)
            allocTexture(curTex, width, height)
            allocTexture(outTex, width, height)

            val small = IntArray(3)
            GLES20.glGenTextures(3, small, 0)
            if (small.any { it == 0 }) return false
            prevSmall = small[0]
            curSmall = small[1]
            motionTex = small[2]
            allocTexture(prevSmall, reducedW, reducedH)
            allocTexture(curSmall, reducedW, reducedH)
            allocTexture(motionTex, blocksW, blocksH)

            val buffers = IntArray(6)
            GLES20.glGenFramebuffers(6, buffers, 0)
            if (buffers.any { it == 0 }) return false
            prevFbo = buffers[0]
            curFbo = buffers[1]
            outFbo = buffers[2]
            smallFboA = buffers[3]
            smallFboB = buffers[4]
            motionFbo = buffers[5]

            val attached = attach(prevFbo, prevTex) && attach(curFbo, curTex) &&
                attach(outFbo, outTex) && attach(smallFboA, prevSmall) &&
                attach(smallFboB, curSmall) && attach(motionFbo, motionTex)
            if (!attached) {
                log.setLength(0)
                log.append("a render target was refused at ${width}x$height")
                return false
            }
            return true
        }

        private fun allocTexture(tex: Int, w: Int, h: Int) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
            )
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        }

        private fun attach(fbo: Int, tex: Int): Boolean {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex, 0
            )
            val complete = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) ==
                GLES20.GL_FRAMEBUFFER_COMPLETE
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            return complete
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

        private fun link(fragmentBody: String): Int {
            val vertex = compile(GLES20.GL_VERTEX_SHADER, Fsr.QUAD_VERTEX)
            val fragment = compile(GLES20.GL_FRAGMENT_SHADER, fragmentBody)
            if (vertex == 0 || fragment == 0) return 0
            val program = GLES20.glCreateProgram()
            GLES20.glAttachShader(program, vertex)
            GLES20.glAttachShader(program, fragment)
            // Bound before linking: afterwards has no effect.
            GLES20.glBindAttribLocation(program, 0, "aPos")
            GLES20.glBindAttribLocation(program, 1, "aUv")
            GLES20.glLinkProgram(program)
            val status = IntArray(1)
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
            if (status[0] != GLES20.GL_TRUE) {
                log.append(GLES20.glGetProgramInfoLog(program)).append("\n")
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
                log.append(GLES20.glGetShaderInfoLog(shader)).append("\n")
                GLES20.glDeleteShader(shader)
                return 0
            }
            return shader
        }

        private fun floats(data: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder())
                .asFloatBuffer().apply {
                    put(data)
                    position(0)
                }
    }
}
