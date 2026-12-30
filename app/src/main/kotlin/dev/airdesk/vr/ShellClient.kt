package dev.airdesk.vr

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import rikka.shizuku.Shizuku

/** Shizuku state and connection to ShellService. */
class ShellClient(
    private val context: Context,
    private val onReady: () -> Unit,
    private val onFailed: (String) -> Unit,
    private val onLost: () -> Unit,
) {
    enum class State { UNSUPPORTED, NOT_INSTALLED, NOT_RUNNING, NO_PERMISSION, READY }

    @Volatile
    private var shizukuService: IShellService? = null
    @Volatile
    private var wirelessService: IShellService? = null
    @Volatile
    var wirelessConnecting = false
        private set
    val service: IShellService?
        get() = wirelessService ?: shizukuService
    @Volatile private var closing = false

    private val args = Shizuku.UserServiceArgs(ComponentName(context.packageName, ShellService::class.java.name))
        .daemon(false)
        .processNameSuffix("shell")
        .debuggable(BuildConfig.DEBUG)
        .version(BuildConfig.VERSION_CODE)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            shizukuService = IShellService.Stub.asInterface(binder)
            if (service != null) onReady()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            shizukuService = null
            if (!closing && service == null) onLost()
        }
    }

    fun attachWireless(svc: IShellService) {
        if (closing) return
        wirelessService = svc
        wirelessConnecting = false
        runCatching {
            svc.asBinder().linkToDeath({
                if (wirelessService === svc) {
                    wirelessService = null
                    if (!closing && shizukuService == null) onLost()
                }
            }, 0)
        }.onFailure {
            wirelessService = null
            onFailed("App host disconnected · tap to retry")
            return
        }
        onReady()
    }

    fun bind() {
        if (closing) return
        if (service != null) { onReady(); return }
        if (!WirelessSetup.connected() && state(context) == State.READY) {
            runCatching { Shizuku.bindUserService(args, connection) }
                .onFailure { Log.w("VYRA", "bindUserService", it); onFailed("Check Shizuku and tap to retry") }
        } else if (WirelessSetup.isPaired(context) && !wirelessConnecting) {
            wirelessConnecting = true
            WirelessSetup.connect(context, shell = this) { message, ok ->
                if (!ok && !closing) {
                    wirelessConnecting = false
                    onFailed(message)
                }
            }
        }
    }

    fun unbind() {
        closing = true
        WirelessSetup.disconnect(this)
        wirelessService = null
        if (Shizuku.pingBinder()) runCatching { Shizuku.unbindUserService(args, connection, true) }
        shizukuService = null
    }

    inline fun <T> call(block: (IShellService) -> T): T? {
        val s = service ?: return null
        return try {
            block(s)
        } catch (e: RemoteException) {
            Log.w("VYRA", "shell", e)
            null
        }
    }

    companion object {
        const val SHIZUKU = "moe.shizuku.privileged.api"

        fun supported() = Build.VERSION.SDK_INT >= 30

        fun isReady() = supported() && Shizuku.pingBinder() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED

        fun canConnect(context: Context) = supported() && (isReady() || WirelessSetup.isPaired(context))

        fun state(context: Context): State = when {
            !supported() -> State.UNSUPPORTED
            Shizuku.pingBinder() ->
                if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) State.READY else State.NO_PERMISSION
            runCatching { context.packageManager.getPackageInfo(SHIZUKU, 0) }.isSuccess -> State.NOT_RUNNING
            else -> State.NOT_INSTALLED
        }
    }
}
