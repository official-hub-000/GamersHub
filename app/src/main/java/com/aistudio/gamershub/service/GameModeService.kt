package com.aistudio.gamershub.service

import java.util.concurrent.TimeUnit

/** Runs only through Shizuku's user-service process, under its shell or root identity. */
class GameModeService : IGameModeService.Stub() {
    override fun setGameMode(packageName: String, performance: Boolean): String {
        require(packageName.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))) {
            "Invalid package name"
        }
        val mode = if (performance) "performance" else "standard"
        val process = ProcessBuilder("/system/bin/cmd", "game", "mode", mode, packageName)
            .redirectErrorStream(true)
            .start()
        if (!process.waitFor(15, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return "Game Mode command timed out"
        }
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim().take(500)
        return if (process.exitValue() == 0) {
            "Android accepted the $mode mode request for $packageName. Effects depend on the device and game."
        } else {
            "Game Mode failed (${process.exitValue()}): ${output.ifEmpty { "no details" }}"
        }
    }

    override fun destroy() {
        kotlin.system.exitProcess(0)
    }
}
