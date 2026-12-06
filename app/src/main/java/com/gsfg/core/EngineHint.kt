package com.gsfg.core

import java.io.File

/**
 * Guess which engine the captured app is running, from files it leaves on disk.
 *
 * ## Why this reads files instead of asking the GPU
 *
 * There is no API that tells one app what engine another app is running. The honest options are
 * to read the target package's own files, or to guess from the package name. This does both, in
 * that order of confidence, and reports which method produced the answer — a name derived from a
 * package string is a hint, not a detection, and the HUD's export says so.
 *
 * ## What it can and cannot see
 *
 * With `MediaProjection` the app knows the captured package name. Files under that package's data
 * directory are not readable to us (Android sandboxes them), but files the engine writes to shared
 * storage are, and several engines write exactly the kind of file that names them:
 *
 *  * **Unity** writes `com.unity3d.player.UnityPlayerActivity` into the package, and games often
 *    leave `Unity/` directories or a `globalgamemanagers` file in external storage.
 *  * **Unreal** writes `UE4Game/`, and the `gameinfo.txt` / `*.uproject` fragments the source
 *    screenshot's error box refers to.
 *  * **Godot** leaves `.pck` / `export_presets.cfg` fragments.
 *  * **Cocos** and **GameMaker** name themselves in their data folders.
 *
 * When nothing is found the answer is "unknown, and here is what was looked for" rather than a
 * plausible-sounding engine name. Getting this wrong is worse than not having it: the whole point of
 * showing the engine is to tell the user something true about the app they are boosting.
 */
internal object EngineHint {

    /** What was found, and how confident it is. */
    data class Result(
        val name: String,
        val evidence: String,
        /** True only when a file the engine itself wrote was found, not a guess from a package name. */
        val fromFile: Boolean
    ) {
        val label: String
            get() = if (fromFile) name else "$name (package name only)"
    }

    /**
     * Engine signatures by the paths they leave in shared storage.
     *
     * Ordered: the first hit wins, because a game can ship a Unity library inside an Unreal shell
     * and the engine that owns the main loop is the more specific match.
     */
    private val FILE_SIGNATURES = listOf(
        Triple("Unreal Engine", listOf("UE4Game", "UE5Game", "UnrealGame"), ".uproject"),
        Triple("Unity", listOf("Unity", "unity3d"), "globalgamemanagers"),
        Triple("Godot", listOf("Godot", "godot"), ".pck"),
        Triple("GameMaker", listOf("GameMakerStudio2", "yoyogames"), "data.win"),
        Triple("Cocos2d-x", listOf("cocos2d", "CocosCreator"), "project.json"),
        Triple("LibGDX", listOf("libgdx"), null),
        Triple("Flutter", listOf("flutter"), null),
        Triple("Cordova/WebView", listOf("cordova"), null),
    )

    /**
     * Package-name fragments that are reliable enough to be worth reporting as a hint.
     *
     * These are used only when no file matched, and [Result.fromFile] stays false so the UI can
     * mark them as weaker evidence.
     */
    private val PACKAGE_HINTS = listOf(
        "unity" to "Unity",
        "unreal" to "Unreal Engine",
        "ue4" to "Unreal Engine",
        "godot" to "Godot",
        "gamemaker" to "GameMaker",
        "yoyo" to "GameMaker",
        "cocos" to "Cocos2d-x",
        "libgdx" to "LibGDX",
    )

    private val ROOTS = listOf(
        "/sdcard/Android/data",
        "/sdcard/Android/obb",
        "/sdcard",
        "/storage/emulated/0/Android/data",
    )

    /** Directories to look in for [packageName], in order of decreasing specificity. */
    private fun candidates(packageName: String): List<File> = buildList {
        for (root in ROOTS) {
            if (packageName.isNotBlank()) {
                add(File("$root/$packageName/files"))
                add(File("$root/$packageName"))
            }
            add(File(root))
        }
    }.filter { runCatching { it.isDirectory }.getOrDefault(false) }

    /**
     * Detect for [packageName]. Never throws: a missing directory is the normal case, not an error.
     */
    fun detect(packageName: String): Result {
        if (packageName.isBlank()) {
            return Result("unknown", "no package name was recorded for the captured app", false)
        }

        for (dir in candidates(packageName)) {
            for ((engine, folders, marker) in FILE_SIGNATURES) {
                for (folder in folders) {
                    val hit = File(dir, folder)
                    if (runCatching { hit.exists() }.getOrDefault(false)) {
                        return Result(engine, "found ${hit.path}", true)
                    }
                }
                if (marker != null) {
                    // One level down only: a deep walk of a 20 GB game folder to find a filename is
                    // not worth stalling the capture thread for.
                    val found = runCatching {
                        dir.listFiles()?.firstOrNull { child ->
                            child.isDirectory && child.listFiles()?.any { it.name == marker } == true
                        }
                    }.getOrNull()
                    if (found != null) {
                        return Result(engine, "found $marker under ${found.path}", true)
                    }
                }
            }
        }

        // No file matched: fall back to the package name, and say that is all it is.
        val lower = packageName.lowercase()
        for ((fragment, engine) in PACKAGE_HINTS) {
            if (lower.contains(fragment)) {
                return Result(engine, "the package name contains \"$fragment\"", false)
            }
        }
        return Result("unknown", "no engine marker found for $packageName", false)
    }

    /** The list of places checked, for the HUD's "why is this unknown" detail. */
    fun searched(packageName: String): String =
        candidates(packageName).joinToString(", ") { it.path }.ifBlank { "nothing readable" }
}
