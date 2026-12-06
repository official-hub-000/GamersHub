package com.gamehub.fg

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * GameHub's AI frame generation control block, byte for byte.
 *
 * The layout is taken from GameHub 6.0.1 itself (as documented in BannerHub's
 * `BhFrameGenWriter`, "Mirrors GameHub 6.0.1 IPC layout"). It is a 10-byte memory-mapped file the
 * graphics compositor reads every frame:
 *
 * ```
 *  0-1  uint16  FPS limit              -- owned by the launcher; this app does not touch it
 *  2    uint8   enabled (0/1)
 *  3    uint8   NativeRenderingMode    -- owned by the launcher; this app does not touch it
 *  4-7  float32 flowScale, clamped 0.2 .. 1.0
 *  8    uint8   model (0 = standard, 1 = clear)
 *  9    uint8   multiplier (GameHub ships 2 only)
 * ```
 *
 * Bytes 0-1 and 3 are deliberately left alone. Writing them would fight whichever component owns
 * them, and in BannerHub's case that fight was real enough to need a launch-time hook to undo the
 * clobbering.
 */
object ControlBlock {
    const val SIZE = 10

    /** What the shim will actually read back. */
    data class State(
        val enabled: Boolean,
        val flowScale: Float,
        val model: Int,
        val multiplier: Int,
        val fpsLimit: Int,
    )

    fun read(file: File): State? {
        if (!file.exists() || file.length() < SIZE) return null
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val b = ByteArray(SIZE)
                raf.readFully(b)
                val bb = java.nio.ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
                State(
                    enabled = b[2].toInt() != 0,
                    flowScale = bb.getFloat(4),
                    model = b[8].toInt() and 0x01,
                    multiplier = b[9].toInt(),
                    fpsLimit = bb.getShort(0).toInt() and 0xFFFF,
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Write the fps limit at bytes 0-1, which the frame-generation controls deliberately never touch.
     *
     * A zero means "no limit", which is what the field means when a launcher has not set one. This is
     * the only writer of those two bytes in the app, and it exists because a battery profile's cap is
     * exactly what the field is for.
     */
    fun writeFpsLimit(file: File, fps: Int): Boolean = try {
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { raf ->
            if (raf.length() < SIZE) raf.setLength(SIZE.toLong())
            val buf = raf.channel.map(FileChannel.MapMode.READ_WRITE, 0, SIZE.toLong())
            buf.order(ByteOrder.LITTLE_ENDIAN)
            buf.putShort(0, fps.coerceIn(0, 240).toShort())
            buf.force()
        }
        true
    } catch (_: Exception) {
        false
    }

    /**
     * Write only the bytes this app owns.
     *
     * Never truncates an existing file and never rewrites bytes 0-1 or 3: the compositor and the
     * launcher read those, and a wrong value there changes frame pacing while the user is playing.
     */
    fun write(file: File, enabled: Boolean, flowScale: Float, model: Int, multiplier: Int): Boolean {
        return try {
            file.parentFile?.mkdirs()
            RandomAccessFile(file, "rw").use { raf ->
                if (raf.length() < SIZE) raf.setLength(SIZE.toLong())
                val buf = raf.channel.map(FileChannel.MapMode.READ_WRITE, 0, SIZE.toLong())
                buf.order(ByteOrder.LITTLE_ENDIAN)
                buf.put(2, if (enabled) 1 else 0)
                buf.putFloat(4, flowScale.coerceIn(0.2f, 1.0f))
                buf.put(8, (model and 0x01).toByte())
                buf.put(9, multiplier.coerceIn(2, 4).toByte())
                buf.force()
            }
            true
        } catch (_: Exception) {
            false
        }
    }
}
