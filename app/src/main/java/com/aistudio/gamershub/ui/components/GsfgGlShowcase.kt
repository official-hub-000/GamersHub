package com.aistudio.gamershub.ui.components

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.aistudio.gamershub.data.model.GraphicsEnhancementConfig
import com.aistudio.gamershub.ui.theme.ElectricViolet
import com.aistudio.gamershub.ui.theme.EmberOrange
import com.aistudio.gamershub.ui.theme.HudNeonGreen
import com.aistudio.gamershub.ui.theme.NeonCyan
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.roundToInt

/**
 * Hardware-accelerated OpenGL ES 3.0 Before vs After Graphics & Frame-Rate Showcase.
 * Measures actual GL swap FPS and frame render latency (ms) without fake multipliers,
 * comparing unboosted downscaled SDR (Before) against HDR + CAS Super Resolution + CRT + Full Refresh (After).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GsfgGlShowcase(
    gsfgEnabled: Boolean,
    multiplier: Int = 2,
    gpuPassthrough: Boolean = false,
    qualityTier: String,
    graphicsEnhancement: GraphicsEnhancementConfig = GraphicsEnhancementConfig(),
    targetRefreshHz: Float,
    onToggleMode: (enabled: Boolean, tier: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var measuredFps by remember { mutableFloatStateOf(0f) }
    var measuredFrameMs by remember { mutableFloatStateOf(16.6f) }
    var beforeMeasuredFps by remember { mutableFloatStateOf(0f) }
    var afterMeasuredFps by remember { mutableFloatStateOf(0f) }
    var splitCompare by remember { mutableStateOf(true) }
    var splitPosition by remember { mutableFloatStateOf(0.48f) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val renderer = remember {
        GsfgShaderRenderer { fps, frameMs, isBoosted ->
            mainHandler.post {
                measuredFps = fps
                measuredFrameMs = frameMs
                if (isBoosted) {
                    afterMeasuredFps = fps
                } else {
                    beforeMeasuredFps = fps
                }
            }
        }
    }

    LaunchedEffect(gsfgEnabled, multiplier, gpuPassthrough, qualityTier, graphicsEnhancement, splitCompare, splitPosition) {
        renderer.gsfgEnabled = gsfgEnabled
        renderer.multiplier = multiplier.coerceIn(2, 4)
        renderer.gpuPassthrough = gpuPassthrough
        renderer.qualityTier = qualityTier
        renderer.hdrEnabled = graphicsEnhancement.hdrEnabled
        renderer.hdrLevel = graphicsEnhancement.hdrLevel
        renderer.crtEnabled = graphicsEnhancement.crtEnabled
        renderer.superResolution = graphicsEnhancement.superResolution
        renderer.sharpnessLevel = graphicsEnhancement.sharpnessLevel
        renderer.splitCompare = splitCompare
        renderer.splitPosition = splitPosition
    }

    val glView = remember {
        object : GLSurfaceView(ctx) {
            override fun surfaceCreated(holder: SurfaceHolder) {
                super.surfaceCreated(holder)
                applyFrameRateHint(holder.surface, targetRefreshHz)
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
                super.surfaceChanged(holder, format, w, h)
                applyFrameRateHint(holder.surface, targetRefreshHz)
            }
        }.apply {
            setEGLContextClientVersion(3)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
    }

    LaunchedEffect(targetRefreshHz, gsfgEnabled) {
        val desiredHz = if (gsfgEnabled) targetRefreshHz.coerceAtLeast(60f) else 30f
        runCatching { applyFrameRateHint(glView.holder.surface, desiredHz) }
    }

    DisposableEffect(lifecycleOwner, glView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> glView.onResume()
                Lifecycle.Event.ON_PAUSE -> glView.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            glView.onPause()
        }
    }

    val liveFpsInt = measuredFps.roundToInt().coerceAtLeast(0)
    val beforeLabel = if (beforeMeasuredFps > 0f) {
        "BEFORE: ${beforeMeasuredFps.roundToInt()} FPS • Raw"
    } else {
        "BEFORE: 720p SDR"
    }
    val afterLabel = if (afterMeasuredFps > 0f) {
        "AFTER: ${afterMeasuredFps.roundToInt()} FPS • ${String.format("%.1f", measuredFrameMs)}ms"
    } else if (liveFpsInt > 0) {
        "AFTER: $liveFpsInt FPS • ${String.format("%.1f", measuredFrameMs)}ms"
    } else {
        "AFTER: Measuring..."
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (gsfgEnabled) HudNeonGreen.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Before vs After Live GPU Showcase",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = buildString {
                            if (graphicsEnhancement.hdrEnabled) append("HDR Lv.${graphicsEnhancement.hdrLevel} • ")
                            if (graphicsEnhancement.superResolution) append("SuperRes ${graphicsEnhancement.sharpnessPct}% • ")
                            if (graphicsEnhancement.crtEnabled) append("CRT • ")
                            append(if (gsfgEnabled) "GSFG ${multiplier}x • ${targetRefreshHz.roundToInt()}Hz" else "Standard 30Hz Cap")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (gsfgEnabled) HudNeonGreen else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                PillBadge(
                    text = if (liveFpsInt > 0) "$liveFpsInt FPS (${String.format("%.1f", measuredFrameMs)}ms)" else "Sampling...",
                    color = if (gsfgEnabled) HudNeonGreen else EmberOrange
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .clip(MaterialTheme.shapes.medium)
            ) {
                AndroidView(
                    factory = { glView },
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("gsfg_gl_surface")
                )

                if (splitCompare) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .fillMaxWidth()
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        PillBadge(
                            text = beforeLabel,
                            color = EmberOrange
                        )
                        PillBadge(
                            text = afterLabel,
                            color = HudNeonGreen
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        PillBadge(
                            text = "Real GL ${liveFpsInt} FPS • ${String.format("%.1f", measuredFrameMs)} ms",
                            color = NeonCyan
                        )
                        PillBadge(
                            text = qualityTier,
                            color = ElectricViolet
                        )
                    }
                }
            }

            if (splitCompare) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Compare Split",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = splitPosition,
                        onValueChange = { splitPosition = it },
                        valueRange = 0.1f..0.9f,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("showcase_split_slider")
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = splitCompare,
                    onClick = { splitCompare = !splitCompare },
                    label = { Text(if (splitCompare) "Before/After Split: ON" else "Before/After Split: OFF") },
                    modifier = Modifier.testTag("showcase_split_toggle")
                )
                FilterChip(
                    selected = !gsfgEnabled,
                    onClick = { onToggleMode(false, "720p Perf") },
                    label = { Text("Standard (Off)") },
                    modifier = Modifier.testTag("showcase_standard_chip")
                )
                FilterChip(
                    selected = gsfgEnabled && qualityTier == "1080p Balanced",
                    onClick = { onToggleMode(true, "1080p Balanced") },
                    label = { Text("Balanced (${targetRefreshHz.roundToInt()}Hz)") },
                    modifier = Modifier.testTag("showcase_smooth_chip")
                )
                FilterChip(
                    selected = gsfgEnabled && (qualityTier == "Max Ultra" || qualityTier == "Native Ultra"),
                    onClick = { onToggleMode(true, "Max Ultra") },
                    label = { Text("Max Ultra (${targetRefreshHz.roundToInt()}Hz)") },
                    modifier = Modifier.testTag("showcase_max_chip")
                )
            }
        }
    }
}

private fun applyFrameRateHint(surface: Surface?, hz: Float) {
    if (surface == null || !surface.isValid) return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val compat = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Surface.CHANGE_FRAME_RATE_ALWAYS
        } else {
            Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS
        }
        runCatching {
            surface.setFrameRate(hz, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT, compat)
        }
    }
}

private class GsfgShaderRenderer(
    private val onStats: (fps: Float, frameMs: Float, isBoosted: Boolean) -> Unit
) : GLSurfaceView.Renderer {

    @Volatile var gsfgEnabled: Boolean = true
    @Volatile var multiplier: Int = 2
    @Volatile var gpuPassthrough: Boolean = false
    @Volatile var qualityTier: String = "Max Ultra"
    @Volatile var hdrEnabled: Boolean = true
    @Volatile var hdrLevel: Int = 5
    @Volatile var crtEnabled: Boolean = false
    @Volatile var superResolution: Boolean = true
    @Volatile var sharpnessLevel: Int = 5
    @Volatile var splitCompare: Boolean = true
    @Volatile var splitPosition: Float = 0.48f

    private var programId = 0
    private var uTimeLoc = -1
    private var uResLoc = -1
    private var uEnhanceLoc = -1
    private var uQualityLoc = -1
    private var uHdrLevelLoc = -1
    private var uCrtLoc = -1
    private var uSharpnessLoc = -1
    private var uSplitLoc = -1
    private var uMultiplierLoc = -1
    private var aPosLoc = -1

    private var widthPx = 1
    private var heightPx = 1
    private var startNs = System.nanoTime()
    private var lastFrameNs = System.nanoTime()
    private var accumNs = 0L
    private var frameCount = 0

    private val quadBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(8 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(
                floatArrayOf(
                    -1f, -1f,
                    1f, -1f,
                    -1f, 1f,
                    1f, 1f
                )
            )
            position(0)
        }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        programId = GLES30.glCreateProgram().also { prog ->
            GLES30.glAttachShader(prog, vs)
            GLES30.glAttachShader(prog, fs)
            GLES30.glLinkProgram(prog)
        }
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)

        aPosLoc = GLES30.glGetAttribLocation(programId, "aPos")
        uTimeLoc = GLES30.glGetUniformLocation(programId, "uTime")
        uResLoc = GLES30.glGetUniformLocation(programId, "uResolution")
        uEnhanceLoc = GLES30.glGetUniformLocation(programId, "uEnhance")
        uQualityLoc = GLES30.glGetUniformLocation(programId, "uQualityScale")
        uHdrLevelLoc = GLES30.glGetUniformLocation(programId, "uHdrLevel")
        uCrtLoc = GLES30.glGetUniformLocation(programId, "uCrt")
        uSharpnessLoc = GLES30.glGetUniformLocation(programId, "uSharpness")
        uSplitLoc = GLES30.glGetUniformLocation(programId, "uSplitX")
        uMultiplierLoc = GLES30.glGetUniformLocation(programId, "uMultiplier")
        startNs = System.nanoTime()
        lastFrameNs = startNs
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        widthPx = width.coerceAtLeast(1)
        heightPx = height.coerceAtLeast(1)
        GLES30.glViewport(0, 0, widthPx, heightPx)
    }

    override fun onDrawFrame(gl: GL10?) {
        if (!gsfgEnabled) {
            // Genuine 30 FPS cadence cap when GSFG / Boost is off
            val elapsedMs = (System.nanoTime() - lastFrameNs) / 1_000_000L
            val sleepMs = 33L - elapsedMs
            if (sleepMs > 1L) {
                runCatching { Thread.sleep(sleepMs) }
            }
        }

        val nowNs = System.nanoTime()
        val dtNs = (nowNs - lastFrameNs).coerceAtLeast(1L)
        lastFrameNs = nowNs
        accumNs += dtNs
        frameCount++

        if (accumNs >= 450_000_000L) {
            val fps = frameCount * 1_000_000_000f / accumNs.toFloat()
            val frameMs = (accumNs / frameCount.toFloat()) / 1_000_000f
            frameCount = 0
            accumNs = 0L
            onStats(fps, frameMs, gsfgEnabled)
        }

        val timeSec = (nowNs - startNs) / 1_000_000_000f
        val enhanceLevel = when {
            !gsfgEnabled && !hdrEnabled && !superResolution -> 0.0f
            qualityTier == "Max Ultra" || qualityTier == "Native Ultra" || gpuPassthrough -> 1.0f
            else -> 0.72f
        }
        val qualityScale = when {
            superResolution -> 1.0f
            !gsfgEnabled -> 0.25f
            qualityTier == "720p Perf" -> 0.50f
            qualityTier == "1080p Balanced" -> 0.78f
            else -> 1.0f
        }
        val hdrStrength = if (hdrEnabled) hdrLevel.coerceIn(1, 5) / 5f else 0f
        val sharpStrength = if (superResolution) sharpnessLevel.coerceIn(0, 5) / 5f else 0f
        val crtFlag = if (crtEnabled) 1f else 0f
        val splitX = if (splitCompare) splitPosition.coerceIn(0.05f, 0.95f) else -1f

        GLES30.glClearColor(0.03f, 0.04f, 0.07f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glUseProgram(programId)

        GLES30.glUniform1f(uTimeLoc, timeSec)
        GLES30.glUniform2f(uResLoc, widthPx.toFloat(), heightPx.toFloat())
        GLES30.glUniform1f(uEnhanceLoc, enhanceLevel)
        GLES30.glUniform1f(uQualityLoc, qualityScale)
        GLES30.glUniform1f(uHdrLevelLoc, hdrStrength)
        GLES30.glUniform1f(uCrtLoc, crtFlag)
        GLES30.glUniform1f(uSharpnessLoc, sharpStrength)
        GLES30.glUniform1f(uSplitLoc, splitX)
        GLES30.glUniform1f(uMultiplierLoc, if (gsfgEnabled) multiplier.toFloat() else 1f)

        GLES30.glEnableVertexAttribArray(aPosLoc)
        GLES30.glVertexAttribPointer(aPosLoc, 2, GLES30.GL_FLOAT, false, 0, quadBuffer)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(aPosLoc)
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, src)
        GLES30.glCompileShader(shader)
        return shader
    }

    companion object {
        private const val VERTEX_SHADER = """#version 300 es
            in vec2 aPos;
            void main() {
                gl_Position = vec4(aPos, 0.0, 1.0);
            }
        """

        private const val FRAGMENT_SHADER = """#version 300 es
            precision highp float;
            uniform float uTime;
            uniform vec2 uResolution;
            uniform float uEnhance;
            uniform float uQualityScale;
            uniform float uHdrLevel;
            uniform float uCrt;
            uniform float uSharpness;
            uniform float uSplitX;
            uniform float uMultiplier;
            out vec4 fragColor;

            vec3 renderScene(vec2 uv, float t, float enhance, float hdr, float mult) {
                vec3 skyTop = mix(vec3(0.08, 0.09, 0.12), vec3(0.03, 0.02, 0.18), max(enhance, hdr));
                vec3 skyHorizon = mix(vec3(0.22, 0.21, 0.24), vec3(1.0, 0.38, 0.12), hdr * 0.90 + enhance * 0.25);
                float horizon = 0.04;
                vec3 col = mix(skyHorizon, skyTop, smoothstep(horizon, 0.85, uv.y));

                // Procedural mountain ridges near horizon for fine edge clarity testing
                float mtn = horizon + 0.09 * abs(sin(uv.x * 4.5 + 0.4)) + 0.045 * sin(uv.x * 13.0);
                if (uv.y >= horizon && uv.y < mtn) {
                    float ridge = smoothstep(mtn - 0.008, mtn, uv.y);
                    col = mix(vec3(0.05, 0.06, 0.09), vec3(0.25, 0.55, 0.95) * (0.4 + hdr * 0.9), ridge * max(enhance, hdr));
                }

                // High-speed 3D perspective floor grid
                if (uv.y < horizon) {
                    float z = 0.26 / max(horizon - uv.y, 0.01);
                    float x = uv.x * z;
                    float scrollZ = z + t * (1.8 + enhance * 1.4);
                    float gx = abs(fract(x * 0.85) - 0.5);
                    float gz = abs(fract(scrollZ * 0.85) - 0.5);
                    float subX = abs(fract(x * 3.4) - 0.5);
                    float subZ = abs(fract(scrollZ * 3.4) - 0.5);
                    float grid = min(gx, gz);
                    float subGrid = min(subX, subZ);
                    float gridMask = 1.0 - smoothstep(0.0, mix(0.09, 0.018, enhance), grid);
                    float subMask = (1.0 - smoothstep(0.0, 0.04, subGrid)) * 0.35 * enhance;
                    vec3 gridCol = mix(vec3(0.30, 0.34, 0.38), vec3(0.0, 0.95, 1.0), max(enhance, hdr));
                    float fog = exp(-z * 0.075);
                    col = mix(vec3(0.03, 0.04, 0.06), gridCol * (0.55 + hdr * 1.25), clamp(gridMask + subMask, 0.0, 1.0)) * fog;
                }

                // Quantize motion cadence slightly on unboosted Before side
                float motionT = (enhance < 0.2) ? (floor(t * 15.0) / 15.0) : t;
                vec2 orbPos = vec2(sin(motionT * 1.35) * 0.48, 0.24 + cos(motionT * 2.1) * 0.09);
                vec2 rel = uv - orbPos;
                float d = length(rel);
                float angle = atan(rel.y, rel.x) + motionT * 1.6;
                float hexMod = 0.16 + 0.014 * cos(angle * 6.0) * enhance;
                float core = smoothstep(hexMod, hexMod - 0.015, d);
                float rim = smoothstep(hexMod + 0.045, hexMod - 0.01, d) * (1.0 - core);
                float spec = pow(max(0.0, 1.0 - length(rel - vec2(-0.045, 0.045)) * 8.0), 3.0) * (0.25 + enhance * 0.9);
                float bloom = exp(-d * mix(9.0, 3.6, hdr)) * (0.18 + hdr * 1.15);

                vec3 orbCol = mix(vec3(0.45, 0.48, 0.52), vec3(1.0, 0.48, 0.14), max(enhance, hdr));
                vec3 rimCol = mix(vec3(0.32, 0.34, 0.38), vec3(0.55, 0.35, 1.0), max(enhance, hdr));
                col += rimCol * bloom + orbCol * core + vec3(1.0) * spec + vec3(0.0, 0.95, 1.0) * rim * max(enhance, hdr);

                // Orbiting particle with GSFG motion vectors
                int trailSteps = int(clamp(mult, 1.0, 4.0));
                for (int i = 0; i < 4; i++) {
                    if (i >= trailSteps) break;
                    float lag = float(i) * 0.045;
                    float a = (motionT - lag) * 2.8;
                    vec2 sat = orbPos + vec2(cos(a) * 0.30, sin(a * 1.4) * 0.12);
                    float sd = length(uv - sat);
                    float fade = (i == 0) ? 1.0 : (0.45 / float(i));
                    col += vec3(0.0, 1.0, 0.65) * exp(-sd * 26.0) * fade * (0.45 + enhance * 0.85);
                }

                // HDR dynamic contrast & vibrance tone-mapping
                if (hdr > 0.05) {
                    col = pow(max(col, 0.0), vec3(mix(1.0, 0.82, hdr)));
                    float lum = dot(col, vec3(0.299, 0.587, 0.114));
                    col = mix(vec3(lum), col, 1.0 + hdr * 0.75);
                }
                return clamp(col, 0.0, 1.0);
            }

            void main() {
                vec2 res = max(uResolution, vec2(1.0));
                float normX = gl_FragCoord.x / res.x;
                bool isBeforeSide = (uSplitX > 0.0) && (normX < uSplitX);

                float effEnhance = isBeforeSide ? 0.0 : uEnhance;
                float effQuality = isBeforeSide ? 0.18 : uQualityScale;
                float effHdr = isBeforeSide ? 0.0 : uHdrLevel;
                float effSharp = isBeforeSide ? 0.0 : uSharpness;
                float effCrt = isBeforeSide ? 0.0 : uCrt;
                float effMult = isBeforeSide ? 1.0 : uMultiplier;

                // Pixelated low-res sampling on Before side vs native pixel grid on After side
                float stepPx = mix(7.5, 1.0, effQuality);
                vec2 sampleFrag = floor(gl_FragCoord.xy / stepPx) * stepPx + stepPx * 0.5;
                vec2 uv = (sampleFrag - 0.5 * res) / res.y;

                vec3 c = renderScene(uv, uTime, effEnhance, effHdr, effMult);

                // Super Resolution CAS-style sharpening kernel driven by Sharpness (0..100%)
                if (effSharp > 0.02) {
                    vec2 eps = vec2(1.5 / res.y, 0.0);
                    vec3 cN = renderScene(uv + eps.yx, uTime, effEnhance, effHdr, effMult);
                    vec3 cS = renderScene(uv - eps.yx, uTime, effEnhance, effHdr, effMult);
                    vec3 cE = renderScene(uv + eps.xy, uTime, effEnhance, effHdr, effMult);
                    vec3 cW = renderScene(uv - eps.xy, uTime, effEnhance, effHdr, effMult);
                    vec3 blur = (cN + cS + cE + cW) * 0.25;
                    c = clamp(c + (c - blur) * (effSharp * 1.15), 0.0, 1.0);
                }

                // CRT phosphor scanlines + aperture vignette when CRT effect is active
                if (effCrt > 0.5) {
                    float scan = 0.80 + 0.20 * sin(gl_FragCoord.y * 1.45);
                    float grille = 0.90 + 0.10 * sin(gl_FragCoord.x * 1.8);
                    vec2 centered = (gl_FragCoord.xy / res) - 0.5;
                    float vig = clamp(1.0 - dot(centered, centered) * 0.55, 0.45, 1.0);
                    c *= scan * grille * vig;
                }

                // Crisp divider line for Before / After comparison
                if (uSplitX > 0.0 && abs(normX - uSplitX) < (2.5 / res.x)) {
                    c = vec3(0.0, 0.95, 0.65);
                }

                fragColor = vec4(c, 1.0);
            }
        """
    }
}
