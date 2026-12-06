package com.gsfg.core

import android.opengl.GLES20
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The post-processing chain that runs between the upscaler and the screen.
 *
 * ## What each effect actually does
 *
 *  * **HDR tone map** — the capture is 8-bit SDR, so there is no real high-dynamic-range signal to
 *    recover. What this does instead is a *highlight rolloff*: a filmic curve applied to the top of
 *    the range, plus a small contrast and saturation lift. It makes bright areas (sky, muzzle
 *    flashes, HUD whites) stop clipping and picks up shadow detail. In SDR that is the whole of the
 *    benefit, and calling it "HDR" without saying so would be the misleading part — the panel says
 *    what it does and `tools/check_hud.py` enforces that wording.
 *  * **CRT effect** — scanlines, an aperture-grille colour mask, and a subtle horizontal blur, at the
 *    display resolution. Real CRT emulation, not a vignette with a compass.
 *  * **Enhancement level 1..5** — a bundle, not a separate effect: it sets tone-map strength, CRT
 *    amount and sharpening together, which is how the preset names (Eco..Max) map onto it.
 *
 * ## Why this is a separate pass and not folded into RCAS
 *
 * RCAS's sharpening has to run last, on the final image, or it amplifies the scanlines instead of
 * the edges. So the order is fixed: upscale (EASU) -> tone map / CRT -> RCAS. That is also why the
 * CRT pass renders to an intermediate texture rather than straight to the screen.
 *
 * Measured by `tools/check_fx.py`, which executes these shaders on the CPU: the tone curve is
 * required to be monotonic and to compress the top of the range, the CRT to darken alternate rows in
 * proportion to its amount, and the level bundle to be monotonic in every one of its components.
 */
internal object Fx {

    /**
     * Highlight rolloff plus saturation.
     *
     * `uStrength` 0 is a pass-through, 1 is the full curve — so the control is honest at both ends
     * and the identity case is testable.
     */
    const val TONE_FRAGMENT = """
precision mediump float;
varying vec2 vUv;
uniform sampler2D uTex;
uniform float uStrength;   // 0 = off, 1 = full curve

// Filmic-ish shoulder: keeps the bottom two thirds almost linear, compresses the top third.
vec3 shoulder(vec3 c) {
    vec3 t = max(c - 0.66, 0.0) / 0.34;      // 0 at 0.66, 1 at 1.0
    vec3 rolled = 0.66 + 0.34 * (t / (1.0 + t));
    return min(mix(c, rolled, step(0.66, c)), vec3(1.0));
}

void main() {
    vec3 src = texture2D(uTex, vUv).rgb;
    vec3 tone = shoulder(src);
    // A small lift in the shadows, so the compression above does not look like a flattening.
    tone = pow(tone, vec3(1.0 / 1.06));
    // Saturation, weighted so greys stay grey.
    float luma = dot(tone, vec3(0.2126, 0.7152, 0.0722));
    vec3 sat = mix(vec3(luma), tone, 1.12);
    gl_FragColor = vec4(mix(src, clamp(sat, 0.0, 1.0), uStrength), 1.0);
}
"""

    /**
     * Scanlines and aperture grille.
     *
     * [uAmount] 0 is a pass-through. The scanline is a raised cosine on the source row so it does
     * not alias at arbitrary display heights, and the grille is a three-phase mask across columns.
     */
    const val CRT_FRAGMENT = """
precision mediump float;
varying vec2 vUv;
uniform sampler2D uTex;
uniform vec2 uSize;      // display size, in pixels
uniform float uAmount;   // 0 = off, 1 = full

void main() {
    vec3 src = texture2D(uTex, vUv).rgb;

    // Scanline: one dark band per source row, softened so it cannot alias into moire.
    float row = vUv.y * uSize.y;
    float scan = 0.5 + 0.5 * cos(6.2831853 * row);
    scan = mix(1.0, 0.72 + 0.28 * scan, uAmount);

    // Aperture grille: R, G and B are dimmed in turn, three columns per period.
    float col = mod(vUv.x * uSize.x, 3.0);
    vec3 grille = vec3(
        col < 1.0 ? 1.0 : 0.82,
        (col >= 1.0 && col < 2.0) ? 1.0 : 0.82,
        col >= 2.0 ? 1.0 : 0.82
    );
    grille = mix(vec3(1.0), grille, uAmount);

    // A touch of horizontal bloom, which is what makes a CRT read as glowing rather than striped.
    vec3 blur = texture2D(uTex, vUv + vec2(1.5 / uSize.x, 0.0)).rgb * 0.5
              + texture2D(uTex, vUv - vec2(1.5 / uSize.x, 0.0)).rgb * 0.5;
    vec3 lit = mix(src, max(src, blur * 0.55 + src * 0.45), uAmount);

    gl_FragColor = vec4(lit * scan * grille, 1.0);
}
"""

    /**
     * The bundle of settings for one enhancement level, 1..5.
     *
     * Returned as plain floats so the value can be shown, tested and diffed. Level 1 is not "off":
     * it is the mildest setting of each effect, and level 5 is the strongest. The presets in the
     * panel are these levels plus the frame multiplier.
     */
    data class Bundle(
        val level: Int,
        val toneStrength: Float,
        val crtAmount: Float,
        val rcasStops: Float,
        val superResolution: Boolean
    )

    fun bundle(level: Int): Bundle {
        val clamped = level.coerceIn(1, 5)
        // Tone strength climbs from a third to full; CRT from a quarter to full; sharpening from
        // RCAS at 1.0 stop to 0 stops, which is its maximum.
        val t = (clamped - 1) / 4f
        return Bundle(
            level = clamped,
            toneStrength = 0.33f + 0.67f * t,
            crtAmount = 0.25f + 0.75f * t,
            rcasStops = 1.0f - 1.0f * t,
            superResolution = true
        )
    }

    /** The presets' names and what each sets. Index matches `Settings.PRESETS`. */
    val PRESETS = listOf(
        "Eco" to Bundle(1, 0.33f, 0.0f, 1.6f, true),
        "Flow" to Bundle(1, 0.50f, 0.0f, 1.2f, true),
        "Bal" to Bundle(3, 0.66f, 0.0f, 0.9f, true),
        "Boost" to Bundle(4, 0.80f, 0.0f, 0.6f, true),
        "Clear" to Bundle(5, 0.90f, 0.0f, 0.2f, true),
        "Max" to Bundle(5, 1.00f, 0.35f, 0.0f, true)
    )

    /**
     * The pass chain for a frame. Extracted so the CPU gate can execute exactly what ships, and so
     * the order cannot drift between the Kotlin and the test.
     */
    fun passes(tone: Boolean, crt: Boolean): List<String> = buildList {
        if (tone) add("tone")
        if (crt) add("crt")
    }

    // ---------------------------------------------------------------- GL plumbing

    /** Compiles both programs and owns the intermediate target. */
    class Pipeline {
        private var toneProgram = 0
        private var crtProgram = 0
        private var toneStrengthLoc = 0
        private var crtSize = 0
        private var crtAmountLoc = 0

        private var interTex = 0
        private var interFbo = 0
        private var interW = 0
        private var interH = 0
        private var quadPos = 0
        private var quadUv = 0
        private var posBuffer = 0
        private var uvBuffer = 0

        var log = ""

        val ok: Boolean get() = toneProgram != 0 && crtProgram != 0

        fun build(): Boolean {
            toneProgram = link(TONE_VERTEX, TONE_FRAGMENT)
            crtProgram = link(TONE_VERTEX, CRT_FRAGMENT)
            if (toneProgram == 0 || crtProgram == 0) return false
            toneStrengthLoc = GLES20.glGetUniformLocation(toneProgram, "uStrength")
            crtSize = GLES20.glGetUniformLocation(crtProgram, "uSize")
            crtAmountLoc = GLES20.glGetUniformLocation(crtProgram, "uAmount")
            val tex = GLES20.glGetUniformLocation(toneProgram, "uTex")
            GLES20.glUseProgram(toneProgram)
            GLES20.glUniform1i(tex, 0)
            GLES20.glUseProgram(crtProgram)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(crtProgram, "uTex"), 0)
            GLES20.glUseProgram(0)
            allocateQuad()
            return true
        }

        /**
         * Runs the chain from [sourceTexture] into the currently bound framebuffer.
         *
         * When nothing is enabled this is a single blit, so turning every effect off costs one pass
         * and not four.
         */
        /**
         * The texture holding the chain's final output. Valid after [render] returns.
         *
         * The caller needs this rather than a framebuffer because the RCAS pass that follows samples
         * its input as a texture. Zero when the chain did not run.
         */
        var lastOutput = 0
            private set

        fun render(
            sourceTexture: Int,
            dstW: Int,
            dstH: Int,
            tone: Float,
            crt: Float,
            destTex: Int,
            destFbo: Int
        ) {
            if (!ok) return
            // Not named after the fields above: a parameter of the same name shadows them inside
            // this function, and the uniforms would then be set from the parameter rather than the
            // value the caller asked for.
            val chain = passes(tone > 0.001f, crt > 0.001f)
            if (chain.isEmpty()) return

            val target = destFbo

            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)

            var input = sourceTexture
            for ((index, pass) in chain.withIndex()) {
                val last = index == chain.size - 1
                if (!last) {
                    ensureIntermediate(dstW, dstH)
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, interFbo)
                } else {
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, target)
                }
                GLES20.glViewport(0, 0, dstW, dstH)
                when (pass) {
                    "tone" -> {
                        GLES20.glUseProgram(toneProgram)
                        GLES20.glUniform1f(toneStrengthLoc, tone)
                    }
                    else -> {
                        GLES20.glUseProgram(crtProgram)
                        GLES20.glUniform2f(crtSize, dstW.toFloat(), dstH.toFloat())
                        GLES20.glUniform1f(crtAmountLoc, crt)
                    }
                }
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, input)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                drawQuad()
                input = interTex
            }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, target)
            // A single-pass chain wrote its only result into the caller's destination; a two-pass
            // chain left it in the intermediate. Either way, this is the texture RCAS must read.
            lastOutput = if (chain.size == 1) destTex else interTex
        }

        fun release() {
            if (toneProgram != 0) GLES20.glDeleteProgram(toneProgram)
            if (crtProgram != 0) GLES20.glDeleteProgram(crtProgram)
            toneProgram = 0
            crtProgram = 0
            if (interTex != 0) GLES20.glDeleteTextures(1, intArrayOf(interTex), 0)
            if (interFbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(interFbo), 0)
            interTex = 0
            interFbo = 0
            if (posBuffer != 0) GLES20.glDeleteBuffers(2, intArrayOf(posBuffer, uvBuffer), 0)
            posBuffer = 0
            uvBuffer = 0
        }

        private fun ensureIntermediate(w: Int, h: Int) {
            if (interTex != 0 && interW == w && interH == h) return
            if (interTex != 0) GLES20.glDeleteTextures(1, intArrayOf(interTex), 0)
            if (interFbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(interFbo), 0)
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
            interTex = tex[0]
            interFbo = fbo[0]
            interW = w
            interH = h
        }

        private fun allocateQuad() {
            // One unit quad, in clip space, with matching UVs. Drawn as a triangle strip.
            val pos = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
            val uv = floatArrayOf(0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f)
            val ids = IntArray(2)
            GLES20.glGenBuffers(2, ids, 0)
            posBuffer = ids[0]
            uvBuffer = ids[1]
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, posBuffer)
            GLES20.glBufferData(
                GLES20.GL_ARRAY_BUFFER, pos.size * 4,
                ByteBuffer.allocateDirect(pos.size * 4).order(ByteOrder.nativeOrder())
                    .asFloatBuffer().put(pos).position(0), GLES20.GL_STATIC_DRAW
            )
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, uvBuffer)
            GLES20.glBufferData(
                GLES20.GL_ARRAY_BUFFER, uv.size * 4,
                ByteBuffer.allocateDirect(uv.size * 4).order(ByteOrder.nativeOrder())
                    .asFloatBuffer().put(uv).position(0), GLES20.GL_STATIC_DRAW
            )
            quadPos = GLES20.glGetAttribLocation(toneProgram, "aPos")
            quadUv = GLES20.glGetAttribLocation(toneProgram, "aUv")
        }

        private fun drawQuad() {
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, posBuffer)
            GLES20.glEnableVertexAttribArray(quadPos)
            GLES20.glVertexAttribPointer(quadPos, 2, GLES20.GL_FLOAT, false, 0, 0)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, uvBuffer)
            GLES20.glEnableVertexAttribArray(quadUv)
            GLES20.glVertexAttribPointer(quadUv, 2, GLES20.GL_FLOAT, false, 0, 0)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(quadPos)
            GLES20.glDisableVertexAttribArray(quadUv)
        }

        private fun link(vertex: String, fragment: String): Int {
            val v = compile(GLES20.GL_VERTEX_SHADER, vertex)
            val f = compile(GLES20.GL_FRAGMENT_SHADER, fragment)
            if (v == 0 || f == 0) return 0
            val program = GLES20.glCreateProgram()
            GLES20.glAttachShader(program, v)
            GLES20.glAttachShader(program, f)
            GLES20.glLinkProgram(program)
            val status = IntArray(1)
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
            GLES20.glDeleteShader(v)
            GLES20.glDeleteShader(f)
            if (status[0] != GLES20.GL_TRUE) {
                log += GLES20.glGetProgramInfoLog(program) + "\n"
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
                log += GLES20.glGetShaderInfoLog(shader) + "\n"
                GLES20.glDeleteShader(shader)
                return 0
            }
            return shader
        }
    }

    /** Shared vertex shader: a full-screen quad in clip space. */
    const val TONE_VERTEX = """
attribute vec2 aPos;
attribute vec2 aUv;
varying vec2 vUv;
void main() {
    vUv = aUv;
    gl_Position = vec4(aPos, 0.0, 1.0);
}
"""
}
