package dev.airdesk.vr

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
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
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import rikka.shizuku.Shizuku

/** visionOS Liquid Glass startup screen for VYRA with categorized settings and 3D launch splash. */
class StartActivity : ComponentActivity() {
    private lateinit var prefs: Prefs
    private lateinit var rootFrame: FrameLayout
    private lateinit var list: LinearLayout
    private var savePc: (() -> Unit)? = null
    private var updateStatus: GitHubUpdater.Status = GitHubUpdater.Status.Idle
    private val expanded = mutableSetOf<String>()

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
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(list, MATCH_PARENT, WRAP_CONTENT)
            setOnApplyWindowInsetsListener { _, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                    list.setPadding(bars.left + dp(20), bars.top + dp(18), bars.right + dp(20), bars.bottom + dp(28))
                } else {
                    @Suppress("DEPRECATION")
                    list.setPadding(
                        insets.systemWindowInsetLeft + dp(20),
                        insets.systemWindowInsetTop + dp(18),
                        insets.systemWindowInsetRight + dp(20),
                        insets.systemWindowInsetBottom + dp(28),
                    )
                }
                insets
            }
        }

        rootFrame = FrameLayout(this).apply {
            background = GlassUi.backdropDrawable()
            addView(scroll, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        setContentView(rootFrame)

        if (state == null) {
            lateinit var splash: LaunchSplashView
            splash = LaunchSplashView(this) {
                rootFrame.removeView(splash)
            }
            rootFrame.addView(splash, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            splash.start()
        }

        if (ShellClient.supported()) {
            Shizuku.addBinderReceivedListenerSticky(binderReady)
            Shizuku.addBinderDeadListener(binderDead)
            Shizuku.addRequestPermissionResultListener(permission)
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
        savePc?.invoke()
        savePc = null
        list.removeAllViews()

        // Centered max-width container so landscape & tablets remain clean and balanced
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val maxColW = minOf(resources.displayMetrics.widthPixels - dp(40), dp(460))
        list.addView(
            column,
            LinearLayout.LayoutParams(maxColW.coerceAtLeast(dp(280)), WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            },
        )

        addTopBar(column)
        addHeroPod(column)
        addActiveUpdateBanner(column)
        addCategorizedSettings(column)

        column.addView(
            label("VYRA v${BuildConfig.VERSION_NAME} · Select Exit or Back in VR to return", 12f, 400, TEXT_MUTED).apply {
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(10), dp(8), dp(4))
            },
        )
    }

    private fun addTopBar(parent: LinearLayout) {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(14))
        }

        // Larger bare borderless app icon + wordmark
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.icon_vr)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "VYRA"
        }
        bar.addView(logo, LinearLayout.LayoutParams(dp(44), dp(44)).apply { rightMargin = dp(10) })
        bar.addView(
            label("VYRA", 21f, 700, TEXT).apply { letterSpacing = -0.02f },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )

        // Status capsule on top-right
        val dotColor = when (updateStatus) {
            is GitHubUpdater.Status.Downloading, is GitHubUpdater.Status.Installing -> 0xFF38BDF8.toInt()
            is GitHubUpdater.Status.ReadyToInstall -> 0xFFFBBF24.toInt()
            else -> GREEN
        }
        val statusText = when (val u = updateStatus) {
            is GitHubUpdater.Status.Downloading -> "${u.percent}%"
            is GitHubUpdater.Status.Installing -> "Updating"
            is GitHubUpdater.Status.ReadyToInstall -> "Update Ready"
            else -> "v${BuildConfig.VERSION_NAME}"
        }
        val badge = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GlassUi.glassPillDrawable(this@StartActivity, radiusDp = 16f)
            setPadding(dp(11), dp(6), dp(12), dp(6))
            isClickable = true
            setOnClickListener {
                val cur = updateStatus
                if (cur is GitHubUpdater.Status.ReadyToInstall) {
                    GitHubUpdater.launchSystemInstaller(this@StartActivity, cur.file)
                } else {
                    toggleCategory("updates")
                }
            }
        }
        val dot = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(dotColor)
            }
        }
        badge.addView(dot, LinearLayout.LayoutParams(dp(7), dp(7)).apply { rightMargin = dp(7) })
        badge.addView(label(statusText, 12.5f, 600, 0xE6FFFFFF.toInt()))
        bar.addView(badge, WRAP_CONTENT, WRAP_CONTENT)

        parent.addView(bar, params(bottom = 2))
    }

    private fun addHeroPod(parent: LinearLayout) {
        val pod = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GlassUi.glassCardDrawable(this@StartActivity, radiusDp = 28f, topAlpha = 0x2B, bottomAlpha = 0x10)
            setPadding(dp(18), dp(14), dp(18), dp(16))
        }

        // Large bare borderless original VYRA logo tightened over launch pills
        val heroLogo = ImageView(this).apply {
            setImageResource(R.drawable.icon_vr)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "VYRA headset"
        }
        pod.addView(
            heroLogo,
            LinearLayout.LayoutParams(dp(112), dp(112)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(10)
            },
        )

        pod.addView(
            iconPill("Enter VR Headset", GlassUi.Icon.VR, primary = true) { enter(true) },
            params(bottom = 10),
        )
        pod.addView(
            iconPill("Use Without Headset", GlassUi.Icon.PHONE, primary = false) { enter(false) },
            params(),
        )

        parent.addView(pod, params(bottom = 14))
    }

    private fun addActiveUpdateBanner(parent: LinearLayout) {
        val s = updateStatus
        if (s !is GitHubUpdater.Status.Downloading &&
            s !is GitHubUpdater.Status.Installing &&
            s !is GitHubUpdater.Status.ReadyToInstall
        ) return

        glassCard(parent) {
            val heading = when (s) {
                is GitHubUpdater.Status.Downloading -> "Downloading VYRA ${s.tag} · ${s.percent}%"
                is GitHubUpdater.Status.Installing -> "Installing VYRA ${s.tag}…"
                is GitHubUpdater.Status.ReadyToInstall -> "VYRA ${s.release.tag} downloaded"
                else -> ""
            }
            addView(label(heading, 15f, 700, TEXT))
            if (s is GitHubUpdater.Status.ReadyToInstall) {
                addView(body(s.message, bottom = 10))
                addView(actionPill("Install update now", primary = true) {
                    GitHubUpdater.launchSystemInstaller(this@StartActivity, s.file)
                })
            } else {
                addView(body("Updating automatically in the background…", bottom = 0))
            }
        }
    }

    private fun addCategorizedSettings(parent: LinearLayout) {
        // 1. App Windows
        val shellState = ShellClient.state(this)
        val wirelessPaired = ShellClient.supported() && WirelessSetup.isPaired(this)
        val appsSummary = when {
            !ShellClient.supported() -> "YouTube & Cinema ready"
            shellState == ShellClient.State.READY -> "Shizuku ready"
            wirelessPaired -> "Wireless debugging paired"
            else -> "Pair wireless or Shizuku"
        }
        val (appsNote, shizukuAction) = when {
            !ShellClient.supported() -> "Built-in YouTube & Cinema work right away. Phone apps need Android 11+." to null
            shellState == ShellClient.State.READY -> "Shizuku active. Pair Wireless debugging anytime as backup." to null
            wirelessPaired -> "Connected over Wi-Fi." to
                if (shellState == ShellClient.State.NOT_RUNNING || shellState == ShellClient.State.NO_PERMISSION) "Open Shizuku" else null
            else -> when (shellState) {
                ShellClient.State.NOT_INSTALLED -> "Pair Wireless debugging (no Shizuku needed) or install Shizuku." to "Install Shizuku"
                ShellClient.State.NOT_RUNNING -> "Pair Wireless debugging or start Shizuku." to "Open Shizuku"
                ShellClient.State.NO_PERMISSION -> "Grant VYRA permission in Shizuku or pair Wireless." to "Grant permission"
                else -> "" to null
            }
        }
        categoryCard(parent, "apps", GlassUi.Icon.APPS, TINT_BLUE, "App Windows", appsSummary) {
            if (appsNote.isNotEmpty()) addView(body(appsNote, bottom = 10))
            if (ShellClient.supported()) {
                val wLabel = if (wirelessPaired) "Wireless debugging options" else "Pair Wireless debugging"
                addView(actionPill(wLabel) {
                    WirelessSetup.showDialog(
                        this@StartActivity,
                        requestNotifPermission = {
                            if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        },
                        onStatus = ::onWirelessStatus,
                    )
                }, params(bottom = if (shizukuAction != null) 8 else 0))
            }
            if (shizukuAction != null) addView(actionPill(shizukuAction) { resolve(shellState) })
        }

        // 2. Hand Tracking & Camera
        val handsSummary = if (prefs.hands) "On · Pinch & stabilization" else "Off · Tap to enable"
        categoryCard(parent, "hands", GlassUi.Icon.HAND, TINT_GREEN, "Hand Tracking & Camera", handsSummary) {
            addView(toggleRow("Hand tracking (pinch)", prefs.hands) { checked ->
                if (checked && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    cameraPermission.launch(Manifest.permission.CAMERA)
                } else {
                    prefs.hands = checked
                }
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
            addView(divider().apply { (layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(10) })
            addView(actionPill(if (prefs.tutorialDone) "Recalibrate hand & pinch" else "Start hand calibration setup") {
                prefs.tutorialDone = false
                enter(false)
            })
        }

        // 3. Room Tracking
        val roomSummary = if (prefs.room) "ARCore active" else "Visual motion tracking"
        categoryCard(parent, "room", GlassUi.Icon.LAYERS, TINT_CYAN, "Room Tracking", roomSummary) {
            addView(toggleRow("Use ARCore when available", prefs.room) { prefs.room = it })
            addView(divider())
            addView(toggleRow("Aim with hand in headset", prefs.handPointer) { prefs.handPointer = it })
            addView(divider())
            addView(toggleRow("Tracking diagnostics", prefs.diagnostics) { prefs.diagnostics = it })
        }

        // 4. Mac / PC Screen
        val pcRaw = prefs.pcAddress.trim()
        val pcSummary = when {
            pcRaw.isEmpty() -> "Tap to pair Mac code or PC"
            PcStreamProtocol.isMacCode(pcRaw) -> "Mac paired ($pcRaw)"
            pcRaw.equals(PcStreamProtocol.USB_ALIAS, ignoreCase = true) -> "Windows PC · USB"
            else -> "PC stream · $pcRaw"
        }
        categoryCard(parent, "pc", GlassUi.Icon.MONITOR, TINT_VIOLET, "Mac / PC Screen", pcSummary) {
            val input = EditText(this@StartActivity).apply {
                hint = "8-digit Mac code, usb, or 192.168.1.20"
                setHintTextColor(TEXT_MUTED)
                setTextColor(TEXT)
                textSize = 15f
                typeface = resources.getFont(R.font.inter)
                isSingleLine = true
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                imeOptions = EditorInfo.IME_ACTION_DONE
                setText(prefs.pcAddress)
                background = GlassUi.inputFieldDrawable(this@StartActivity)
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            addView(input, MATCH_PARENT, WRAP_CONTENT)
            val status = label("", 12.5f, 500, TEXT_SUB).apply {
                setPadding(dp(2), dp(6), 0, 0)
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
                    raw.isEmpty() -> { prefs.pcAddress = ""; showStatus("Off") }
                    mac -> { prefs.pcAddress = raw; showStatus("Mac companion paired") }
                    usb -> {
                        prefs.pcAddress = PcStreamProtocol.USB_ALIAS
                        if (input.text.toString() != PcStreamProtocol.USB_ALIAS) {
                            input.setText(PcStreamProtocol.USB_ALIAS)
                            input.setSelection(PcStreamProtocol.USB_ALIAS.length)
                        }
                        showStatus("Windows PC over USB (port 47777)")
                    }
                    parsed != null -> {
                        val value = "${parsed.first}:${parsed.second}"
                        prefs.pcAddress = value
                        if (input.text.toString() != value) { input.setText(value); input.setSelection(value.length) }
                        showStatus("PC stream at $value")
                    }
                    else -> showStatus("Enter 8-digit Mac code, usb, or IP")
                }
            }
            savePc = { save() }
            input.setOnFocusChangeListener { _, hasFocus -> if (!hasFocus) save() }
            input.setOnEditorActionListener { _, _, _ -> save(); input.clearFocus(); true }
            if (prefs.pcAddress.isNotEmpty()) save()
            addView(status)
            addView(divider().apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(10) })
            addView(toggleRow("Open screen when VR starts", prefs.pcAuto) { prefs.pcAuto = it })
        }

        // 5. Video & Updates
        val updateSummary = when (val u = updateStatus) {
            is GitHubUpdater.Status.Checking -> "Checking GitHub…"
            is GitHubUpdater.Status.UpToDate -> "Up to date (v${u.version})"
            is GitHubUpdater.Status.Downloading -> "Downloading ${u.tag} (${u.percent}%)"
            is GitHubUpdater.Status.Installing -> "Installing ${u.tag}…"
            is GitHubUpdater.Status.ReadyToInstall -> "Ready to install ${u.release.tag}"
            is GitHubUpdater.Status.Failed -> u.message
            GitHubUpdater.Status.Idle -> "v${BuildConfig.VERSION_NAME} · Auto-update on"
        }
        categoryCard(parent, "updates", GlassUi.Icon.UPDATE, TEXT, "Video & Updates", updateSummary) {
            if (Build.VERSION.SDK_INT >= 29) {
                addView(toggleRow("Record 1080p demo video", prefs.demo) { prefs.demo = it })
                addView(divider())
            }
            addView(toggleRow("Auto-update from GitHub", prefs.autoUpdate) { prefs.autoUpdate = it })
            addView(divider().apply { (layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(10) })
            val btnTitle = if (updateStatus is GitHubUpdater.Status.ReadyToInstall) "Install update now" else "Check for updates"
            addView(actionPill(btnTitle) {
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
    }

    private fun toggleCategory(key: String) {
        if (!expanded.add(key)) expanded.remove(key)
        render()
    }

    private fun categoryCard(
        parent: LinearLayout,
        key: String,
        icon: GlassUi.Icon,
        tint: Int,
        title: String,
        subtitle: String,
        buildBody: LinearLayout.() -> Unit,
    ) {
        val isOpen = key in expanded
        glassCard(parent, radiusDp = 22f, padV = 12, bottom = 10) {
            val header = LinearLayout(this@StartActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                setOnClickListener { toggleCategory(key) }
            }
            // Bare category icon — zero border, zero box background
            val iconView = ImageView(this@StartActivity).apply {
                setImageDrawable(GlassUi.vectorIcon(this@StartActivity, icon, 20f, tint))
            }
            header.addView(iconView, LinearLayout.LayoutParams(dp(22), dp(22)).apply { rightMargin = dp(12) })

            val textCol = LinearLayout(this@StartActivity).apply { orientation = LinearLayout.VERTICAL }
            textCol.addView(label(title, 15f, 600, TEXT))
            textCol.addView(label(subtitle, 12.5f, 400, TEXT_SUB).apply { setPadding(0, dp(2), 0, 0) })
            header.addView(textCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })

            val chevron = ImageView(this@StartActivity).apply {
                setImageDrawable(
                    GlassUi.vectorIcon(
                        this@StartActivity,
                        GlassUi.Icon.CHEVRON,
                        16f,
                        TEXT_MUTED,
                        rotationDeg = if (isOpen) 90f else 0f,
                    ),
                )
            }
            header.addView(chevron, LinearLayout.LayoutParams(dp(18), dp(18)))
            addView(header, params())

            if (isOpen) {
                addView(
                    divider().apply {
                        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, maxOf(1, (resources.displayMetrics.density * 0.6f).toInt()))
                            .apply { setMargins(0, dp(10), 0, dp(10)) }
                    },
                )
                val bodyCol = LinearLayout(this@StartActivity).apply { orientation = LinearLayout.VERTICAL }
                bodyCol.buildBody()
                addView(bodyCol, params())
            }
        }
    }

    private fun glassCard(
        parent: LinearLayout,
        radiusDp: Float = 24f,
        padV: Int = 14,
        bottom: Int = 12,
        build: LinearLayout.() -> Unit,
    ) {
        val view = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(padV), dp(16), dp(padV))
            background = GlassUi.glassCardDrawable(this@StartActivity, radiusDp = radiusDp, topAlpha = 0x20, bottomAlpha = 0x0B)
            build()
        }
        parent.addView(view, params(bottom = bottom))
    }

    private fun iconPill(
        title: String,
        icon: GlassUi.Icon,
        primary: Boolean,
        action: () -> Unit,
    ): View {
        val height = if (primary) 50 else 44
        val fg = if (primary) 0xFF0A0B0F.toInt() else TEXT
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(height)
            background = if (primary) GlassUi.primaryPillDrawable(this@StartActivity)
            else GlassUi.glassPillDrawable(this@StartActivity, radiusDp = 22f)
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }

            val iv = ImageView(this@StartActivity).apply {
                setImageDrawable(GlassUi.vectorIcon(this@StartActivity, icon, if (primary) 19f else 17f, fg))
            }
            addView(iv, LinearLayout.LayoutParams(dp(20), dp(20)).apply { rightMargin = dp(8) })
            addView(label(title, if (primary) 15.5f else 14f, if (primary) 700 else 600, fg))
        }
    }

    private fun actionPill(title: String, primary: Boolean = false, action: () -> Unit): View =
        label(title, 14f, 600, if (primary) 0xFF0A0B0F.toInt() else TEXT).apply {
            gravity = Gravity.CENTER
            minHeight = dp(42)
            background = if (primary) GlassUi.primaryPillDrawable(this@StartActivity)
            else GlassUi.glassPillDrawable(this@StartActivity, radiusDp = 21f)
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }

    private fun enter(stereo: Boolean) {
        savePc?.invoke()
        val needCamera = (prefs.hands || prefs.environment == Environment.CAMERA || !prefs.tutorialDone) &&
            checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
        if (needCamera) {
            pendingStereo = stereo
            launchCameraPermission.launch(Manifest.permission.CAMERA)
        } else {
            launch(stereo)
        }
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

    private fun body(value: String, bottom: Int = 10) = label(value, 13.5f, 400, TEXT_SUB).apply {
        setPadding(0, dp(2), 0, dp(bottom))
        setLineSpacing(0f, 1.15f)
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(SEPARATOR)
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, maxOf(1, (resources.displayMetrics.density * 0.6f).toInt()))
    }

    private fun toggleRow(title: String, value: Boolean, change: (Boolean) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(9), 0, dp(9))
        }
        row.addView(
            label(title, 14.5f, 400, TEXT).apply { setLineSpacing(0f, 1.12f) },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(8) },
        )
        row.addView(
            IosSwitch(this).apply { contentDescription = title; setChecked(value); onCheckedChange = change },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
        )
        return row
    }

    private fun label(value: String, size: Float, weight: Int, color: Int) = TextView(this).apply {
        text = value
        textSize = size
        typeface = resources.getFont(R.font.inter)
        fontVariationSettings = "'wght' $weight"
        setTextColor(color)
        setLineSpacing(0f, 1.12f)
    }

    private fun params(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(0, dp(top), 0, dp(bottom)) }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private companion object {
        val TEXT = 0xFFFFFFFF.toInt()
        val TEXT_SUB = 0xB8FFFFFF.toInt()
        val TEXT_MUTED = 0x80FFFFFF.toInt()
        val SEPARATOR = 0x24FFFFFF.toInt()
        val GREEN = 0xFF30D158.toInt()
        val TINT_BLUE = 0xFF7DD3FC.toInt()
        val TINT_GREEN = 0xFF6EE7B7.toInt()
        val TINT_CYAN = 0xFF67E8F9.toInt()
        val TINT_VIOLET = 0xFFC4B5FD.toInt()
    }
}
