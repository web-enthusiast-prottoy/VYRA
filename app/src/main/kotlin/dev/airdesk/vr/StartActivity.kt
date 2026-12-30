package dev.airdesk.vr

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import rikka.shizuku.Shizuku

/** Clean dark iOS-style grouped setup screen for VYRA. */
class StartActivity : ComponentActivity() {
    private lateinit var prefs: Prefs
    private lateinit var list: LinearLayout
    private var savePc: (() -> Unit)? = null
    private var updateStatus: GitHubUpdater.Status = GitHubUpdater.Status.Idle

    private var pendingStereo = true
    private val launchCameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            Toast.makeText(this, "Camera permission denied — hand tracking & passthrough disabled", Toast.LENGTH_SHORT).show()
        }
        launch(pendingStereo)
    }

    private val binderReady = Shizuku.OnBinderReceivedListener { runOnUiThread(::render) }
    private val binderDead = Shizuku.OnBinderDeadListener { runOnUiThread(::render) }
    private val permission = Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread(::render) }
    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        prefs.hands = granted
        if (!granted) Toast.makeText(this, "Hand tracking needs camera permission", Toast.LENGTH_SHORT).show()
        render()
    }
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            WirelessSetup.startNotificationPairing(this, {}, ::onWirelessStatus)
        } else {
            Toast.makeText(this, "Use manual code & port in split-screen", Toast.LENGTH_SHORT).show()
        }
    }

    private fun onWirelessStatus(message: String, ok: Boolean) {
        runOnUiThread {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            render()
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        prefs = Prefs(this)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.BLACK)
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(list, MATCH_PARENT, WRAP_CONTENT)
            setOnApplyWindowInsetsListener { v, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val bars = insets.getInsets(WindowInsets.Type.systemBars())
                    list.setPadding(bars.left + dp(20), bars.top + dp(22), bars.right + dp(20), bars.bottom + dp(24))
                } else {
                    @Suppress("DEPRECATION")
                    list.setPadding(insets.systemWindowInsetLeft + dp(20), insets.systemWindowInsetTop + dp(22), insets.systemWindowInsetRight + dp(20), insets.systemWindowInsetBottom + dp(24))
                }
                insets
            }
        })
        if (ShellClient.supported()) {
            Shizuku.addBinderReceivedListenerSticky(binderReady)
            Shizuku.addBinderDeadListener(binderDead)
            Shizuku.addRequestPermissionResultListener(permission)
            // Warm the paired host while the user chooses phone or headset mode.
            if (WirelessSetup.isPaired(this) && !ShellClient.isReady()) WirelessSetup.connect(this)
        }
        GitHubUpdater.maybeAutoCheck(this, prefs, WirelessSetup.liveService()) { status ->
            runOnUiThread {
                updateStatus = status
                render()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    override fun onPause() {
        super.onPause()
        savePc?.invoke()
    }

    override fun onDestroy() {
        if (ShellClient.supported()) {
            Shizuku.removeBinderReceivedListener(binderReady)
            Shizuku.removeBinderDeadListener(binderDead)
            Shizuku.removeRequestPermissionResultListener(permission)
        }
        super.onDestroy()
    }

    private fun render() {
        list.removeAllViews()
        list.addView(label("VYRA", 34f, 700, TEXT).apply { letterSpacing = -0.01f })
        list.addView(label("Your spatial workspace in any phone headset.", 15f, 400, TEXT_2).apply { setPadding(0, dp(6), 0, dp(22)) })

        val s = updateStatus
        if (s is GitHubUpdater.Status.Downloading || s is GitHubUpdater.Status.Installing || s is GitHubUpdater.Status.ReadyToInstall) {
            card {
                val heading = when (s) {
                    is GitHubUpdater.Status.Downloading -> "Downloading VYRA ${s.tag} · ${s.percent}%"
                    is GitHubUpdater.Status.Installing -> "Installing VYRA ${s.tag}…"
                    is GitHubUpdater.Status.ReadyToInstall -> "VYRA ${s.release.tag} downloaded"
                    else -> ""
                }
                addView(label(heading, 16f, 700, TEXT))
                if (s is GitHubUpdater.Status.ReadyToInstall) {
                    addView(body(s.message))
                    addView(pill("Install update now", Pill.Primary) {
                        GitHubUpdater.launchSystemInstaller(this@StartActivity, s.file)
                    })
                } else {
                    addView(body("Updating automatically in the background…", bottom = 0))
                }
            }
        }

        card {
            addView(label("App windows", 17f, 700, TEXT))
            val state = ShellClient.state(this@StartActivity)
            val wirelessPaired = ShellClient.supported() && WirelessSetup.isPaired(this@StartActivity)
            val (message, shizukuAction) = when {
                !ShellClient.supported() ->
                    "Built-in YouTube & Local Cinema work right away. Other Android apps require Android 11+." to null
                state == ShellClient.State.READY ->
                    "Ready via Shizuku. You can also pair Wireless debugging as a Shizuku-free backup." to null
                wirelessPaired ->
                    "Wireless debugging is paired. VYRA connects automatically over Wi-Fi." to
                        if (state == ShellClient.State.NOT_RUNNING || state == ShellClient.State.NO_PERMISSION) "Open Shizuku" else null
                else -> when (state) {
                    ShellClient.State.NOT_INSTALLED ->
                        "Built-in YouTube & Cinema work right away. To host any phone app in VR, pair Wireless debugging below (no Shizuku needed) or install Shizuku." to "Install Shizuku"
                    ShellClient.State.NOT_RUNNING ->
                        "Built-in YouTube & Cinema work right away. Pair Wireless debugging below or start Shizuku to host phone apps." to "Open Shizuku"
                    ShellClient.State.NO_PERMISSION ->
                        "Shizuku is running — grant VYRA permission, or pair Wireless debugging below." to "Grant permission"
                    else -> "" to null
                }
            }
            addView(body(message, bottom = if (ShellClient.supported() || shizukuAction != null) 14 else 0))
            if (ShellClient.supported()) {
                val wLabel = if (wirelessPaired) "Wireless debugging options (Paired)" else "Pair Wireless debugging (No Shizuku)"
                addView(pill(wLabel, Pill.Tinted) {
                    WirelessSetup.showDialog(
                        this@StartActivity,
                        requestNotifPermission = {
                            if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        },
                        onStatus = ::onWirelessStatus,
                    )
                }, params(bottom = if (shizukuAction != null) 10 else 0))
            }
            if (shizukuAction != null) addView(pill(shizukuAction, Pill.Tinted) { resolve(state) })
        }

        card {
            addView(label("Hand tracking & camera", 17f, 700, TEXT))
            addView(body("Keep the rear camera uncovered. First launch starts an iOS-style hand & pinch calibration setup."))
            addView(divider())
            addView(toggleRow("Hand tracking (pinch)", prefs.hands) { checked ->
                if (checked && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
                    cameraPermission.launch(Manifest.permission.CAMERA)
                else prefs.hands = checked
            })
            addView(divider())
            addView(toggleRow("Gaze to select", prefs.dwell) { prefs.dwell = it })
            addView(divider())
            addView(toggleRow("Flip camera 180°", prefs.cameraFlip180) { prefs.cameraFlip180 = it })
            addView(divider())
            addView(toggleRow("Mirror camera left/right", prefs.cameraMirror) { prefs.cameraMirror = it })
            addView(divider())
            addView(toggleRow("Wide camera (CameraX)", prefs.wideCamera) { prefs.wideCamera = it })
            addView(divider())
            addView(toggleRow("Sticky world stabilization", prefs.stickyWorld) { prefs.stickyWorld = it })
            addView(divider().apply { (layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(12) })
            addView(pill(if (prefs.tutorialDone) "Recalibrate hand & pinch" else "Start hand calibration setup", Pill.Tinted) {
                prefs.tutorialDone = false
                enter(false)
            })
        }

        card {
            addView(label("Room tracking", 17f, 700, TEXT))
            addView(body("Place windows in your room with ARCore. On other phones, the camera uses visible details to estimate motion. A well-lit room works best."))
            addView(divider())
            addView(toggleRow("Use ARCore when available", prefs.room) { prefs.room = it })
            addView(divider())
            addView(toggleRow("Aim with hand in headset", prefs.handPointer) { prefs.handPointer = it })
            addView(divider())
            addView(toggleRow("Tracking diagnostics", prefs.diagnostics) { prefs.diagnostics = it })
        }

        card {
            addView(label("Mac / PC screen", 17f, 700, TEXT))
            addView(body(
                "Enter your 8-digit code from VYRA on Mac (interactive control), or type usb / PC IP (e.g. 192.168.1.20) for Loomis H.264 stream. Leave empty to turn off.",
            ))
            val input = EditText(this@StartActivity).apply {
                hint = "8-digit Mac code, usb, or 192.168.1.20"
                setHintTextColor(TEXT_3)
                setTextColor(TEXT)
                textSize = 16f
                typeface = resources.getFont(R.font.inter)
                isSingleLine = true
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                imeOptions = EditorInfo.IME_ACTION_DONE
                setText(prefs.pcAddress)
                background = GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(FIELD)
                }
                setPadding(dp(16), dp(13), dp(16), dp(13))
            }
            addView(input, MATCH_PARENT, WRAP_CONTENT)
            val status = label("", 13f, 500, TEXT_2).apply {
                setPadding(dp(2), dp(8), 0, 0)
                visibility = View.GONE
            }
            fun showStatus(text: String) {
                status.text = text
                status.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
            }
            fun save() {
                val raw = input.text.toString().trim()
                val mac = PcStreamProtocol.isMacCode(raw)
                val usb = raw.equals(PcStreamProtocol.USB_ALIAS, ignoreCase = true)
                val parsed = PcStreamProtocol.parseAddress(raw)
                when {
                    raw.isEmpty() -> { prefs.pcAddress = ""; showStatus("Off: no remote screen") }
                    mac -> { prefs.pcAddress = raw; showStatus("Saved: Mac companion (code paired)") }
                    usb -> {
                        prefs.pcAddress = PcStreamProtocol.USB_ALIAS
                        if (input.text.toString() != PcStreamProtocol.USB_ALIAS) {
                            input.setText(PcStreamProtocol.USB_ALIAS)
                            input.setSelection(PcStreamProtocol.USB_ALIAS.length)
                        }
                        showStatus("Saved: Windows PC over USB (port 47777)")
                    }
                    parsed != null -> {
                        val value = "${parsed.first}:${parsed.second}"
                        prefs.pcAddress = value
                        if (input.text.toString() != value) { input.setText(value); input.setSelection(value.length) }
                        showStatus("Saved: PC stream at $value")
                    }
                    else -> showStatus("Enter an 8-digit Mac code, usb, or an IP like 192.168.1.20")
                }
            }
            savePc = { save() }
            input.setOnFocusChangeListener { _, hasFocus -> if (!hasFocus) save() }
            input.setOnEditorActionListener { _, _, _ -> save(); input.clearFocus(); true }
            if (prefs.pcAddress.isNotEmpty()) save()
            addView(status)
            addView(divider().apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(12) })
            addView(toggleRow("Open screen when VR starts", prefs.pcAuto) { prefs.pcAuto = it })
        }

        if (Build.VERSION.SDK_INT >= 29) {
            card {
                addView(label("Demo video", 17f, 700, TEXT))
                addView(body("Records a flat 1080p video of the session to Movies/VYRA when you leave VR."))
                addView(divider())
                addView(toggleRow("Record demo video", prefs.demo) { prefs.demo = it })
            }
        }

        card {
            addView(label("App updates", 17f, 700, TEXT))
            val statusMsg = when (val u = updateStatus) {
                is GitHubUpdater.Status.Checking -> "Checking GitHub releases…"
                is GitHubUpdater.Status.UpToDate -> "Up to date (v${u.version})"
                is GitHubUpdater.Status.Downloading -> "Downloading ${u.tag} (${u.percent}%)"
                is GitHubUpdater.Status.Installing -> "Installing ${u.tag} automatically…"
                is GitHubUpdater.Status.ReadyToInstall -> u.message
                is GitHubUpdater.Status.Failed -> u.message
                GitHubUpdater.Status.Idle -> "Installed: v${BuildConfig.VERSION_NAME} · checks GitHub releases automatically."
            }
            addView(body(statusMsg))
            addView(divider())
            addView(toggleRow("Auto-check & update from GitHub", prefs.autoUpdate) { prefs.autoUpdate = it })
            addView(divider().apply { (layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(12) })
            val btnTitle = if (updateStatus is GitHubUpdater.Status.ReadyToInstall) "Install update now" else "Check for updates"
            addView(pill(btnTitle, Pill.Tinted) {
                val cur = updateStatus
                if (cur is GitHubUpdater.Status.ReadyToInstall) {
                    GitHubUpdater.launchSystemInstaller(this@StartActivity, cur.file)
                } else {
                    GitHubUpdater.checkAndUpdate(this@StartActivity, prefs, WirelessSetup.liveService(), manual = true) { next ->
                        runOnUiThread {
                            updateStatus = next
                            render()
                        }
                    }
                }
            })
        }

        list.addView(pill("Start VR", Pill.Primary) { enter(true) }, params(top = 8))
        list.addView(pill("Try without a headset", Pill.Secondary) { enter(false) }, params(top = 12))
        list.addView(label("VYRA v${BuildConfig.VERSION_NAME} · Select Exit on the bottom toolbar or use Back.", 13f, 400, TEXT_3).apply {
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.15f)
            setPadding(dp(8), dp(16), dp(8), 0)
        })
    }

    private fun enter(stereo: Boolean) {
        savePc?.invoke()
        val needCamera = (prefs.hands || prefs.environment == Environment.CAMERA || !prefs.tutorialDone) &&
            checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
        if (needCamera) {
            pendingStereo = stereo
            launchCameraPermission.launch(Manifest.permission.CAMERA)
        } else launch(stereo)
    }

    private fun launch(stereo: Boolean) {
        prefs.stereo = stereo
        startActivity(Intent(this, VrActivity::class.java))
    }

    private fun resolve(state: ShellClient.State) {
        val opened = runCatching {
            when (state) {
                ShellClient.State.NOT_INSTALLED ->
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=${ShellClient.SHIZUKU}")))
                ShellClient.State.NOT_RUNNING ->
                    startActivity(packageManager.getLaunchIntentForPackage(ShellClient.SHIZUKU)!!)
                ShellClient.State.NO_PERMISSION ->
                    if (Shizuku.shouldShowRequestPermissionRationale()) startActivity(packageManager.getLaunchIntentForPackage(ShellClient.SHIZUKU)!!)
                    else Shizuku.requestPermission(1)
                else -> Unit
            }
        }
        if (opened.isFailure) Toast.makeText(this, "Couldn't open Shizuku", Toast.LENGTH_SHORT).show()
    }

    private enum class Pill { Primary, Secondary, Tinted }

    private fun card(build: LinearLayout.() -> Unit) {
        val view = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = GradientDrawable().apply { cornerRadius = dp(22).toFloat(); setColor(CARD) }
            build()
        }
        list.addView(view, params(bottom = 14))
    }

    private fun body(value: String, bottom: Int = 12) = label(value, 15f, 400, TEXT_2).apply {
        setPadding(0, dp(4), 0, dp(bottom)); setLineSpacing(0f, 1.14f)
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(SEPARATOR)
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, maxOf(1, (resources.displayMetrics.density * 0.6f).toInt()))
    }

    private fun toggleRow(title: String, value: Boolean, change: (Boolean) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(11), 0, dp(11))
        }
        row.addView(
            label(title, 16f, 400, TEXT).apply { setLineSpacing(0f, 1.12f) },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(8) },
        )
        row.addView(
            IosSwitch(this).apply { contentDescription = title; setChecked(value); onCheckedChange = change },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
        )
        return row
    }

    private fun pill(value: String, style: Pill, action: () -> Unit): View {
        val height = if (style == Pill.Tinted) 44 else 52
        return label(value, if (style == Pill.Tinted) 15f else 17f, 600, if (style == Pill.Primary) Color.BLACK else TEXT).apply {
            gravity = Gravity.CENTER
            minHeight = dp(height)
            val shape = GradientDrawable().apply {
                cornerRadius = dp(height / 2).toFloat()
                setColor(when (style) { Pill.Primary -> Color.WHITE; Pill.Secondary -> CARD; Pill.Tinted -> FIELD })
            }
            val ripple = if (style == Pill.Primary) 0x29000000 else 0x24FFFFFF
            background = RippleDrawable(ColorStateList.valueOf(ripple), shape, null)
            isClickable = true; isFocusable = true
            setOnClickListener { action() }
        }
    }

    private fun label(value: String, size: Float, weight: Int, color: Int) = TextView(this).apply {
        text = value; textSize = size
        typeface = resources.getFont(R.font.inter)
        fontVariationSettings = "'wght' $weight"
        setTextColor(color); setLineSpacing(0f, 1.12f)
    }

    private fun params(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(0, dp(top), 0, dp(bottom)) }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private companion object {
        val TEXT = 0xFFFFFFFF.toInt()
        val TEXT_2 = 0xFF98989F.toInt()
        val TEXT_3 = 0xFF8E8E93.toInt()
        val CARD = 0xFF1C1C1E.toInt()
        val FIELD = 0xFF2C2C2E.toInt()
        val SEPARATOR = 0xFF38383A.toInt()
    }
}
