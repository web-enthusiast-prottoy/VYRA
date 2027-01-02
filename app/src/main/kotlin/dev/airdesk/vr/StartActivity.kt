package dev.airdesk.vr

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
    private lateinit var voice: VoiceSettings
    private val voiceHandler = Handler(Looper.getMainLooper())
    private var testEngine: VoiceEngine? = null
    private var previewReplies: VoiceReplies? = null
    private var replyStatus: TextView? = null
    private var testSession = 0
    private var testMessage = ""
    private var voiceStatus: TextView? = null
    private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        voice.enabled = granted && voice.ready
        if (!granted) {
            Toast.makeText(this, "Allow microphone access in Android settings to use voice", Toast.LENGTH_LONG).show()
        }
        render()
    }
    private lateinit var rootFrame: FrameLayout
    private lateinit var list: LinearLayout
    private var savePc: (() -> Unit)? = null
    private var updateStatus: GitHubUpdater.Status = GitHubUpdater.Status.Idle
    private val art = SettingsArt()
    private var intro: LaunchIntro? = null
    private lateinit var scroll: ScrollView
    private var tab = 1
    private var stereo = true
    private val tabs = listOf("Hands" to "hand", "Headset" to "head", "Workspace" to "desk",
        "Tracking" to "focus", "Updates" to "stats")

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
        voice = VoiceSettings(this)
        tab = state?.getInt("tab", 1) ?: 1
        stereo = state?.getBoolean("stereo", prefs.stereo) ?: prefs.stereo

        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(list, MATCH_PARENT, WRAP_CONTENT)
            setOnApplyWindowInsetsListener { _, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                    list.setPadding(bars.left + dp(20), bars.top + dp(8), bars.right + dp(20), bars.bottom + dp(8))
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
            background = StartupBackdrop(context)
            addView(scroll, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        setContentView(rootFrame)

        if (state == null && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            intro = LaunchIntro(rootFrame) { intro = null }.also { it.show() }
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
        if (!voice.ready || !voice.microphoneGranted) voice.enabled = false
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("tab", tab)
        outState.putBoolean("stereo", stereo)
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        stopVoiceTest()
        voiceHandler.removeCallbacksAndMessages(null)
        intro?.dismiss()
        super.onPause()
        savePc?.invoke()
    }

    override fun onDestroy() {
        intro?.dismiss()
        if (ShellClient.supported()) {
            Shizuku.removeBinderReceivedListener(binderReady)
            Shizuku.removeBinderDeadListener(binderDead)
            Shizuku.removeRequestPermissionResultListener(permission)
        }
        super.onDestroy()
    }

    private fun render() {
        voiceStatus = null
        replyStatus = null
        voiceHandler.removeCallbacks(refreshReply)
        voiceHandler.removeCallbacks(refreshDownload)
        savePc?.invoke()
        savePc = null
        list.removeAllViews()
        val wide = resources.configuration.screenWidthDp >= 570 &&
            resources.configuration.screenWidthDp > resources.configuration.screenHeightDp
        list.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        list.gravity = Gravity.CENTER
        val clock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(8), dp(6), dp(8))
        }
        val brand = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            addView(ImageView(context).apply { setImageResource(R.drawable.prism) }, dp(32), dp(32))
            addView(label("VYRA", 16f, 650, TEXT).apply {
                letterSpacing = .17f
                setPadding(dp(8), 0, 0, 0)
            })
        }
        clock.addView(brand)
        clock.addView(android.widget.TextClock(this).apply {
            textSize = if (wide) 72f else 48f
            setTextColor(TEXT)
            letterSpacing = -.055f
            gravity = Gravity.CENTER
            typeface = android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL)
            includeFontPadding = false
            setShadowLayer(12f, 0f, 2f, 0x99081026.toInt())
        })
        clock.addView(android.widget.TextClock(this).apply {
            format12Hour = "EEEE, MMMM d"
            format24Hour = format12Hour
            gravity = Gravity.CENTER
            setTextColor(TEXT)
            textSize = 16f
            setShadowLayer(8f, 0f, 2f, 0x99081026.toInt())
        })
        clock.addView(actionPill("Open workspace  →") { enter(stereo) }.apply {
            setPadding(dp(18), 0, dp(18), 0)
            minimumHeight = dp(48)
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(16) })
        list.addView(clock, LinearLayout.LayoutParams(if (wide) 0 else MATCH_PARENT, WRAP_CONTENT,
            if (wide) .36f else 0f))

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        list.addView(column, LinearLayout.LayoutParams(if (wide) 0 else MATCH_PARENT, WRAP_CONTENT,
            if (wide) .64f else 0f).apply { if (wide) leftMargin = dp(12) else topMargin = dp(14) })
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GlassUi.glassCardDrawable(context, 29f, 0x37, 0x12)
            setPadding(dp(17), dp(12), dp(17), dp(16))
        }
        column.addView(panel, params())
        val title = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        title.addView(label(tabs[tab].first, 22f, 620, TEXT), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        title.addView(label("×", 24f, 400, TEXT).apply {
            gravity = Gravity.CENTER
            background = GlassUi.glassPillDrawable(context)
            contentDescription = if (tab == 1) "Close VYRA" else "Back to headset"
            setOnClickListener { if (tab == 1) finish() else selectTab(1) }
        }, dp(42), dp(42))
        panel.addView(title, params(bottom = 10))
        addActiveUpdateBanner(panel)
        if (tab == 1) addHeadset(panel, wide)
        else addCategorizedSettings(panel)
        val dock = LinearLayout(this).apply {
            background = GlassUi.glassPillDrawable(context, radiusDp = 36f)
            setPadding(dp(5), dp(5), dp(5), dp(5))
        }
        tabs.forEachIndexed { index, (name, icon) ->
            val active = index == tab
            val ink = if (active) 0xff171b2e.toInt() else TEXT
            val button = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isSelected = active
                isFocusable = true
                contentDescription = name
                if (active) background = GlassUi.primaryPillDrawable(context)
                setOnClickListener { selectTab(index) }
                addView(artView(icon, ink), dp(22), dp(22))
                addView(label(name, 11.5f, 550, ink).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                    setAutoSizeTextTypeUniformWithConfiguration(8, 12, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                })
            }
            dock.addView(button, LinearLayout.LayoutParams(0, dp(56), 1f))
        }
        column.addView(dock, params(top = 12))
    }

    private fun selectTab(index: Int) {
        stopVoiceTest()
        tab = index
        render()
        scroll.scrollTo(0, 0)
    }

    private fun artView(key: String, ink: Int = TEXT) = object : View(this) {
        override fun onDraw(canvas: android.graphics.Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            when (key) {
                "visor" -> art.visor(canvas, cx, cy, minOf(width.toFloat(), height * 300f / 165f))
                else -> art.icon(canvas, key, cx, cy, minOf(width, height).toFloat(), ink)
            }
        }
    }

    private fun addHeadset(panel: LinearLayout, wide: Boolean) {
        val layout = LinearLayout(this).apply {
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val visor = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(artView("visor"), MATCH_PARENT, dp(if (wide) 110 else 100))
            addView(label(if (stereo) "Headset mode" else "Single view", 16f, 600, TEXT))
            addView(label(if (stereo) "Two views, one workspace" else "One full-screen workspace", 12f, 400, TEXT_SUB).apply {
                gravity = Gravity.CENTER
            })
        }
        layout.addView(visor, LinearLayout.LayoutParams(if (wide) 0 else MATCH_PARENT, WRAP_CONTENT,
            if (wide) .42f else 0f))
        val options = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val modes = LinearLayout(this).apply {
            background = GlassUi.glassPillDrawable(context)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        for (mode in listOf(false, true)) {
            val selected = mode == stereo
            modes.addView(label(if (mode) "Headset" else "Single view", 14f, 550, TEXT).apply {
                gravity = Gravity.CENTER
                isSelected = selected
                if (selected) background = GlassUi.glassPillDrawable(context, tintTop = 0x59, tintBottom = 0x36)
                setOnClickListener { stereo = mode; render() }
            }, LinearLayout.LayoutParams(0, dp(42), 1f))
        }
        options.addView(modes, params(bottom = 10))
        options.addView(alignment("Eye distance", prefs.ipdMm, 54, 74, " mm") { prefs.ipdMm = it })
        options.addView(alignment("Lens correction", prefs.distortion, 0, 160, "%") { prefs.distortion = it })
        layout.addView(options, LinearLayout.LayoutParams(if (wide) 0 else MATCH_PARENT, WRAP_CONTENT,
            if (wide) .58f else 0f).apply { if (wide) leftMargin = dp(12) else topMargin = dp(12) })
        panel.addView(layout, params())
    }


    private fun alignment(title: String, value: Int, low: Int, high: Int, suffix: String,
                          save: (Int) -> Unit): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val readout = label("$title   $value$suffix", 13f, 500, TEXT)
        addView(readout)
        addView(android.widget.SeekBar(context).apply {
            max = high - low
            progress = value - low
            contentDescription = title
            progressTintList = android.content.res.ColorStateList.valueOf(TEXT)
            thumbTintList = progressTintList
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: android.widget.SeekBar, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val next = low + progress
                        readout.text = "$title   $next$suffix"
                        save(next)
                    }
                }
                override fun onStartTrackingTouch(bar: android.widget.SeekBar) = Unit
                override fun onStopTrackingTouch(bar: android.widget.SeekBar) = Unit
            })
        }, MATCH_PARENT, dp(40))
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
        val macParsed = PcStreamProtocol.parseMacTarget(pcRaw)
        val pcSummary = when {
            pcRaw.isEmpty() -> "Tap to pair Mac over Wi-Fi or PC"
            macParsed != null && macParsed.host != null -> "Mac Wi-Fi (${macParsed.code}@${macParsed.host})"
            macParsed != null -> "Mac paired (${macParsed.code} · Wi-Fi or USB)"
            pcRaw.equals(PcStreamProtocol.USB_ALIAS, ignoreCase = true) -> "Windows PC · USB"
            else -> "PC stream · $pcRaw"
        }
        categoryCard(parent, "pc", GlassUi.Icon.MONITOR, TINT_VIOLET, "Mac / PC Screen", pcSummary) {
            val input = EditText(this@StartActivity).apply {
                hint = "Mac: code@IP or 8-digit code · PC: IP or usb"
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
                val mac = PcStreamProtocol.parseMacTarget(raw)
                val usb = raw.equals(PcStreamProtocol.USB_ALIAS, ignoreCase = true)
                val parsed = PcStreamProtocol.parseAddress(raw)
                when {
                    raw.isEmpty() -> { prefs.pcAddress = ""; showStatus("Off") }
                    mac != null -> {
                        val normalized = if (mac.host != null) {
                            if (mac.port == PcStreamProtocol.MAC_PORT) "${mac.code}@${mac.host}"
                            else "${mac.code}@${mac.host}:${mac.port}"
                        } else mac.code
                        prefs.pcAddress = normalized
                        if (input.text.toString() != normalized) {
                            input.setText(normalized)
                            input.setSelection(normalized.length)
                        }
                        showStatus(
                            if (mac.host != null) "Mac wireless paired (${mac.code} @ ${mac.host})"
                            else "Mac paired (${mac.code} · Wi-Fi or USB)",
                        )
                    }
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
                    else -> showStatus("Enter code@IP, 8-digit Mac code, usb, or PC IP")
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

        if (tab == 2) addVoiceSettings(parent)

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

    private fun addVoiceSettings(parent: LinearLayout) {
        val downloading = VoiceDownloads.progress != null
        val ready = !downloading && voice.ready
        val enabled = ready && voice.enabled
        val toggle = IosSwitch(this).apply {
            contentDescription = "Enable VYRA Voice"
            setChecked(enabled)
            isEnabled = ready
            onCheckedChange = { checked ->
                stopVoiceTest()
                if (checked && !voice.microphoneGranted) {
                    setChecked(false)
                    microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
                } else {
                    voice.enabled = checked
                    render()
                }
            }
        }
        val summary = if (ready) "Ready · Offline" else "Offline voice assistant"
        categoryCard(parent, "voice", GlassUi.Icon.MIC, TINT_CYAN, "VYRA Voice", summary, toggle) {
            if (!ready) {
                val download = VoiceModels.downloadBytes / 1_048_576.0
                val installed = VoiceModels.installedBytes / 1_048_576.0
                addView(body("English + বাংলা · %.1f MiB download · %.1f MiB installed".format(download, installed)))
                if (downloading) {
                    voiceStatus = body(downloadStatus()).also { addView(it) }
                    addView(actionPill("Cancel download") {
                        VoiceDownloads.cancel()
                        voiceStatus?.text = downloadStatus()
                    })
                    voiceHandler.postDelayed(refreshDownload, 250)
                } else {
                    VoiceDownloads.error?.let { addView(body(it)) }
                    addView(body("Download the model, then turn on VYRA Voice to allow microphone access."))
                    val action = if (VoiceDownloads.error == null) "Download Model" else "Retry download"
                    addView(actionPill(action) {
                        voice.enabled = false
                        VoiceDownloads.start(voice.modelDir)
                        render()
                    })
                }
                if (VoiceReplyDownloads.progress != null ||
                    VoiceReplyModels.installed(VoiceReplyModels.dir(this@StartActivity))) addReplyPack(this)
                return@categoryCard
            }

            val languages = VoiceSettings.languages
            addView(actionPill("Language · ${languages.getValue(voice.language)}") {
                stopVoiceTest()
                val options = languages.keys.toList()
                AlertDialog.Builder(this@StartActivity)
                    .setTitle("Voice language")
                    .setSingleChoiceItems(languages.values.toTypedArray(), options.indexOf(voice.language)) { dialog, index ->
                        voice.language = options[index]
                        dialog.dismiss()
                        render()
                    }
                    .show()
            })
            if (enabled) {
                addView(toggleRow("Hey VYRA", voice.wake) { voice.wake = it })
                addView(body("Keeps the mic listening locally while VR is in focus. Say “Hey VYRA” to give a command."))
                addView(divider())
                addView(toggleRow("V sign for voice", prefs.voiceGesture) { prefs.voiceGesture = it })
                addView(body("With hand tracking on, spread your index and middle fingers in a V for half a second. Fold the other fingers."))
                addView(divider())
            }
            addView(toggleRow("Continuous conversation", voice.continuous) { voice.continuous = it })
            addView(body("Tap the mic for one command or the waveform for a conversation. Press Back to stop."))
            addView(divider())
            addView(toggleRow("Assistant cursor", prefs.voiceCursor) { prefs.voiceCursor = it })
            addView(divider())
            addView(toggleRow("Spoken replies", voice.spoken) {
                voice.spoken = it
                if (!it) previewReplies?.close()
            })
            addView(body("Single commands can use an offline voice. Replies stay silent while the mic is open."))
            addReplyPack(this)
            addView(divider())
            addView(body("Voice stays on your device. Searches send your query to Google or YouTube."))
            if (enabled) {
                voiceStatus = body(testMessage).also {
                    it.visibility = if (testMessage.isBlank()) View.GONE else View.VISIBLE
                    addView(it)
                }
                val testing = testEngine != null
                addView(actionPill(if (testing) "Stop test" else "Test Voice") {
                    if (testing) stopVoiceTest() else startVoiceTest()
                    render()
                }, params(bottom = 8))
            }
            addView(actionPill("Remove speech recognition model") {
                stopVoiceTest()
                AlertDialog.Builder(this@StartActivity)
                    .setTitle("Remove voice model?")
                    .setMessage("Voice will turn off. Download the model again to use voice.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Remove") { _, _ ->
                        voice.enabled = false
                        if (!voice.modelDir.deleteRecursively()) {
                            Toast.makeText(this@StartActivity, "Couldn't remove all model files", Toast.LENGTH_LONG).show()
                        }
                        render()
                    }
                    .show()
            })
        }
    }

    private fun addReplyPack(parent: LinearLayout) = with(parent) {
        val dir = VoiceReplyModels.dir(this@StartActivity)
        val pack = VoiceReplyDownloads
        if (pack.progress != null) {
            replyStatus = body(replyProgress()).also { addView(it) }
            addView(actionPill("Cancel voice download") { pack.cancel() }, params(bottom = 8))
            voiceHandler.postDelayed(refreshReply, 250)
        } else if (VoiceReplyModels.installed(dir)) {
            addView(body("Natural English voice · Installed"))
            addView(actionPill("Preview voice") {
                stopVoiceTest()
                render()
                previewReplies = VoiceReplies(applicationContext).also {
                    it.speak("Your workspace is ready.")
                }
            }, params(bottom = 8))
            addView(actionPill("Remove English voice") {
                previewReplies?.close()
                if (!VoiceReplyModels.remove(dir)) {
                    Toast.makeText(this@StartActivity, "Could not remove the voice", Toast.LENGTH_LONG).show()
                }
                render()
            }, params(bottom = 8))
        } else {
            addView(body("Add a natural English voice. Bengali replies use an installed offline Android voice."))
            pack.error?.let { addView(body(it)) }
            val size = "%.1f MiB".format(VoiceReplyModels.downloadBytes / 1_048_576.0)
            val action = if (pack.error == null) "Download voice" else "Retry voice download"
            addView(actionPill("$action · $size") {
                pack.start(dir)
                render()
            }, params(bottom = 8))
        }
    }

    private fun replyProgress() = if (VoiceReplyDownloads.cancelling) "Cancelling…"
        else "Downloading English voice · ${VoiceReplyDownloads.progress ?: 100}%"

    private val refreshReply = object : Runnable {
        override fun run() {
            if (VoiceReplyDownloads.progress == null) render()
            else {
                replyStatus?.text = replyProgress()
                voiceHandler.postDelayed(this, 250)
            }
        }
    }

    private fun downloadStatus() = when {
        VoiceDownloads.cancelling -> "Cancelling…"
        VoiceDownloads.progress == 100 -> "Verifying model…"
        else -> "Downloading · ${VoiceDownloads.progress ?: 100}%"
    }

    private val refreshDownload = object : Runnable {
        override fun run() {
            if (VoiceDownloads.progress == null) {
                render()
            } else {
                voiceStatus?.text = downloadStatus()
                voiceHandler.postDelayed(this, 250)
            }
        }
    }

    private fun startVoiceTest() {
        previewReplies?.close()
        if (!voice.enabled || !voice.ready) return
        val session = ++testSession
        fun update(message: String, finished: Boolean) {
            runOnUiThread {
                if (session != testSession) return@runOnUiThread
                if (finished) {
                    stopVoiceTest(message)
                    render()
                } else {
                    testMessage = message
                    voiceStatus?.text = message
                }
            }
        }
        testMessage = "Loading model…"
        testEngine = VoiceEngine(
            voice.modelDir, voice.language,
            onState = { state ->
                val message = when (state) {
                    "listening" -> "Listening… Say a phrase."
                    "speech" -> "Hearing speech…"
                    "recognizing" -> "Recognizing…"
                    else -> "Loading model…"
                }
                update(message, false)
            },
            onText = { update(it, true) },
            onError = { update(it, true) },
        )
        voiceHandler.postDelayed(testTimeout, 15_000)
        testEngine?.start(continuous = false)
    }

    private val testTimeout = Runnable {
        stopVoiceTest("Test timed out. Try again.")
        render()
    }

    private fun stopVoiceTest(message: String = "") {
        previewReplies?.close()
        previewReplies = null
        testMessage = message
        val engine = testEngine ?: return
        ++testSession
        voiceHandler.removeCallbacks(testTimeout)
        testEngine = null
        engine.close()
    }

    private fun categoryCard(
        parent: LinearLayout,
        key: String,
        icon: GlassUi.Icon,
        tint: Int,
        title: String,
        subtitle: String,
        trailing: View? = null,
        buildBody: LinearLayout.() -> Unit,
    ) {
        val category = when (key) {
            "hands" -> 0
            "apps", "pc", "voice" -> 2
            "room" -> 3
            else -> 4
        }
        if (category != tab) return
        glassCard(parent, radiusDp = 22f, padV = 12, bottom = 10) {
            val header = LinearLayout(this@StartActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL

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
            if (trailing != null) header.addView(trailing)

            addView(header, params(bottom = 10))
            val bodyCol = LinearLayout(this@StartActivity).apply { orientation = LinearLayout.VERTICAL }
            bodyCol.buildBody()
            addView(bodyCol, params())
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
        val TEXT_MUTED = 0xBFFFFFFF.toInt()
        val SEPARATOR = 0x24FFFFFF.toInt()
        val TINT_BLUE = 0xFF7DD3FC.toInt()
        val TINT_GREEN = 0xFF6EE7B7.toInt()
        val TINT_CYAN = 0xFF67E8F9.toInt()
        val TINT_VIOLET = 0xFFC4B5FD.toInt()
    }
}
