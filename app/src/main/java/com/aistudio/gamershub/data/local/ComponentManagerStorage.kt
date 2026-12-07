package com.aistudio.gamershub.data.local

import android.content.Context
import com.aistudio.gamershub.data.model.ComponentCategory
import com.aistudio.gamershub.data.model.ComponentEntry
import com.aistudio.gamershub.data.model.PerGameConfig
import com.aistudio.gamershub.data.network.ComponentReposClient
import com.github.luben.zstd.ZstdInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.zip.ZipInputStream

object ComponentManagerStorage {
    fun componentsDir(ctx: Context): File =
        File(ctx.filesDir, "usr/home/components").apply { mkdirs() }

    fun backupsDir(ctx: Context): File =
        File(ctx.filesDir, "usr/home/components_backup").apply { mkdirs() }

    fun listInstalled(ctx: Context): List<ComponentEntry> {
        val root = componentsDir(ctx)
        val backups = backupsDir(ctx)
        val sp = PrefsStore.sourcesPrefs(ctx)
        val dirs = root.listFiles()?.filter { it.isDirectory } ?: return emptyList()
        return dirs.sortedBy { it.name.lowercase() }.map { dir ->
            val explicitType = sp.getString("${dir.name}:type", "").orEmpty()
            val category = ComponentReposClient.detectCategory(dir.name, explicitType)
            val (totalSize, fileCount) = computeDirStats(dir)
            ComponentEntry(
                name = dir.name,
                path = dir.absolutePath,
                category = category,
                sizeBytes = totalSize,
                fileCount = fileCount,
                hasBackup = File(backups, dir.name).exists(),
                isBannerHubManaged = sp.contains(dir.name)
            )
        }
    }

    suspend fun extractArchiveToComponent(
        ctx: Context,
        archiveInput: InputStream,
        preferredName: String,
        repoLabel: String,
        sourceUrl: String = "",
        categoryHint: ComponentCategory? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = preferredName
                .substringBeforeLast(".tar.zst")
                .substringBeforeLast(".tar.xz")
                .substringBeforeLast(".tar.gz")
                .substringBeforeLast(".tzst")
                .substringBeforeLast(".wcp")
                .substringBeforeLast(".zip")
                .replace(Regex("[^a-zA-Z0-9._\\-+]"), "_")
                .ifEmpty { "component_${System.currentTimeMillis()}" }

            val targetDir = File(componentsDir(ctx), cleanName)
            val backupDir = File(backupsDir(ctx), cleanName)
            if (targetDir.exists()) {
                backupDir.deleteRecursively()
                targetDir.copyRecursively(backupDir, overwrite = true)
                targetDir.deleteRecursively()
            }
            targetDir.mkdirs()

            val bis = BufferedInputStream(archiveInput, 64 * 1024)
            bis.mark(16)
            val magic = ByteArray(6)
            val read = bis.read(magic)
            bis.reset()

            if (read >= 2 && magic[0] == 0x50.toByte() && magic[1] == 0x4B.toByte()) {
                extractZip(bis, targetDir)
            } else if (read >= 4 &&
                magic[0] == 0x28.toByte() &&
                magic[1] == 0xB5.toByte() &&
                magic[2] == 0x2F.toByte() &&
                magic[3] == 0xFD.toByte()
            ) {
                ZstdInputStream(bis).use { zis -> extractTar(zis, targetDir) }
            } else if (read >= 6 &&
                magic[0] == 0xFD.toByte() &&
                magic[1] == 0x37.toByte() &&
                magic[2] == 0x7A.toByte() &&
                magic[3] == 0x58.toByte() &&
                magic[4] == 0x5A.toByte() &&
                magic[5] == 0x00.toByte()
            ) {
                XZInputStream(bis).use { xzis -> extractTar(xzis, targetDir) }
            } else if (read >= 2 && magic[0] == 0x1F.toByte() && magic[1] == 0x8B.toByte()) {
                GzipCompressorInputStream(bis).use { gzis -> extractTar(gzis, targetDir) }
            } else {
                extractZip(bis, targetDir)
            }

            val cat = categoryHint ?: ComponentReposClient.detectCategory(cleanName)
            PrefsStore.sourcesPrefs(ctx).edit().apply {
                putString(cleanName, repoLabel)
                putString("$cleanName:type", cat.badge)
                if (sourceUrl.isNotEmpty()) {
                    putString("dl:$sourceUrl", "1")
                    putString("url_for:$cleanName", sourceUrl)
                }
            }.apply()
            cleanName
        }
    }

    fun backupComponent(ctx: Context, name: String): Boolean {
        val src = File(componentsDir(ctx), name)
        if (!src.exists()) return false
        val dst = File(backupsDir(ctx), name)
        dst.deleteRecursively()
        return src.copyRecursively(dst, overwrite = true)
    }

    fun restoreComponent(ctx: Context, name: String): Boolean {
        val bkp = File(backupsDir(ctx), name)
        if (!bkp.exists()) return false
        val dst = File(componentsDir(ctx), name)
        dst.deleteRecursively()
        return bkp.copyRecursively(dst, overwrite = true)
    }

    fun removeComponent(ctx: Context, name: String): Boolean {
        val dir = File(componentsDir(ctx), name)
        val ok = !dir.exists() || dir.deleteRecursively()
        if (ok) {
            val sp = PrefsStore.sourcesPrefs(ctx)
            val url = sp.getString("url_for:$name", null)
            sp.edit().apply {
                remove(name)
                remove("$name:type")
                remove("url_for:$name")
                if (url != null) remove("dl:$url")
            }.apply()
        }
        return ok
    }

    fun removeAllManaged(ctx: Context): Int {
        val managed = listInstalled(ctx).filter { it.isBannerHubManaged }
        var removed = 0
        managed.forEach { if (removeComponent(ctx, it.name)) removed++ }
        return removed
    }

    // ── FrameGen 10-byte mmap & Vulkan ICD provisioning ──────────────────────
    fun writeFrameGenBinaryControl(ctx: Context, cfg: PerGameConfig) {
        runCatching {
            val etcDir = File(ctx.filesDir, "usr/etc").apply { mkdirs() }
            val controlFile = File(etcDir, "gamescope.control")
            RandomAccessFile(controlFile, "rw").use { raf ->
                if (raf.length() < 10L) raf.setLength(10L)
                val buf = raf.channel.map(FileChannel.MapMode.READ_WRITE, 0, 10)
                buf.order(ByteOrder.LITTLE_ENDIAN)
                buf.putShort(0, cfg.fpsLimit.coerceIn(0, 240).toShort())
                buf.put(2, if (cfg.frameGenEnabled) 1.toByte() else 0.toByte())
                buf.putFloat(4, cfg.frameGenFlowScale.coerceIn(0.2f, 1.0f))
                buf.put(8, (cfg.frameGenModel and 0x01).toByte())
                buf.put(9, 2.toByte())
                buf.force()
            }

            val libDir = File(ctx.filesDir, "usr/lib").apply { mkdirs() }
            val soFile = File(libDir, "libGameScopeVK.so")
            if (!soFile.exists() || soFile.length() == 0L) {
                ctx.assets.open("bannerhub/libGameScopeVK.so").use { input ->
                    FileOutputStream(soFile).use { output -> input.copyTo(output) }
                }
            }
            val icdDir = File(ctx.filesDir, "usr/home/steamuser/.config/vulkan/icd.d").apply { mkdirs() }
            val icdFile = File(icdDir, "GameScopeVK_icd.json")
            val json = """
                {
                  "file_format_version": "1.0.0",
                  "ICD": {
                    "library_path": "${soFile.absolutePath}",
                    "api_version": "1.3.216"
                  }
                }
            """.trimIndent()
            icdFile.writeText(json)
        }
    }

    private fun extractZip(input: InputStream, destRoot: File) {
        val rootCanonical = destRoot.canonicalPath + File.separator
        ZipInputStream(input).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val outFile = File(destRoot, entry.name)
                if (outFile.canonicalPath.startsWith(rootCanonical)) {
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos -> zis.copyTo(fos) }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }

    private fun extractTar(input: InputStream, destRoot: File) {
        val rootCanonical = destRoot.canonicalPath + File.separator
        TarArchiveInputStream(input).use { tis ->
            var entry = tis.nextEntry
            while (entry != null) {
                val outFile = File(destRoot, entry.name)
                if (outFile.canonicalPath.startsWith(rootCanonical)) {
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos -> tis.copyTo(fos) }
                    }
                }
                entry = tis.nextEntry
            }
        }
    }

    private fun computeDirStats(dir: File): Pair<Long, Int> {
        var bytes = 0L
        var files = 0
        dir.walkTopDown().forEach {
            if (it.isFile) {
                bytes += it.length()
                files++
            }
        }
        return bytes to files
    }
}
