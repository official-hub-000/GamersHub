package com.aistudio.gamershub.data.local

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import com.aistudio.gamershub.service.GameModeService
import com.aistudio.gamershub.service.IGameModeService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Explicit, per-game opt-in. Shizuku does not inject frame generation. */
object ShizukuGameMode {
    private const val REQUEST_CODE = 4812

    suspend fun applyGameMode(context: Context, packageName: String, performance: Boolean): String {
        require(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) { "Android Game Mode requires Android 12 or newer" }
        require(packageName.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))) { "Select an installed game first" }
        ensurePermission()

        val args = Shizuku.UserServiceArgs(ComponentName(context, GameModeService::class.java))
            .daemon(false)
            .processNameSuffix("gamemode")
            .tag("gamemode")
            .version(2)
        var connection: ServiceConnection? = null
        try {
            val service = withTimeout(20_000) {
                suspendCancellableCoroutine<IGameModeService> { continuation ->
                    val conn = object : ServiceConnection {
                        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                            if (continuation.isActive) {
                                if (binder != null) continuation.resume(IGameModeService.Stub.asInterface(binder))
                                else continuation.resumeWithException(IllegalStateException("Shizuku returned no service"))
                            }
                        }
                        override fun onServiceDisconnected(name: ComponentName?) {
                            if (continuation.isActive) continuation.resumeWithException(IllegalStateException("Shizuku disconnected"))
                        }
                    }
                    connection = conn
                    try {
                        Shizuku.bindUserService(args, conn)
                    } catch (e: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }
                }
            }
            return withContext(Dispatchers.IO) { service.setGameMode(packageName, performance) }
        } finally {
            connection?.let { runCatching { Shizuku.unbindUserService(args, it, true) } }
        }
    }

    suspend fun verifyPrivilege(): String {
        ensurePermission()
        return when (val uid = Shizuku.getUid()) {
            0 -> "Shizuku is running as root. GSFG is not connected to Android games."
            2000 -> "Shizuku is running as ADB shell, not root. GSFG is not connected to Android games."
            else -> "Shizuku is running with UID $uid, not root. GSFG is not connected to Android games."
        }
    }

    private suspend fun ensurePermission() {
        check(Shizuku.pingBinder()) { "Start Shizuku first, then try again" }
        check(!Shizuku.isPreV11()) { "Shizuku v11 or newer is required" }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            check(!Shizuku.shouldShowRequestPermissionRationale()) { "Allow GamersHub in Shizuku settings first" }
            check(withTimeout(60_000) { requestPermission() }) { "Shizuku permission was denied" }
        }
    }

    private suspend fun requestPermission(): Boolean = suspendCancellableCoroutine { continuation ->
        val listener = object : Shizuku.OnRequestPermissionResultListener {
            override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                if (requestCode != REQUEST_CODE) return
                Shizuku.removeRequestPermissionResultListener(this)
                if (continuation.isActive) continuation.resume(grantResult == PackageManager.PERMISSION_GRANTED)
            }
        }
        Shizuku.addRequestPermissionResultListener(listener)
        continuation.invokeOnCancellation { Shizuku.removeRequestPermissionResultListener(listener) }
        try {
            Shizuku.requestPermission(REQUEST_CODE)
        } catch (e: Exception) {
            Shizuku.removeRequestPermissionResultListener(listener)
            if (continuation.isActive) continuation.resumeWithException(e)
        }
    }
}
