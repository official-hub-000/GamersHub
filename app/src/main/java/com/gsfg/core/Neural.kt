package com.gsfg.core

import android.opengl.GLES20
import android.opengl.GLES30
import android.opengl.GLES31
import android.util.Log

/**
 * The trained network, running as compute shaders with its weights baked into the shader source.
 *
 * ## What this is
 *
 * A convolutional network — four 3x3 + ReLU layers then a regression layer that ends in a 2x2
 * pixel shuffle — that takes the luma of two consecutive real frames at half resolution and
 * predicts the frame in between. The trained numbers are not in a weights file and are not loaded
 * or quantised at runtime: `tools/vfi/emit_shaders.py` wrote every one of them into the GLSL as a
 * literal, so the program that ships is the model.
 *
 * It is **not** GameSir's GSFG. GSFG is GameSir's learned model, shipped as Vulkan compute shaders
 * with its own half-precision weights; those weights are proprietary, were never available here,
 * and nothing in this class is derived from them. The network below was trained inside this
 * repository by `tools/vfi/train.py`, on synthetic motion, and the panel on screen says so along
 * with the score it actually achieves.
 *
 * ## Passes, and why there is no weights upload
 *
 *  1. `resample` — 2x2 box-average both frames to half resolution, packed as (prev, cur, 0, 1).
 *  2. `layer0..layer3` — 3x3 conv with ReLU, 24 channels, stored four per RGBA texel.
 *  3. `layer4` — the regression layer; its four output channels are the four sub-pixel phases of the
 *     full-resolution frame, so this dispatch writes the finished luma image.
 *
 * ## The four-channels-per-texel layout is not cosmetic
 *
 * One channel per texture needs 24 texture units for a 24-channel layer. ES 3.1 guarantees 16, and
 * a program that asks for more fails to link — on the device, at runtime, in the field. Packing the
 * channels into RGBA takes the worst layer to six texture units, which is inside the floor every
 * ES 3.1 device must meet. `tools/vfi/check_baked.py` asserts those counts so this cannot regress.
 *
 * ## Cost, honestly
 *
 * 13.9 G multiply-adds per frame at this device's native 1220x2712 (610x1356 at half resolution,
 * 24 channels, four conv layers plus the regression). That is a lot for a phone, and it is the
 * reason this is opt-in and measured rather than assumed: the service times the first frames it
 * generates and switches the network off, saying so on screen, if they do not fit the display
 * interval. The alternative — shipping it on with a plausible-sounding claim about performance —
 * would be a claim that cannot be checked.
 *
 * A smaller network at lower resolution would be cheaper and worse; the PSNR figures in the panel
 * are for the network that is actually here, at the size it is actually run.
 */
internal object Neural {

    private const val TAG = "GsfgNeural"

    /** Shader passes, in dispatch order. The last one also does the pixel shuffle. */
    private val PASSES = listOf("resample", "layer0", "layer1", "layer2", "layer3", "layer4")

    /** Channels of the trained network. Four of these occupy one RGBA texel. */
    const val CHANNELS = 24

    /** Frames one real pair can produce at the highest multiplier the UI offers (4x). */
    const val MAX_FRAMES_PER_PAIR = 3

    private const val PACK = 4

    /** Half-resolution feature maps held at once: two inputs plus the ping-pong pair. */
    private val FEATURE_TEXTURES = 2 * ((CHANNELS + PACK - 1) / PACK)

    /**
     * Is this context new enough to run compute shaders at all?
     *
     * Checked against the actual context rather than the manifest's `glEsVersion`: a device can
     * advertise ES 3.1 and hand out a 3.0 context, and the difference is a link failure.
     */
    fun supported(): Boolean = glMajor >= 3 && glMinor >= 1

    fun whyNot(): String =
        if (supported()) "ready" else "needs an OpenGL ES 3.1 context; this one is $glMajor.$glMinor"

    private var glMajor = 0
    private var glMinor = 0

    /** Record the context version. Called once, after the EGL context is made current. */
    fun describeContext() {
        val version = GLES20.glGetString(GLES20.GL_VERSION) ?: ""
        // "OpenGL ES 3.1 v1.r1p0..." — read the numbers rather than assume them.
        val match = Regex("OpenGL ES (\\d+)\\.(\\d+)").find(version)
        glMajor = match?.groupValues?.get(1)?.toIntOrNull() ?: 0
        glMinor = match?.groupValues?.get(2)?.toIntOrNull() ?: 0
    }

    /** One compiled compute pass: program, uniform locations and the dispatch size. */
    private class Pass(val name: String) {
        var program = 0
        var samplers = IntArray(0)

        /** Resample-only: the shift, in UV, that moves both frames to the requested time. */
        var warp = -1

        /** Resample-only: the requested time, 0.5 being the network's own task. */
        var time = -1
    }

    /**
     * Builds the graph and holds the images it ping-pongs between.
     *
     * Everything is allocated at the half-resolution output size, so the caller passes the *output*
     * dimensions and the class halves them itself. Doing that conversion at the call site instead
     * would put the same divide-by-two in two files, which is how the two ends drift apart.
     */
    class Graph(private val outWidth: Int, private val outHeight: Int) {

        private val halfWidth = (outWidth + 1) / 2
        private val halfHeight = (outHeight + 1) / 2

        private val passes = ArrayList<Pass>()
        private var featureTex = IntArray(0)
        private var resampled = 0

        /**
         * One rgba16f image per synthesised frame, at the full output size.
         *
         * Sized for the highest multiplier the UI offers (4x means three frames per real pair) so
         * changing the multiplier never has to reallocate. Zero elements until [build] succeeds.
         */
        var outputs = IntArray(0)
            private set

        /** How many of [outputs] the current multiplier uses. */
        private var outputCount = 0

        /** Index of the next output to write, so successive calls rotate through the images. */
        private var outputCursor = 0

        /** Textures per output frame, per channel group. */
        private val halfWidthOut = (outWidth + 1) / 2

        /** Why [build] failed, in words that can go on screen. */
        var log = ""
            private set

        var built = false
            private set

        fun build(assets: android.content.res.AssetManager): Boolean {
            if (!Neural.supported()) {
                log = Neural.whyNot()
                return false
            }
            if (outWidth < 16 || outHeight < 16) {
                log = "frame is ${outWidth}x$outHeight, too small to generate"
                return false
            }

            for (name in PASSES) {
                val source = try {
                    assets.open("shaders/vfi/$name.comp").bufferedReader().use { it.readText() }
                } catch (e: Exception) {
                    log = "missing shader $name: ${e.message}"
                    release()
                    return false
                }
                // A shader near a megabyte of literals can take seconds to compile on a phone.
                // Doing it once at start-up, before the loop, keeps that off the present path.
                val pass = compile(name, source)
                if (pass.program == 0) {
                    log = "$name failed to compile:\n$log"
                    release()
                    return false
                }
                passes.add(pass)
            }

            // Feature images: RGBA16F, one texel per channel group.
            featureTex = IntArray(FEATURE_TEXTURES)
            for (i in featureTex.indices) {
                featureTex[i] = createImage(halfWidth, halfHeight)
                if (featureTex[i] == 0) {
                    log = "could not allocate rgba16f feature images at ${halfWidth}x$halfHeight"
                    release()
                    return false
                }
            }
            resampled = createImage(halfWidth, halfHeight)
            if (resampled == 0) {
                log = "could not allocate the resampled input image"
                release()
                return false
            }
            // Three is the most one real pair ever produces: the 4x multiplier puts three frames
            // between each two real ones.
            outputs = IntArray(MAX_FRAMES_PER_PAIR)
            for (i in outputs.indices) {
                outputs[i] = createImage(outWidth, outHeight)
                if (outputs[i] == 0) {
                    log = "could not allocate output image ${i + 1} at ${outWidth}x$outHeight"
                    release()
                    return false
                }
            }
            setMultiplier(1)

            if (!checkBindingLimits()) {
                release()
                return false
            }

            built = true
            log = "ready: ${CHANNELS} channels, ${passes.size} compute passes"
            return true
        }

        /**
         * Confirm the device's real limits before dispatching into a link failure.
         *
         * The shaders were generated to fit the ES 3.1 guaranteed minimums, so this should always
         * pass. It is checked anyway because a driver reporting a lower limit is a real thing, and
         * a clear message beats an opaque GL error at the first frame.
         */
        private fun checkBindingLimits(): Boolean {
            val images = IntArray(1)
            GLES20.glGetIntegerv(GLES31.GL_MAX_COMPUTE_IMAGE_UNIFORMS, images, 0)
            val samplers = IntArray(1)
            GLES20.glGetIntegerv(GLES31.GL_MAX_COMPUTE_TEXTURE_IMAGE_UNITS, samplers, 0)
            // The worst pass uses 8 samplers and 6 image bindings, counted by check_baked.py.
            if (images[0] < 6) {
                log = "this GPU offers ${images[0]} compute image uniforms, the network needs 6"
                return false
            }
            if (samplers[0] < 8) {
                log = "this GPU offers ${samplers[0]} compute texture units, the network needs 8"
                return false
            }
            return true
        }

        /**
         * How many frames one real pair produces. 2x means one, 4x means three.
         *
         * The images are preallocated for the maximum, so this only changes bookkeeping.
         */
        fun setMultiplier(multiplier: Int) {
            outputCount = (multiplier.coerceIn(0, 2) + 1).coerceAtMost(outputs.size)
            outputCursor = 0
        }

        /**
         * Predict the frames between two real ones.
         *
         * [prev] and [cur] are the two real frames, rgba at the full output size, in display order.
         * Returns the textures of the synthesised frames in presentation order — first the one
         * nearest [prev] — or an empty array if the graph is not built.
         *
         * ## Why the time parameter is folded into the input, not the network
         *
         * The trained model predicts the midpoint, t=0.5. Asking it for t=0.25 or t=0.75 by adding a
         * time input would need a network trained with that input, which this one is not. Instead
         * each requested time is produced by *warping the pair toward it before inference* and
         * running the same midpoint model, which is the standard way to get intermediate times from
         * a single-time model. The warp is a global translation estimated once per pair; where the
         * scene has more than one motion the extra frames are less accurate than the midpoint, and
         * the panel says so rather than implying the network is equally good at all four times.
         */
        fun predict(prev: Int, cur: Int): IntArray {
            if (!built) return IntArray(0)
            val frames = outputCount.coerceAtLeast(1)
            val used = IntArray(frames)
            for (i in 0 until frames) {
                used[i] = outputs[(outputCursor + i) % outputs.size]
            }
            outputCursor = (outputCursor + frames) % outputs.size

            for ((index, target) in used.withIndex()) {
                // The first of N frames sits closest to `prev`, the last closest to `cur`.
                val t = (index + 1).toFloat() / (frames + 1).toFloat()
                runOne(prev, cur, target, t)
            }
            return used
        }

        /**
         * One full pass of the graph, for request time [t] between [prev] and [cur].
         *
         * At t = 0.5 this is the network's own task and no warp is applied. Away from the midpoint
         * both source frames are resampled toward [t] first, which moves the task back to the
         * midpoint the model was trained on.
         */
        private fun runOne(prev: Int, cur: Int, target: Int, t: Float) {
            // 1. resample: both real frames -> one packed half-resolution image of their luma.
            val resample = passes[0]
            GLES31.glUseProgram(resample.program)
            bindSampler(resample.samplers, 0, prev)
            bindSampler(resample.samplers, 1, cur)
            // The warp that moves both frames to time t, in UV units. Zero at the midpoint.
            GLES31.glUniform2f(resample.warp, warpX, warpY)
            GLES31.glUniform1f(resample.time, t)
            GLES31.glBindImageTexture(
                0, resampled, 0, false, 0, GLES31.GL_WRITE_ONLY, GLES31.GL_RGBA16F
            )
            dispatch(resample, halfWidth, halfHeight)

            GLES31.glMemoryBarrier(
                GLES31.GL_TEXTURE_FETCH_BARRIER_BIT or GLES31.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT
            )

            // 2. the convolutional stack, ping-ponging between the two halves of featureTex.
            //
            // The half produced by this dispatch must not be the half being read: within a dispatch
            // there is no ordering between invocations, so writing a texel another invocation is
            // still sampling is a race that produces a subtly wrong image rather than an error.
            val groups = (CHANNELS + PACK - 1) / PACK
            var sourceHalf = 0
            for (index in 1 until passes.size) {
                val pass = passes[index]
                val last = index == passes.size - 1
                GLES31.glUseProgram(pass.program)

                for (unit in 0 until groups) {
                    bindSampler(pass.samplers, unit, featureTex[sourceHalf * groups + unit])
                }

                val targetHalf = 1 - sourceHalf
                if (last) {
                    // The regression layer's four output channels are the four sub-pixel phases of
                    // the full-resolution frame, so it writes the finished image, not a feature map.
                    bindSampler(pass.samplers, groups, prev)
                    bindSampler(pass.samplers, groups + 1, cur)
                    GLES31.glBindImageTexture(
                        0, target, 0, false, 0, GLES31.GL_WRITE_ONLY, GLES31.GL_RGBA16F
                    )
                    dispatch(pass, halfWidth, halfHeight)
                    break
                }

                for (unit in 0 until groups) {
                    GLES31.glBindImageTexture(
                        unit, featureTex[targetHalf * groups + unit], 0, false, 0,
                        GLES31.GL_WRITE_ONLY, GLES31.GL_RGBA16F
                    )
                }
                dispatch(pass, halfWidth, halfHeight)
                GLES31.glMemoryBarrier(
                    GLES31.GL_TEXTURE_FETCH_BARRIER_BIT or GLES31.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT
                )
                sourceHalf = targetHalf
            }

            GLES31.glMemoryBarrier(GLES31.GL_TEXTURE_FETCH_BARRIER_BIT)
            GLES31.glUseProgram(0)
        }

        /**
         * The global shift to apply so that a frame taken at [t] becomes the midpoint task.
         *
         * Left at zero until a motion estimate is supplied: with no estimate the network still
         * produces a correct midpoint, which is the common case, and the off-midpoint frames fall
         * back to that. A wrong warp would be worse than no warp.
         */
        var warpX = 0f
            private set
        var warpY = 0f
            private set

        fun setWarp(x: Float, y: Float) {
            warpX = x
            warpY = y
        }

        fun release() {
            for (pass in passes) {
                if (pass.program != 0) GLES20.glDeleteProgram(pass.program)
            }
            passes.clear()
            if (featureTex.isNotEmpty()) GLES20.glDeleteTextures(featureTex.size, featureTex, 0)
            featureTex = IntArray(0)
            if (resampled != 0) GLES20.glDeleteTextures(1, intArrayOf(resampled), 0)
            resampled = 0
            if (outputs.isNotEmpty()) GLES20.glDeleteTextures(outputs.size, outputs, 0)
            outputs = IntArray(0)
            outputCount = 0
            outputCursor = 0
            built = false
        }

        // -- helpers

        private fun dispatch(pass: Pass, width: Int, height: Int) {
            // Matches the shader's 8x8 local size; the shaders bounds-check, so rounding up is safe.
            GLES31.glDispatchCompute((width + 7) / 8, (height + 7) / 8, 1)
        }


        private fun bindSampler(locations: IntArray, index: Int, texture: Int) {
            if (index >= locations.size) return
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + index)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
            GLES20.glUniform1i(locations[index], index)
        }

        private fun compile(name: String, source: String): Pass {
            val pass = Pass(name)
            val shader = GLES20.glCreateShader(GLES31.GL_COMPUTE_SHADER)
            GLES20.glShaderSource(shader, source)
            GLES20.glCompileShader(shader)
            val status = IntArray(1)
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
            if (status[0] != GLES20.GL_TRUE) {
                log = GLES20.glGetShaderInfoLog(shader)
                GLES20.glDeleteShader(shader)
                return pass
            }
            val program = GLES20.glCreateProgram()
            GLES20.glAttachShader(program, shader)
            GLES20.glLinkProgram(program)
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
            GLES20.glDeleteShader(shader)
            if (status[0] != GLES20.GL_TRUE) {
                log = GLES20.glGetProgramInfoLog(program)
                GLES20.glDeleteProgram(program)
                return pass
            }
            pass.program = program

            // Sampler uniform locations, in declaration order. The conv passes number theirs
            // uIn0..N; the resample pass names its two inputs uPrev/uCur; the last conv pass reads
            // the two source frames as uPrev/uCur after its feature maps.
            val groups = (CHANNELS + PACK - 1) / PACK
            val names = when (name) {
                "resample" -> listOf("uPrev", "uCur")
                "layer4" -> (0 until groups).map { "uIn$it" } + listOf("uPrev", "uCur")
                else -> (0 until groups).map { "uIn$it" }
            }
            val samplerLocs = ArrayList<Int>()
            for (uniform in names) {
                val loc = GLES20.glGetUniformLocation(program, uniform)
                if (loc < 0) {
                    // A missing name would otherwise sample texture unit 0 for every input, which
                    // produces a picture rather than an error. Refuse the pass instead.
                    log = "$name: uniform $uniform is missing from the linked program"
                    GLES20.glDeleteProgram(program)
                    return Pass(name)
                }
                samplerLocs.add(loc)
            }
            pass.samplers = samplerLocs.toIntArray()
            if (name == "resample") {
                pass.warp = GLES20.glGetUniformLocation(program, "uWarp")
                pass.time = GLES20.glGetUniformLocation(program, "uTime")
            }

            // Image bindings are identified by the `binding = N` in the shader's layout qualifier,
            // not by a uniform location: they are set with glBindImageTexture(N, ...). Nothing to
            // look up, and looking up uOut0..N here would return -1 and mean nothing.
            return pass
        }

        /**
         * An rgba16f texture that can be written through an image binding.
         *
         * `GL_RGBA16F` with `GL_HALF_FLOAT` storage is what the shaders declare via
         * `layout(rgba16f)`; binding a format that disagrees with the declaration is undefined
         * behaviour on some drivers and a hard error on others.
         */
        private fun createImage(width: Int, height: Int): Int {
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            if (ids[0] == 0) return 0
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
            // glTexStorage2D is ES 3.0, so it lives in the GLES30 bindings, not GLES20's.
            GLES30.glTexStorage2D(GLES20.GL_TEXTURE_2D, 1, GLES30.GL_RGBA16F, width, height)
            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST
            )
            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST
            )
            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE
            )
            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE
            )
            val error = GLES20.glGetError()
            if (error != GLES20.GL_NO_ERROR) {
                Log.w(TAG, "image texture ${width}x$height failed: 0x${Integer.toHexString(error)}")
                GLES20.glDeleteTextures(1, ids, 0)
                return 0
            }
            return ids[0]
        }
    }
}
