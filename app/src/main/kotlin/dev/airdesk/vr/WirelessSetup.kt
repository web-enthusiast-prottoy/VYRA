package dev.airdesk.vr

import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.util.Log
import android.widget.EditText
import android.widget.Toast
import io.github.muntashirakon.adb.android.AdbMdns
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * On-device Wireless Debugging pairing & app-display launcher (ported from Batash VR's ChatGPT update)
 * so Android apps can run inside VYRA without installing Shizuku.
 */
object WirelessSetup {
    private const val CHANNEL = "pair"
    private const val NOTIF_ID = 47
    private const val PREFS = "workspace"
    private const val KEY_PAIRED = "pairedApps"

    private val ui = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "VYRA-Wireless").apply { isDaemon = true } }
    private val generation = AtomicInteger(0)

    @Volatile private var pendingAction: String? = null
    @Volatile private var pendingContext: Context? = null
    @Volatile private var statusCallback: ((String, Boolean) -> Unit)? = null
    // The setup screen and VR share one live shell. All ownership changes run on the main thread.
    private class Session : DisplayBridge.Listener {
        val id: UUID = UUID.randomUUID()
        override fun getSessionId() = id.toString()
        @Volatile var adb: PhoneAdb? = null
        var service: IShellService? = null
        var client: ShellClient? = null
        val callbacks = mutableListOf<(String, Boolean) -> Unit>()

        override fun onDisplayServiceReady(service: IShellService) {
            if (current !== this || !service.asBinder().isBinderAlive) {
                onDisplayServiceFailed("App host stopped · tap the app to retry")
                return
            }
            this.service = service
            client?.attachWireless(service) ?: ui.postDelayed(expireIdle, 120_000)
            notifyStatus("Wireless Android app host connected", true)
        }

        override fun onDisplayServiceFailed(reason: String) {
            if (current !== this || service != null) return
            disconnect()
            notifyStatus(reason, false)
        }

        private fun notifyStatus(message: String, ok: Boolean) {
            val pending = callbacks.toList()
            callbacks.clear()
            pending.forEach { it(message, ok) }
        }
    }
    @Volatile private var current: Session? = null
    private val expireIdle = Runnable { if (current?.client == null) disconnect() }

    fun connected() = current?.service?.asBinder()?.isBinderAlive == true

    fun liveService(): IShellService? = current?.service?.takeIf { it.asBinder().isBinderAlive }

    private val pairTimeout = Runnable { finishNotification(null, "Pairing expired · open a fresh code") }

    fun isPaired(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_PAIRED, false)

    fun showDialog(
        activity: Activity,
        requestNotifPermission: () -> Unit,
        onStatus: (String, Boolean) -> Unit,
    ) {
        val paired = isPaired(activity)
        val options = arrayOf(
            if (paired) "Connect Wireless Apps now" else "Pair on this phone (Recommended)",
            "Pair with new code",
            "Enter code and pairing port",
            "Connect with manual port",
            "Forget pairing",
        )
        AlertDialog.Builder(activity)
            .setTitle("Wireless debugging · No Shizuku needed")
            .setItems(options) { _, idx ->
                when {
                    idx == 0 && paired -> connect(activity, 0, onStatus = onStatus)
                    idx <= 1 -> AlertDialog.Builder(activity)
                        .setTitle("Pair on this phone")
                        .setMessage(
                            "Enable Wireless debugging on Wi-Fi, tap 'Pair device with pairing code', " +
                                "then reply to VYRA's notification with the 6-digit code and pairing port (e.g. 123456 37123).",
                        )
                        .setPositiveButton("Open settings") { _, _ ->
                            startNotificationPairing(activity, requestNotifPermission, onStatus)
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                    idx == 2 -> showManualDialog(activity, pair = true, onStatus = onStatus)
                    idx == 3 -> showManualDialog(activity, pair = false, onStatus = onStatus)
                    else -> forget(activity) { msg -> onStatus(msg, false) }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showManualDialog(activity: Activity, pair: Boolean, onStatus: (String, Boolean) -> Unit) {
        val field = EditText(activity).apply {
            isSaveEnabled = false
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            hint = if (pair) "Six digits and port (e.g. 123456 37123)" else "Connection port"
        }
        AlertDialog.Builder(activity)
            .setTitle(if (pair) "Pair in split screen" else "Connect Wireless Apps")
            .setMessage(
                if (pair) "Keep the Android pairing dialog open in split screen. Enter the six digits, a space, and the pairing port."
                else "Enter the connection port shown on Android's main Wireless debugging screen.",
            )
            .setView(field)
            .setPositiveButton("Connect") { _, _ ->
                val raw = field.text.toString().trim()
                if (pair) {
                    submitPairing(activity, raw, onStatus)
                } else if (raw.matches(Regex("[0-9]{1,5}")) && validPort(raw)) {
                    connect(activity, raw.toInt(), onStatus = onStatus)
                } else {
                    onStatus("Enter a valid port", false)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun startNotificationPairing(
        activity: Activity,
        requestNotifPermission: () -> Unit,
        onStatus: (String, Boolean) -> Unit,
    ) {
        if (Build.VERSION.SDK_INT >= 33 &&
            activity.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestNotifPermission()
            return
        }
        val manager = activity.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Wireless pairing", NotificationManager.IMPORTANCE_HIGH),
        )
        if (!manager.areNotificationsEnabled() || manager.getNotificationChannel(CHANNEL).importance == 0) {
            showManualDialog(activity, pair = true, onStatus = onStatus)
            return
        }
        statusCallback = onStatus
        val action = UUID.randomUUID().toString()
        pendingAction = action
        pendingContext = activity.applicationContext
        val intent = Intent(activity, PairingReply::class.java).setAction(action)
        val result = PendingIntent.getBroadcast(
            activity,
            0,
            intent,
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_ONE_SHOT,
        )
        val remoteInput = RemoteInput.Builder("code").setLabel("Six digits and optional port").build()
        val actionReply = Notification.Action.Builder(null, "Enter code", result).addRemoteInput(remoteInput).build()
        manager.notify(
            NOTIF_ID,
            Notification.Builder(activity, CHANNEL)
                .setSmallIcon(R.drawable.icon)
                .setContentTitle("VYRA · Pair Android apps")
                .setContentText("Keep the pairing dialog open. Reply with the code and optional port.")
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setTimeoutAfter(120_000)
                .addAction(actionReply)
                .build(),
        )
        ui.removeCallbacks(pairTimeout)
        ui.postDelayed(pairTimeout, 120_000)
        Toast.makeText(activity, "Wireless debugging → Pair with code → reply in notification", Toast.LENGTH_LONG).show()
        try {
            activity.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            activity.startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    @JvmStatic
    fun reply(action: String?, value: String) {
        val ctx = pendingContext ?: return
        if (action == null || action != pendingAction) return
        val callback = statusCallback
        submitPairing(ctx, value.trim()) { msg, ok ->
            callback?.invoke(msg, ok) ?: Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
        }
    }

    private fun finishNotification(context: Context?, message: String?) {
        val ctx = context ?: pendingContext
        pendingAction = null
        pendingContext = null
        ui.removeCallbacks(pairTimeout)
        ctx?.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID)
        if (message != null) statusCallback?.invoke(message, false)
        statusCallback = null
    }

    private fun submitPairing(context: Context, value: String, onStatus: (String, Boolean) -> Unit) {
        finishNotification(context, null)
        val parts = value.split(Regex("\\s+"))
        if (!value.matches(Regex("[0-9]{6}( [0-9]{1,5})?")) || (parts.size == 2 && !validPort(parts[1]))) {
            ui.post { onStatus("Use 6 digits and an optional pairing port", false) }
            return
        }
        val appCtx = context.applicationContext
        disconnect()
        val ticket = generation.incrementAndGet()
        worker.execute {
            try {
                PhoneAdb(appCtx).use { adb ->
                    val port = if (parts.size == 2) parts[1].toInt()
                    else PhoneAdb.discover(appCtx, AdbMdns.SERVICE_TYPE_TLS_PAIRING)
                    if (ticket != generation.get()) return@execute
                    check(adb.pair(port, parts[0]))
                    if (ticket != generation.get()) return@execute
                    ui.post {
                        if (ticket != generation.get()) return@post
                        appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_PAIRED, true).apply()
                        onStatus("Paired! Connecting wireless app host…", true)
                        connect(appCtx, onStatus = onStatus)
                    }
                }
            } catch (_: Throwable) {
                if (ticket == generation.get()) {
                    ui.post { onStatus("Pairing failed · try a fresh code with the pairing port", false) }
                }
            }
        }
    }

    fun connect(
        context: Context,
        port: Int = 0,
        shell: ShellClient? = null,
        onStatus: ((String, Boolean) -> Unit)? = null,
    ) {
        val appCtx = context.applicationContext
        if (!isPaired(appCtx)) {
            ui.post { onStatus?.invoke("Pair Wireless debugging first", false) }
            return
        }
        val existing = current
        if (existing != null && (connected() || (existing.service == null && port == 0))) {
            if (shell != null) {
                ui.removeCallbacks(expireIdle)
                existing.client = shell
            }
            val ready = existing.service
            if (ready != null) {
                shell?.attachWireless(ready)
                onStatus?.invoke("Wireless Android app host connected", true)
            } else if (onStatus != null) existing.callbacks.add(onStatus)
            return
        }
        if (existing != null) disconnect()
        val session = Session()
        current = session
        session.client = shell
        if (onStatus != null) session.callbacks.add(onStatus)
        DisplayBridge.expect(session)
        // Reading the ADB shell stream lasts for the entire session. Never queue pairing or
        // a reconnect behind that blocking read.
        Thread({
            try {
                PhoneAdb(appCtx).use { adb ->
                    session.adb = adb
                    if (current === session) adb.launch(appCtx, port, session.id)
                }
                ui.post { session.onDisplayServiceFailed("App host stopped · tap the app to retry") }
            } catch (error: Exception) {
                if (current === session) {
                    Log.w("VYRA", "Wireless host connection failed", error)
                    ui.post { session.onDisplayServiceFailed("Check Wi-Fi or set port in setup") }
                }
            } finally {
                session.adb = null
            }
        }, "VYRA-AppHost").apply { isDaemon = true; start() }
    }

    fun disconnect(client: ShellClient? = null) {
        if (client != null && current?.client !== client) return
        generation.incrementAndGet()
        val session = current ?: return
        current = null
        ui.removeCallbacks(expireIdle)
        DisplayBridge.cancel(session)
        val service = session.service
        val adb = session.adb
        Thread({
            runCatching { service?.destroy() }
            runCatching { adb?.disconnect() }
        }, "VYRA-WirelessDisconnect").apply { isDaemon = true; start() }
    }

    fun forget(context: Context, onDone: (String) -> Unit) {
        disconnect()
        val appCtx = context.applicationContext
        appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_PAIRED).apply()
        worker.execute {
            val ok = runCatching { PhoneAdb.forget(appCtx) }.isSuccess
            ui.post {
                onDone(
                    if (ok) "Forgot wireless pairing · remove VYRA in Developer Options if needed"
                    else "Could not remove wireless key",
                )
            }
        }
    }

    private fun validPort(value: String): Boolean {
        val p = value.toIntOrNull() ?: return false
        return p in 1..65535
    }
}
