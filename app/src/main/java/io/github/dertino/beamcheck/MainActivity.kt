package io.github.dertino.beamcheck

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.content.Intent
import android.net.Uri
import io.github.dertino.beamcheck.show.Backup
import io.github.dertino.beamcheck.show.ConfigStore
import io.github.dertino.beamcheck.show.Importer
import io.github.dertino.beamcheck.show.LoadedShow
import io.github.dertino.beamcheck.show.PatchPanel
import io.github.dertino.beamcheck.show.ShowEngine
import io.github.dertino.beamcheck.show.ShowPanel
import io.github.dertino.beamcheck.show.Keys
import io.github.dertino.beamcheck.show.tr
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.view.ViewGroup
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : Activity() {

    private val sender = ArtNetSender()
    private val monitor = ArtNetMonitor()
    /** Fader bank: the 512 channel values set with the vertical faders. */
    private val bank = IntArray(512)
    private lateinit var faderBank: FaderBankView
    private var currentShow: LoadedShow? = null
    private val ui = Handler(Looper.getMainLooper())

    // Fader page
    private lateinit var faderPage: View
    private lateinit var universeEdit: EditText
    private lateinit var targetEdit: EditText
    private lateinit var targetText: TextView
    private lateinit var sendSwitch: Switch

    // Monitor page
    private lateinit var monitorPage: View
    private lateinit var monitorUniverseEdit: EditText
    private lateinit var listenSwitch: Switch
    private lateinit var monitorStatus: TextView
    private lateinit var universeButtons: LinearLayout
    private lateinit var sourcesList: LinearLayout
    private lateinit var dmxGrid: DmxGridView
    private lateinit var formatButtons: List<Button>

    private lateinit var tabFader: Button
    private lateinit var tabMonitor: Button
    private lateinit var tabScope: Button

    // Tinotronix page
    private lateinit var scopePage: View
    private lateinit var scopeView: TinotronixScopeView
    private var scopeKey: String? = null

    // Lamps
    private lateinit var lampsContainer: LinearLayout
    private val lamps = mutableListOf<Lamp>()
    private val lampSwatches = mutableListOf<View>()
    private val lampDims = mutableListOf<SeekBar>()

    private var currentTab = TAB_FADER
    private var resumed = false
    private var shownSourceKeys = emptyList<String>()

    private var localNet: LocalNet? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var shownUniverses = emptyList<Int>()

    // Settings
    private var autoStop = true
    private var runInBackground = true
    private var limitedBroadcast = true

    private val prefs by lazy { getSharedPreferences("state", MODE_PRIVATE) }

    private val refresh = object : Runnable {
        override fun run() {
            updateStatus()
            ui.postDelayed(this, REFRESH_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        setupWindow()

        faderPage = findViewById(R.id.faderPage)
        universeEdit = findViewById(R.id.universeEdit)
        targetEdit = findViewById(R.id.targetEdit)
        targetText = findViewById(R.id.targetText)
        sendSwitch = findViewById(R.id.sendSwitch)

        monitorPage = findViewById(R.id.monitorPage)
        monitorUniverseEdit = findViewById(R.id.monitorUniverseEdit)
        listenSwitch = findViewById(R.id.listenSwitch)
        monitorStatus = findViewById(R.id.monitorStatus)
        universeButtons = findViewById(R.id.universeButtons)
        sourcesList = findViewById(R.id.sourcesList)
        dmxGrid = findViewById(R.id.dmxGrid)
        formatButtons = listOf(findViewById(R.id.formatDec), findViewById(R.id.formatHex), findViewById(R.id.formatPercent))

        tabFader = findViewById(R.id.tabFader)
        tabMonitor = findViewById(R.id.tabMonitor)
        tabScope = findViewById(R.id.tabScope)
        scopePage = findViewById(R.id.scopePage)
        scopeView = findViewById(R.id.scopeView)
        lampsContainer = findViewById(R.id.lampsContainer)

        scopeView.monitor = monitor
        scopeView.prefs = prefs
        scopeView.onSourceStep = { stepScopeSource(it) }
        scopeView.onExit = { leaveScope() }

        sender.onError = { message, fatal ->
            runOnUiThread {
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                if (fatal) sendSwitch.isChecked = false
            }
        }
        monitor.onError = { message, fatal ->
            runOnUiThread {
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                if (fatal) listenSwitch.isChecked = false
            }
        }

        // --- tabs & settings ---
        tabFader.setOnClickListener { showTab(TAB_FADER) }
        tabMonitor.setOnClickListener { showTab(TAB_MONITOR) }
        tabScope.setOnClickListener { showTab(TAB_SCOPE) }
        setupShow()
        findViewById<Button>(R.id.settingsButton).setOnClickListener {
            if (currentTab == TAB_SETTINGS) showTab(previousTab) else { buildSettings(); showTab(TAB_SETTINGS) }
        }
        findViewById<Button>(R.id.faderModeOff).setOnClickListener { setFaderMode(FADER_OFF) }
        findViewById<Button>(R.id.faderModeTest).setOnClickListener { setFaderMode(FADER_TEST) }
        findViewById<Button>(R.id.faderModeHold).setOnClickListener { setFaderMode(FADER_HOLD) }

        // --- fader page ---
        universeEdit.addTextChangedListener(watcher { sender.universe = parseUniverse(universeEdit); updateBankLabels() })
        targetEdit.addTextChangedListener(watcher { updateTarget() })
        sendSwitch.setOnCheckedChangeListener { _, on ->
            if (on) startSending() else stopSending()
            if (::showPanel.isInitialized) showPanel.updateOutput()
        }
        setupFaderBank()
        fun stepUni(d: Int) = universeEdit.setText((parseUniverse(universeEdit) + d).coerceIn(0, ArtNetSender.MAX_UNIVERSE).toString())
        findViewById<Button>(R.id.faderUniPrev).setOnClickListener { stepUni(-1) }
        findViewById<Button>(R.id.faderUniNext).setOnClickListener { stepUni(1) }
        findViewById<Button>(R.id.blackoutButton).setOnClickListener {
            bank.fill(0); faderBank.invalidate()
            lamps.forEach { it.dimmer = 0 }
            lampDims.forEach { it.progress = 0 }
            refreshLampSwatches()
            pushDmx()
        }
        findViewById<Button>(R.id.addLampButton).setOnClickListener { addLamp() }
        findViewById<Button>(R.id.allColorButton).setOnClickListener { colorForAll() }
        findViewById<Button>(R.id.presetsButton).setOnClickListener { showPresets() }


        // --- monitor page ---
        monitorUniverseEdit.addTextChangedListener(watcher { monitor.watchedUniverse = parseUniverse(monitorUniverseEdit) })
        listenSwitch.setOnCheckedChangeListener { _, on -> if (on) startListening() else stopListening() }
        findViewById<Button>(R.id.pollButton).setOnClickListener { pollNodes() }
        setupMonitorControls()
        DmxGridView.Format.values().forEachIndexed { i, f ->
            formatButtons[i].setOnClickListener { setFormat(f) }
        }

        restoreState()
    }

    override fun onStart() {
        super.onStart()
        // coming back to the monitor or the scope: listen again
        if ((currentTab == TAB_MONITOR || currentTab == TAB_SCOPE) && !listenSwitch.isChecked) listenSwitch.isChecked = true
        // back from the background: Android may have cut the old socket off – open a fresh one
        else if (monitor.isRunning) restartListening()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        updateTarget()
        ui.post(refresh)
        scopeView.setActive(currentTab == TAB_SCOPE)
        applyFullscreen()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyFullscreen() // a dialog may have brought the bars back
    }

    // --- Window: edge to edge, full screen for the scope ------------------------

    private lateinit var root: View
    private lateinit var tabBar: View
    private var lastInsets: WindowInsets? = null

    @Suppress("DEPRECATION")
    private val legacyLayoutFlags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION

    private fun setupWindow() {
        root = findViewById(R.id.root)
        tabBar = findViewById(R.id.tabBar)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = legacyLayoutFlags
        }
        root.setOnApplyWindowInsetsListener { _, insets ->
            lastInsets = insets
            applyInsets()
            insets
        }
    }

    /** Normal tabs keep clear of bars, cutout and keyboard; the scope runs edge to edge. */
    private fun applyInsets() {
        val ins = lastInsets ?: return
        var cl = 0; var ct = 0; var cr = 0; var cb = 0
        if (Build.VERSION.SDK_INT >= 28) ins.displayCutout?.let {
            cl = it.safeInsetLeft; ct = it.safeInsetTop; cr = it.safeInsetRight; cb = it.safeInsetBottom
        }
        val base = dp(8)
        if (currentTab == TAB_SCOPE) {
            // bars only pop up over the scope when swiped in, so only the camera cutout is kept free (for the tabs)
            root.setPadding(0, 0, 0, 0)
            tabBar.setPadding(base + cl, ct, base + cr, 0)
            return
        }
        if (Build.VERSION.SDK_INT >= 30) {
            val i = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            root.setPadding(i.left, i.top, i.right, i.bottom)
        } else {
            @Suppress("DEPRECATION")
            root.setPadding(
                maxOf(ins.systemWindowInsetLeft, cl), maxOf(ins.systemWindowInsetTop, ct),
                maxOf(ins.systemWindowInsetRight, cr), maxOf(ins.systemWindowInsetBottom, cb),
            )
        }
        tabBar.setPadding(base, 0, base, 0)
    }

    /** Immersive mode while the scope is shown: a swipe from the edge brings the bars back for a moment. */
    private fun applyFullscreen() {
        if (!::root.isInitialized) return
        val full = currentTab == TAB_SCOPE
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.let { c ->
                if (full) {
                    c.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    c.hide(WindowInsets.Type.systemBars())
                } else {
                    c.show(WindowInsets.Type.systemBars())
                }
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = legacyLayoutFlags or (if (full)
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            else 0)
        }
        applyInsets()
        root.requestApplyInsets()
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        ui.removeCallbacks(refresh)
        scopeView.setActive(false)
        // Focus lost (other app, notification shade, split screen): stop sending if wanted –
        // never during a show, the light must not drop because of a notification.
        if (autoStop && currentTab != TAB_SHOW) sendSwitch.isChecked = false
        if (::showPanel.isInitialized) showPanel.save()
        saveState()
    }

    override fun onStop() {
        super.onStop()
        // nothing stays "held" when the app leaves the screen
        showEngine.strobe = false; showEngine.blinder = false; showEngine.smoke = false
        // In the background the monitor only keeps running if the user asked for it
        // (then Tinotronix MEMORY keeps collecting).
        if (!runInBackground) listenSwitch.isChecked = false
    }

    override fun onDestroy() {
        sender.stop()
        monitor.stop()
        releaseMulticastLock()
        wifiLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    // --- Show + Patch (TinoDMX) ---------------------------------------------------

    private val showEngine = ShowEngine()
    private lateinit var config: ConfigStore
    private lateinit var showPanel: ShowPanel
    private lateinit var patchPanel: PatchPanel

    private fun setupShow() {
        config = ConfigStore(this)
        io.github.dertino.beamcheck.show.Demo.ensure(this, config)
        showPanel = ShowPanel(this, showEngine, setSending = { on -> sendSwitch.isChecked = on }, isSending = { sendSwitch.isChecked },
            onSaveShow = { saveShowAs() },
            onAddGroup = { name, fx -> addPatchGroup(name, fx) })
        patchPanel = PatchPanel(this, config, onChanged = { loadPatch(it) }, requestImport = { pickImport() }, onOutputs = { applyOutputs() })
        applyOutputs()
        findViewById<android.widget.FrameLayout>(R.id.showPage).addView(showPanel.root)
        findViewById<android.widget.FrameLayout>(R.id.patchPage).addView(patchPanel.root)
        findViewById<View>(R.id.tabShow).setOnClickListener { showTab(TAB_SHOW) }
        // full-screen mark right after the word, not pushed to the edge of the tab
        findViewById<Button>(R.id.tabScope).let { b ->
            val d = resources.getDrawable(R.drawable.ic_fullscreen, theme).mutate()
            val size = (b.textSize * 0.95f).toInt()
            d.setBounds(0, 0, size, size)
            d.setTint(0xFFFFFFFF.toInt())
            val sp = android.text.SpannableString("TINOTRONIX  ")
            val align = if (android.os.Build.VERSION.SDK_INT >= 29) android.text.style.DynamicDrawableSpan.ALIGN_CENTER else android.text.style.DynamicDrawableSpan.ALIGN_BASELINE
            sp.setSpan(android.text.style.ImageSpan(d, align), sp.length - 1, sp.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            b.isAllCaps = false   // caps would drop the icon
            b.text = sp
        }
        findViewById<View>(R.id.tabPatch).setOnClickListener { showTab(TAB_PATCH) }
        sender.provider = { showEngine.render() }
        loadPatch(prefs.getString(KEY_PATCH, "") ?: "")
        // after onCreate has set everything up
        ui.post { handleIncoming(intent) }
    }

    /** Per-universe destinations from the Patch page (plugin format "output N = artnet <ip>"). */
    private fun applyOutputs() {
        val routes = HashMap<Int, java.net.InetAddress?>()
        for ((u, v) in config.readOutputs()) {
            when {
                v == "off" -> routes[u] = null
                v.startsWith("artnet ") -> NetUtil.parseIPv4(v.removePrefix("artnet ").trim())?.let { routes[u] = it }
            }
        }
        sender.routes = routes
    }

    /** Loads a patch in the background (the library may need unpacking first). */
    private fun loadPatch(name: String) {
        prefs.edit().putString(KEY_PATCH, name).apply()
        Thread {
            val s: LoadedShow? = try { config.load(name) } catch (e: Exception) { null }
            runOnUiThread {
                currentShow = s
                updateBankLabels()
                showPanel.setShow(s)
                patchPanel.setShow(name, s)
            }
        }.start()
    }

    private fun pickImport() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        @Suppress("DEPRECATION")
        startActivityForResult(i, REQ_IMPORT)
    }

    @Deprecated("plain Activity without AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_SAVE && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val bytes = pendingSave ?: return
            try {
                contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                Toast.makeText(this, R.string.backup_saved, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, e.message ?: e.toString(), Toast.LENGTH_LONG).show()
            }
            pendingSave = null
            return
        }
        if (requestCode != REQ_IMPORT || resultCode != RESULT_OK || data == null) return
        val uris = ArrayList<Uri>()
        data.clipData?.let { c -> for (k in 0 until c.itemCount) uris.add(c.getItemAt(k).uri) }
        data.data?.let { if (it !in uris) uris.add(it) }
        importUris(uris)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncoming(intent)
    }

    private fun handleIncoming(i: Intent?) {
        i ?: return
        val uris = ArrayList<Uri>()
        when (i.action) {
            Intent.ACTION_VIEW -> i.data?.let { uris.add(it) }
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                (i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))?.let { uris.add(it) }
            }
        }
        if (uris.isEmpty()) return
        i.action = Intent.ACTION_MAIN   // don't import again on rotation / resume
        showTab(TAB_PATCH)
        importUris(uris)
    }

    private fun importUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val importer = Importer(this, config)
        Thread {
            val lines = ArrayList<String>()
            var patch: String? = null
            var fader: String? = null
            for (u in uris) {
                try {
                    val r = importer.import(u)
                    lines.addAll(r.lines)
                    r.patch?.let { patch = it }
                    r.faderJson?.let { fader = it }
                } catch (e: Exception) {
                    lines.add("⚠ " + (e.message ?: e.toString()))
                }
            }
            runOnUiThread {
                fader?.let { lines.add(mergeFader(it)) }
                AlertDialog.Builder(this).setTitle(getString(R.string.import_done))
                    .setMessage(lines.joinToString("\n"))
                    .setPositiveButton(android.R.string.ok, null).show()
                applyOutputs()
                loadPatch(patch ?: patchPanel.patchName)
            }
        }.start()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::showPanel.isInitialized) showPanel.arrange()
    }

    // --- Tabs ------------------------------------------------------------------

    /** Back from the scope to the tab it was opened from. */
    private fun leaveScope() = showTab(if (previousTab == TAB_SCOPE) TAB_FADER else previousTab)

    @Deprecated("Back gesture / back key; still delivered because the app doesn't opt into predictive back")
    override fun onBackPressed() {
        if (currentTab == TAB_SCOPE) leaveScope() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    private var previousTab = TAB_FADER

    /** Tabs: the open one gets a lit panel with an amber bar under it, the others are plain but readable. */
    private fun tabLook(b: Button, on: Boolean) {
        b.alpha = 1f
        b.setTextColor(if (on) 0xFFFFFFFF.toInt() else 0xFFA0A7B0.toInt())
        b.background = if (on) android.graphics.drawable.LayerDrawable(arrayOf(
            GradientDrawable().apply { setColor(0xFF353B44.toInt()); cornerRadii = floatArrayOf(dp(8).toFloat(), dp(8).toFloat(), dp(8).toFloat(), dp(8).toFloat(), 0f, 0f, 0f, 0f) },
            GradientDrawable().apply { setColor(Keys.AMBER) },
        )).apply { setLayerInset(1, dp(10), 0, dp(10), 0); setLayerGravity(1, Gravity.BOTTOM); setLayerHeight(1, dp(4)) }
        else GradientDrawable().apply { setColor(0x00000000) }
    }

    /** Which of the extra tabs (Monitor, Tinotronix) show up in the tab bar: 0 both, 1 Monitor, 2 Tinotronix, 3 none. */
    private var extraTabs = 0

    private fun applyExtraTabs() {
        tabMonitor.visibility = if (extraTabs == 0 || extraTabs == 1) View.VISIBLE else View.GONE
        tabScope.visibility = if (extraTabs == 0 || extraTabs == 2) View.VISIBLE else View.GONE
        if ((currentTab == TAB_MONITOR && tabMonitor.visibility != View.VISIBLE) ||
            (currentTab == TAB_SCOPE && tabScope.visibility != View.VISIBLE)) showTab(TAB_SHOW)
    }

    /** Every plain button becomes a raised key (switches, check boxes and the tabs keep their own look). */
    private fun styleKeys(v: View) {
        if (v is android.widget.CompoundButton) return
        if (v is Button) {
            if (v.id in TAB_IDS || v.id == R.id.settingsButton) return
            Keys.style(v)
            return
        }
        if (v is ViewGroup) for (i in 0 until v.childCount) styleKeys(v.getChildAt(i))
    }

    private fun showTab(tab: Int) {
        if (tab != currentTab && currentTab != TAB_SCOPE && currentTab != TAB_SETTINGS) previousTab = currentTab
        if (currentTab == TAB_FADER && tab != TAB_FADER && faderMode == FADER_TEST) faderMode = FADER_OFF
        currentTab = tab
        findViewById<View>(R.id.settingsPage).visibility = if (tab == TAB_SETTINGS) View.VISIBLE else View.GONE
        findViewById<View>(R.id.settingsButton).alpha = if (tab == TAB_SETTINGS) 1f else 0.75f
        applyFaderMode()
        // the scope gets the whole screen: no tab bar (EXIT or the back gesture lead out)
        val bar = if (tab == TAB_SCOPE) View.GONE else View.VISIBLE
        findViewById<View>(R.id.tabBar).visibility = bar
        findViewById<View>(R.id.tabDivider).visibility = bar
        faderPage.visibility = if (tab == TAB_FADER) View.VISIBLE else View.GONE
        monitorPage.visibility = if (tab == TAB_MONITOR) View.VISIBLE else View.GONE
        scopePage.visibility = if (tab == TAB_SCOPE) View.VISIBLE else View.GONE
        findViewById<View>(R.id.showPage).visibility = if (tab == TAB_SHOW) View.VISIBLE else View.GONE
        findViewById<View>(R.id.patchPage).visibility = if (tab == TAB_PATCH) View.VISIBLE else View.GONE
        tabLook(findViewById(R.id.tabShow), tab == TAB_SHOW)
        tabLook(findViewById(R.id.tabPatch), tab == TAB_PATCH)
        tabLook(tabFader, tab == TAB_FADER)
        tabLook(tabMonitor, tab == TAB_MONITOR)
        tabLook(tabScope, tab == TAB_SCOPE)
        prefs.edit().putInt(KEY_TAB, tab).apply()

        // the scope is a landscape instrument; the rest follows the phone
        requestedOrientation = if (tab == TAB_SCOPE) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

        // monitor and scope listen automatically; leaving them stops listening unless it should run in the background
        if (tab == TAB_MONITOR || tab == TAB_SCOPE) {
            if (!listenSwitch.isChecked) listenSwitch.isChecked = true
        } else if (!runInBackground && listenSwitch.isChecked) {
            listenSwitch.isChecked = false
        }
        if (tab == TAB_SCOPE) pickScopeSourceIfNeeded()
        scopeView.setActive(tab == TAB_SCOPE && resumed)
        applyFullscreen()
        updateKeepScreenOn()
        updateStatus()
    }

    private fun updateKeepScreenOn() {
        val on = sendSwitch.isChecked || (listenSwitch.isChecked && (currentTab == TAB_MONITOR || currentTab == TAB_SCOPE))
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        updateWifiLock()
    }

    private var wifiLock: WifiManager.WifiLock? = null

    /**
     * Wi-Fi power save: the phone then only wakes up every beacon (~100 ms) and gets broadcasts
     * in batches – Art-Net arrives at ~10 instead of 40 packets/s and goes out unevenly.
     * While sending or listening, Wi-Fi stays fully awake (low-latency mode from Android 10).
     */
    private fun updateWifiLock() {
        val want = sendSwitch.isChecked || listenSwitch.isChecked
        if (want && wifiLock?.isHeld != true) {
            val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
            @Suppress("DEPRECATION")
            val mode = if (android.os.Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = try {
                wifi.createWifiLock(mode, "tinodmx-artnet").apply { setReferenceCounted(false); acquire() }
            } catch (_: Exception) { null }
        } else if (!want) {
            wifiLock?.let { if (it.isHeld) it.release() }
            wifiLock = null
        }
    }

    // --- Tinotronix source ----------------------------------------------------

    private fun setScopeKey(key: String?) {
        scopeKey = key
        scopeView.sourceKey = key
        prefs.edit().putString(KEY_SCOPE_SRC, key).apply()
        shownSourceKeys = emptyList() // re-highlight the sender list
        shownDevices = ""
    }

    /** No sender chosen yet (or it is gone): take the watched universe, else the first sender. */
    private fun pickScopeSourceIfNeeded() {
        if (!monitor.isRunning) return
        val sources = monitor.snapshot().sources
        if (sources.isEmpty()) return
        val keys = sources.map { "${it.ip}/${it.universe}" }
        if (scopeKey != null && scopeKey in keys) return
        val pick = sources.firstOrNull { it.universe == monitor.watchedUniverse && !it.own }
            ?: sources.firstOrNull { !it.own } ?: sources.first()
        setScopeKey("${pick.ip}/${pick.universe}")
    }

    /** SOURCE knob: next / previous universe on the network (all senders, sorted by universe). */
    private fun stepScopeSource(d: Int) {
        val keys = monitor.activeKeys()
        if (keys.isEmpty()) return
        val cur = keys.indexOf(scopeKey)
        val i = if (cur < 0) (if (d > 0) 0 else keys.size - 1) else (cur + d).coerceIn(0, keys.size - 1)
        if (keys[i] != scopeKey) setScopeKey(keys[i])
    }

    // --- Sending -----------------------------------------------------------

    private fun startSending() {
        if (!updateTarget()) {
            sendSwitch.isChecked = false
            return
        }
        sender.universe = parseUniverse(universeEdit)
        pushDmx()
        sender.start()
        updateKeepScreenOn()
    }

    private fun stopSending() {
        sender.stop()
        updateKeepScreenOn()
        updateStatus()
    }

    /** Resolves the destination; returns false if there is nothing to send to. */
    private fun updateTarget(): Boolean {
        val local = NetUtil.findLocalNetwork(this)
        localNet = local
        monitor.ownAddress = local?.localAddress
        val manual = targetEdit.text.toString().trim()
        // 255.255.255.255 reaches every device on the Wi-Fi/LAN segment, even ones set up with
        // another IP range; on the phone's own hotspot (no bound network) the subnet broadcast is safer
        val target = when {
            manual.isNotEmpty() -> NetUtil.parseIPv4(manual)
            limitedBroadcast && local?.network != null -> java.net.InetAddress.getByName("255.255.255.255")
            else -> local?.broadcast
        }

        if (target == null) {
            targetText.text = getString(if (manual.isNotEmpty()) R.string.invalid_ip else R.string.no_network)
            targetText.visibility = View.VISIBLE
            return false
        }
        sender.network = local?.network
        sender.target = target
        targetText.text = getString(R.string.target_info, target.hostAddress, local?.name ?: "–")
        // only problems are shown on the fader page; where it goes is in the line under the tabs
        targetText.visibility = View.GONE
        return true
    }

    private fun parseUniverse(edit: EditText): Int =
        edit.text.toString().toIntOrNull()?.coerceIn(0, ArtNetSender.MAX_UNIVERSE) ?: 0

    /** Builds the 512-byte frame from the fader bank and the lamps. Same channel twice: highest value wins. */
    private fun pushDmx() {
        val frame = ByteArray(ArtNetSender.DMX_CHANNELS)
        for (i in 0 until 512) frame[i] = (if (::faderBank.isInitialized && faderBank.flashing(i + 1)) 255 else bank[i]).toByte()
        for (lamp in lamps) lamp.writeInto(frame)
        sender.setDmx(frame)
    }

    // --- Monitor -------------------------------------------------------------

    private fun startListening() {
        val local = NetUtil.findLocalNetwork(this)
        localNet = local
        if (local == null) {
            Toast.makeText(this, R.string.monitor_no_net, Toast.LENGTH_LONG).show()
            listenSwitch.isChecked = false
            return
        }
        acquireMulticastLock()
        monitor.ownAddress = local.localAddress
        monitor.watchedUniverse = parseUniverse(monitorUniverseEdit)
        monitor.start(local.network)
        updateKeepScreenOn()
        updateStatus()
    }

    private fun stopListening() {
        monitor.stop()
        releaseMulticastLock()
        updateKeepScreenOn()
        updateStatus()
    }

    private fun pollNodes() {
        if (!listenSwitch.isChecked) listenSwitch.isChecked = true
        val bc = localNet?.broadcast ?: return
        // The socket opens on the monitor thread; give it a moment on the first start.
        ui.postDelayed({ monitor.poll(bc) }, 300)
    }

    /** Without this lock many phones drop broadcast packets in the Wi-Fi driver. */
    private fun acquireMulticastLock() {
        if (multicastLock?.isHeld == true) return
        val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
        multicastLock = wifi.createMulticastLock("beamcheck-monitor").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseMulticastLock() {
        multicastLock?.let { if (it.isHeld) it.release() }
        multicastLock = null
    }

    // --- Monitor controls: universe stepper/slider, columns ------------------------

    private lateinit var uniSlider: SeekBar
    private lateinit var columnsButton: Button
    private var settingUniverse = false

    private fun setupMonitorControls() {
        uniSlider = findViewById(R.id.uniSlider)
        columnsButton = findViewById(R.id.columnsButton)
        fun step(d: Int) {
            val u = (parseUniverse(monitorUniverseEdit) + d).coerceIn(0, ArtNetSender.MAX_UNIVERSE)
            monitorUniverseEdit.setText(u.toString())
        }
        findViewById<Button>(R.id.uniPrev).setOnClickListener { step(-1) }
        findViewById<Button>(R.id.uniNext).setOnClickListener { step(1) }
        uniSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                if (fromUser && !settingUniverse) monitorUniverseEdit.setText(p.toString())
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })
        monitorUniverseEdit.addTextChangedListener(watcher {
            val u = parseUniverse(monitorUniverseEdit)
            settingUniverse = true
            if (u > uniSlider.max) uniSlider.max = u
            uniSlider.progress = u
            settingUniverse = false
        })
        dmxGrid.columnSetting = prefs.getInt(KEY_COLUMNS, 0)
        updateColumnsButton()
        columnsButton.setOnClickListener {
            val next = when (dmxGrid.columnSetting) { 0 -> 8; 8 -> 16; 16 -> 32; else -> 0 }
            dmxGrid.columnSetting = next
            prefs.edit().putInt(KEY_COLUMNS, next).apply()
            updateColumnsButton()
        }
    }

    private fun updateColumnsButton() {
        val c = dmxGrid.columnSetting
        columnsButton.text = getString(R.string.columns) + " " + (if (c == 0) "Auto (${dmxGrid.columns})" else c.toString())
    }

    /** Keeps the sender/node lists short so the grid keeps its space. */
    private fun capHeight(id: Int, items: Int) {
        val v = findViewById<View>(id)
        val h = if (items > 4) dp(200) else ViewGroup.LayoutParams.WRAP_CONTENT
        if (v.layoutParams.height != h) { v.layoutParams = v.layoutParams.apply { height = h } }
    }

    private fun setFormat(f: DmxGridView.Format) {
        dmxGrid.format = f
        formatButtons.forEachIndexed { i, b -> b.alpha = 1f; Keys.style(b, i == f.ordinal) }
        prefs.edit().putInt(KEY_FORMAT, f.ordinal).apply()
    }

    // --- Status (runs every REFRESH_MS while the app is visible) -------------

    private var lastNetCheck = 0L

    /**
     * Wi-Fi changed (reconnect, other access point, back from the background): sockets bound to
     * the old network receive and send nothing any more – rebind both.
     */
    private fun checkNetwork() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastNetCheck < 2000) return
        lastNetCheck = now
        if (!monitor.isRunning && !sendSwitch.isChecked) return
        val local = NetUtil.findLocalNetwork(this) ?: return
        if (monitor.isRunning && local.network != monitor.boundNetwork) restartListening()
        if (sendSwitch.isChecked && local.network != sender.network) updateTarget()
    }

    private fun restartListening() {
        monitor.stop()
        val local = NetUtil.findLocalNetwork(this) ?: return
        monitor.ownAddress = local.localAddress
        monitor.start(local.network)
    }

    private fun updateStatus() {
        checkNetwork()
        updateSendInfo()
        if (sendSwitch.isChecked) {
            val t = sender.target?.hostAddress ?: "–"
            targetText.text = getString(R.string.sent_status, t, localNet?.name ?: "–", sender.packetsPerSecond)
        }
        // also when the remembered sender (e.g. from an earlier session) hasn't sent anything this time
        if (currentTab == TAB_SCOPE && (scopeKey == null || monitor.sourceData(scopeKey!!) == null)) pickScopeSourceIfNeeded()
        if (monitorPage.visibility != View.VISIBLE) return

        if (!monitor.isRunning) {
            monitorStatus.text = getString(R.string.monitor_off)
            return
        }
        val snap = monitor.snapshot()
        val uni = monitor.watchedUniverse
        val rate = snap.sources.filter { it.universe == uni }.sumOf { it.packetsPerSecond }
        // nothing for a few seconds: no signal – the last values stay, greyed out
        val stale = snap.universeData != null && snap.universeAgeMs > STALE_MS
        monitorStatus.text = when {
            snap.universeData == null -> getString(R.string.monitor_waiting, uni)
            stale -> getString(R.string.monitor_stale, uni, formatAge(snap.universeAgeMs))
            else -> getString(R.string.monitor_status, uni, rate, formatAge(snap.universeAgeMs))
        }
        dmxGrid.stale = stale
        dmxGrid.setData(snap.universeData)

        // Active universes as buttons (rebuilt only when the set changes)
        val active = snap.sources.map { it.universe }.distinct().sorted()
        val wantMax = maxOf(63, (active.maxOrNull() ?: 0) + 8, uni)
        if (uniSlider.max != wantMax) { settingUniverse = true; uniSlider.max = wantMax; uniSlider.progress = uni; settingUniverse = false }
        capHeight(R.id.sourcesScroll, (snap.sources.map { it.ip } + snap.nodes.map { it.ip }).distinct().size)
        if (active != shownUniverses) {
            shownUniverses = active
            universeButtons.removeAllViews()
            for (u in active) {
                val b = Button(this)
                b.text = "U$u"; b.minWidth = 0; b.minimumWidth = 0
                b.setOnClickListener { monitorUniverseEdit.setText(u.toString()) }
                universeButtons.addView(b)
            }
        }
        universeButtons.let { bar ->
            for (i in 0 until bar.childCount) {
                val b = bar.getChildAt(i) as Button
                val sel = b.text.toString() == "U$uni"
                if (b.tag != sel) { b.tag = sel; Keys.style(b, sel) }
            }
        }

        updateDeviceRows(snap)
    }

    private fun ipKey(ip: String): Long =
        ip.split('.').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 4 }?.fold(0L) { a, b -> a * 256 + b } ?: Long.MAX_VALUE

    private var shownDevices = ""

    /** One row per IP: name, what it sends (tappable universes), what it puts out as DMX. */
    private fun updateDeviceRows(snap: ArtNetMonitor.Snapshot) {
        val ownIp = localNet?.localAddress?.hostAddress
        val ips = (snap.sources.map { it.ip } + snap.nodes.map { it.ip } + listOfNotNull(if (sendSwitch.isChecked) ownIp else null))
            .distinct().sortedBy { ipKey(it) }
        val sig = ips.joinToString("|") { ip ->
            ip + snap.sources.filter { it.ip == ip }.joinToString(",") { "${it.universe}:${it.packetsPerSecond}" } +
                (snap.nodes.firstOrNull { it.ip == ip }?.let { it.shortName + it.outputs } ?: "")
        } + scopeKey
        if (sig == shownDevices) return
        shownDevices = sig
        sourcesList.removeAllViews()
        if (ips.isEmpty()) { sourcesList.addView(TextView(this).apply { setText(R.string.none_yet); alpha = 0.6f }); return }
        // a real table: header, one row per device, columns lined up
        val table = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { cornerRadius = dp(6).toFloat(); setColor(0xFF1E2126.toInt()); setStroke(dp(1), 0xFF3A414B.toInt()) }
            setPadding(dp(1), dp(1), dp(1), dp(1))
        }
        fun cell(text: String, w: Int, weight: Float = 0f, color: Int = 0xFFE6E8EB.toInt(), mono: Boolean = false, bold: Boolean = false) =
            TextView(this).apply {
                this.text = text; textSize = 14f; setTextColor(color); setPadding(dp(10), 0, dp(6), 0)
                if (mono) typeface = Typeface.MONOSPACE
                if (bold) typeface = Typeface.DEFAULT_BOLD
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            } to LinearLayout.LayoutParams(w, LinearLayout.LayoutParams.WRAP_CONTENT, weight)
        fun addRow(cells: List<Pair<View, LinearLayout.LayoutParams>>, bg: Int, h: Int) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(bg); minimumHeight = h }
            cells.forEach { (v, lp) -> row.addView(v, lp) }
            table.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        val head = 0xFF9AA0A8.toInt()
        addRow(listOf(
            cell(tr("IP-ADRESSE", "IP ADDRESS"), dp(150), color = head, bold = true),
            cell(tr("GERÄT", "DEVICE"), 0, 1f, head, bold = true),
            cell(tr("SENDET (IN) – antippen = anzeigen", "SENDS (IN) – tap to show"), 0, 1.6f, head, bold = true),
            cell(tr("GIBT AUS (OUT)", "PUTS OUT (OUT)"), dp(150), color = head, bold = true),
        ), 0xFF2A2F36.toInt(), dp(30))
        for ((n, ip) in ips.withIndex()) {
            val node = snap.nodes.firstOrNull { it.ip == ip }
            val sending = snap.sources.filter { it.ip == ip }.sortedBy { it.universe }
            val own = ip == ownIp || sending.any { it.own }
            val name = node?.let { it.shortName.ifEmpty { it.longName } } ?: if (own) getString(R.string.dev_this) else "–"
            // in: universes this device sends – tap = show in the grid and in Tinotronix
            val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), dp(3), 0, dp(3)) }
            for (src in sending) {
                val k = "${src.ip}/${src.universe}"
                chips.addView(Button(this).apply {
                    text = "U${src.universe} · ${src.packetsPerSecond}/s"; textSize = 13f
                    minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0; setPadding(dp(10), 0, dp(10), 0)
                    Keys.style(this, k == scopeKey)
                    setOnClickListener { setScopeKey(k); monitorUniverseEdit.setText(src.universe.toString()); shownDevices = "" }
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)).apply { marginEnd = dp(4) })
            }
            if (sending.isEmpty()) chips.addView(TextView(this).apply { text = "–"; alpha = 0.5f; setPadding(dp(4), 0, 0, 0) })
            val outs = node?.outputs.orEmpty()
            addRow(listOf(
                cell(ip, dp(150), mono = true),
                cell(name, 0, 1f, if (own) 0xFFF0B53A.toInt() else 0xFFE6E8EB.toInt()),
                (HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) } as View) to LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.6f),
                cell(if (outs.isEmpty()) "–" else outs.joinToString(" ") { "U$it" }, dp(150), color = if (outs.isEmpty()) 0x80E6E8EB.toInt() else 0xFF7FD0FF.toInt()),
            ), if (n % 2 == 0) 0xFF1E2126.toInt() else 0xFF23272D.toInt(), dp(44))
        }
        sourcesList.addView(table, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    /** Sender list: one tappable row per sender and universe; the chosen one feeds Tinotronix. */
    private fun updateSourceRows(sources: List<ArtNetMonitor.Source>) {
        val keys = sources.map { "${it.ip}/${it.universe}" }
        if (keys != shownSourceKeys) {
            shownSourceKeys = keys
            sourcesList.removeAllViews()
            if (sources.isEmpty()) {
                sourcesList.addView(TextView(this).apply { setText(R.string.none_yet) })
            }
            for ((k, src) in keys.zip(sources)) {
                sourcesList.addView(TextView(this).apply {
                    tag = k
                    typeface = Typeface.MONOSPACE
                    textSize = 13f
                    val pad = (6 * resources.displayMetrics.density).toInt()
                    setPadding(pad, pad, pad, pad)
                    if (k == scopeKey) {
                        setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
                        background = GradientDrawable().apply { setColor(0x33FFB300); cornerRadius = pad.toFloat() }
                    }
                    setOnClickListener {
                        setScopeKey(k)
                        monitorUniverseEdit.setText(src.universe.toString())
                    }
                })
            }
        }
        for ((k, src) in keys.zip(sources)) {
            val tv = sourcesList.findViewWithTag<TextView>(k) ?: continue
            val own = if (src.own) " " + getString(R.string.own_suffix) else ""
            val mark = if (k == scopeKey) "▶ " else "  "
            tv.text = "%s%-15s U%-5d %3d/s%s".format(mark, src.ip, src.universe, src.packetsPerSecond, own)
        }
    }

    private fun formatAge(ms: Long): String = when {
        ms < 1000 -> "$ms ms"
        ms < 60_000 -> "${ms / 1000} s"
        else -> "${ms / 60_000} min"
    }

    // --- Settings ------------------------------------------------------------

    // --- What is sending: fader test/hold, indicator in the tab bar ---------------

    /** Fader output: off, test (only while the Fader tab is open; leaving it switches off) or hold. */
    private var faderMode = FADER_OFF
    private val faderHold get() = faderMode == FADER_HOLD

    private fun setFaderHold(on: Boolean) = setFaderMode(if (on) FADER_HOLD else FADER_OFF)

    private fun setFaderMode(m: Int) {
        faderMode = m
        prefs.edit().putBoolean(KEY_FADER_HOLD, m == FADER_HOLD).apply()
        applyFaderMode()
    }

    private fun applyFaderMode() {
        sender.baseEnabled = faderMode == FADER_HOLD || (faderMode == FADER_TEST && currentTab == TAB_FADER)
        val off = findViewById<Button>(R.id.faderModeOff) ?: return
        val test = findViewById<Button>(R.id.faderModeTest)
        val hold = findViewById<Button>(R.id.faderModeHold)
        Keys.style(off, faderMode == FADER_OFF, 0xFFB0B6BE.toInt())
        Keys.style(test, faderMode == FADER_TEST, Keys.PAGE_COLOUR)
        Keys.style(hold, faderMode == FADER_HOLD)
        findViewById<TextView>(R.id.faderModeInfo).setText(when (faderMode) {
            FADER_HOLD -> R.string.fader_info_hold
            FADER_TEST -> R.string.fader_info_test
            else -> R.string.fader_info_off
        })
        updateSendInfo()
    }

    private var lastSendInfo = ""

    /** One line under the tabs: who is on the wire, where to, how fast. */
    private fun updateSendInfo() {
        val tv = findViewById<TextView>(R.id.sendInfo) ?: return
        val txt = if (!sendSwitch.isChecked) getString(R.string.send_status_off) else {
            val parts = ArrayList<String>()
            val s = showEngine.show
            if (s != null && s.fixtures.isNotEmpty()) parts.add("Show (U" + s.universes.joinToString(", U") + ")")
            if (sender.baseEnabled) parts.add(
                if (lamps.isNotEmpty() || bank.any { it > 0 }) "Fader (U${sender.universe})" else getString(R.string.send_fader_empty))
            val where = sender.target?.hostAddress ?: "–"
            getString(R.string.send_status_on, if (parts.isEmpty()) getString(R.string.send_nothing) else parts.joinToString(" + "), where, sender.packetsPerSecond)
        }
        if (txt != lastSendInfo) {
            lastSendInfo = txt
            tv.text = txt
            tv.setTextColor(if (sendSwitch.isChecked) 0xFFFFB300.toInt() else 0xFF888888.toInt())
        }
    }

    // --- Backup / share ----------------------------------------------------------

    private var pendingSave: ByteArray? = null

    private fun faderJson(): String = JSONObject().apply {
        put("universe", universeEdit.text.toString())
        put("layout", FaderGroup.listToJson(faderGroups))
        // every app setting (target IP, tabs, monitor, scope …) so a .tinodmx file brings them along
        put("settings", JSONObject().apply {
            for ((k, v) in prefs.all) if (k != KEY_PRESETS && k != KEY_LAMPS) when (v) {
                is String, is Boolean, is Int, is Long, is Float -> put(k, JSONObject().put("t", v.javaClass.simpleName).put("v", v))
            }
        })
        put("rows", rowsString())
        put("lamps", Lamp.listToJson(lamps))
        put("presets", loadPresetList())
    }.toString()

    /** Adds presets and lamps from a backup (presets with the same name are kept twice, renamed). */
    private fun mergeFader(json: String): String {
        return try {
            val o = JSONObject(json)
            val have = loadPresetList()
            val names = (0 until have.length()).map { have.getJSONObject(it).optString("name") }.toMutableSet()
            var added = 0
            o.optJSONArray("presets")?.let { a ->
                for (i in 0 until a.length()) {
                    val p = a.getJSONObject(i)
                    var n = p.optString("name"); var k = 2
                    while (n in names) { n = "${p.optString("name")} ($k)"; k++ }
                    p.put("name", n); names.add(n); have.put(p); added++
                }
            }
            prefs.edit().putString(KEY_PRESETS, have.toString()).apply()
            var lampsAdded = 0
            o.optJSONArray("lamps")?.let { a ->
                val incoming = Lamp.listFromJson(a.toString())
                for (l in incoming) if (lamps.none { it.address == l.address && it.name == l.name }) { lamps.add(l); lampsAdded++ }
            }
            if (lampsAdded > 0) { saveLamps(); renderLamps(); pushDmx() }
            // settings and fader layout from a TinoDMX show file
            o.optJSONObject("settings")?.let { st ->
                val ed = prefs.edit()
                for (k in st.keys()) {
                    val e = st.optJSONObject(k) ?: continue
                    when (e.optString("t")) {
                        "String" -> ed.putString(k, e.optString("v"))
                        "Boolean" -> ed.putBoolean(k, e.optBoolean("v"))
                        "Integer", "Int" -> ed.putInt(k, e.optInt("v"))
                        "Long" -> ed.putLong(k, e.optLong("v"))
                        "Float" -> ed.putFloat(k, e.optDouble("v").toFloat())
                    }
                }
                ed.apply()
                restoreState()
            }
            o.optJSONArray("layout")?.let { a -> FaderGroup.listFromJson(a.toString())?.let { faderGroups = it; applyFaderLayout() } }
            getString(R.string.backup_fader_merged, added, lampsAdded)
        } catch (e: Exception) { "⚠ fader: ${e.message}" }
    }

    private fun backupName() = "TinoDMX-" + java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date()) + ".zip"

    /** Share via WhatsApp, mail, Drive … */
    private fun shareBackup() {
        showPanel.save()
        val fj = faderJson()
        Thread {
            val bytes = try { Backup.build(this, config, fj) } catch (e: Exception) { null }
            runOnUiThread {
                if (bytes == null) return@runOnUiThread
                val uri = Backup.shareFile(this, bytes, backupName())
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "application/zip"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, backupName())
                    clipData = android.content.ClipData.newRawUri(backupName(), uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(send, getString(R.string.backup_share)))
            }
        }.start()
    }

    /** Show page 💾: the whole show as TinoDMX file (everything) or as QLC+ workspace (patch, groups, scenes). */
    private fun saveShowAs() {
        val opts = arrayOf(
            tr("TinoDMX-Show (.tinodmx) – alles: Patch, Szenen mit Effekten, Bühne, Fader, Einstellungen",
                "TinoDMX show (.tinodmx) – everything: patch, scenes with effects, stage, faders, settings"),
            tr("QLC+ Projekt (.qxw) – Patch, Gruppen, Szenen (Effekte als Standbild)",
                "QLC+ project (.qxw) – patch, groups, scenes (effects as a still)"),
        )
        AlertDialog.Builder(this).setTitle(tr("Show speichern", "Save show")).setItems(opts) { _, w ->
            showPanel.save()
            val stamp = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date())
            val base = (currentShow?.name?.ifBlank { null } ?: "Show").replace(Regex("[^A-Za-z0-9 _.-]"), "")
            if (w == 0) {
                val fj = faderJson()
                Thread {
                    val bytes = try { Backup.build(this, config, fj) } catch (e: Exception) { null }
                    runOnUiThread { saveBytes(bytes, "$base-$stamp.tinodmx", "application/octet-stream") }
                }.start()
            } else {
                val s = currentShow ?: run { Toast.makeText(this, tr("Kein Patch geladen", "No patch loaded"), Toast.LENGTH_SHORT).show(); return@setItems }
                val scenes = showPanel.allScenes()
                Thread {
                    val bytes = try { io.github.dertino.beamcheck.show.Export.qxw(this, s, scenes, showEngine).toByteArray() } catch (e: Exception) { null }
                    runOnUiThread { saveBytes(bytes, "$base-$stamp.qxw", "application/xml") }
                }.start()
            }
        }.show()
    }

    private fun saveBytes(bytes: ByteArray?, name: String, mime: String) {
        pendingSave = bytes ?: run { Toast.makeText(this, tr("Konnte nicht erstellt werden", "Could not be created"), Toast.LENGTH_LONG).show(); return }
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = mime; putExtra(Intent.EXTRA_TITLE, name)
        }
        @Suppress("DEPRECATION")
        startActivityForResult(i, REQ_SAVE)
    }

    /** Stage: chosen lamps become a group in the patch. */
    private fun addPatchGroup(name: String, fx: List<io.github.dertino.beamcheck.show.PatchedFixture>) {
        val s = currentShow ?: return
        val doc = config.readPatch(s.name)
        val members = ArrayList<io.github.dertino.beamcheck.show.GroupMember>()
        for ((ei, e) in doc.entries.withIndex()) {
            val mine = s.fixtures.filter { it.entry == ei }
            val on = mine.filter { it in fx }.map { it.instance + 1 }
            if (on.isEmpty()) continue
            members.add(io.github.dertino.beamcheck.show.GroupMember(e.name, 1, if (on.size == mine.size) emptyList() else on))
        }
        doc.groups.add(io.github.dertino.beamcheck.show.Group(name, members))
        config.writePatch(s.name, doc)
        loadPatch(s.name)
        Toast.makeText(this, tr("Gruppe „$name“ angelegt", "Group “$name” created"), Toast.LENGTH_SHORT).show()
    }

    /** Save into Downloads (or anywhere) with Android's file dialog. */
    private fun saveBackup() {
        showPanel.save()
        val fj = faderJson()
        Thread {
            val bytes = try { Backup.build(this, config, fj) } catch (e: Exception) { null }
            runOnUiThread {
                pendingSave = bytes ?: return@runOnUiThread
                val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/zip"
                    putExtra(Intent.EXTRA_TITLE, backupName())
                }
                @Suppress("DEPRECATION")
                startActivityForResult(i, REQ_SAVE)
            }
        }.start()
    }

    // --- Settings page -------------------------------------------------------------

    private fun buildSettings() {
        val page = findViewById<android.widget.ScrollView>(R.id.settingsPage)
        page.removeAllViews()
        val pad = dp(16)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, pad * 2) }
        page.addView(box)
        fun section(res: Int) = box.addView(TextView(this).apply {
            setText(res); textSize = 13f; setTextColor(0xFFFFB300.toInt()); setPadding(0, pad, 0, dp(4))
        })
        fun hint(res: Int) = box.addView(TextView(this).apply { setText(res); alpha = 0.6f; textSize = 12f; setPadding(0, 0, 0, dp(6)) })
        fun switch(res: Int, value: Boolean, onChange: (Boolean) -> Unit) = box.addView(Switch(this).apply {
            setText(res); isChecked = value; textSize = 15f; setPadding(0, dp(6), 0, dp(2))
            setOnCheckedChangeListener { _, c -> onChange(c); saveState() }
        })
        fun number(res: Int, value: Int, range: IntRange, onChange: (Int) -> Unit) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(TextView(this).apply { setText(res); textSize = 15f }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(EditText(this).apply {
                inputType = InputType.TYPE_CLASS_NUMBER; setText(value.toString()); minWidth = dp(80); gravity = Gravity.END
                addTextChangedListener(watcher { text.toString().toIntOrNull()?.takeIf { it in range }?.let { onChange(it); saveState() } })
            })
            box.addView(row)
        }
        fun button(res: Int, onClick: () -> Unit) = box.addView(Button(this).apply {
            setText(res); textSize = 15f; Keys.style(this)
            setOnClickListener { onClick() }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52)).apply { topMargin = dp(6) })

        // scene grid size
        box.addView(TextView(this).apply {
            text = tr("SZENEN-RASTER", "SCENE GRID"); textSize = 13f; setTextColor(0xFFFFB300.toInt()); setPadding(0, pad, 0, dp(4))
        })
        val gridRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val gridKeys = ArrayList<Button>()
        for ((v, label) in listOf(0 to tr("Auto", "Auto"), 4 to "4 × 4", 5 to "5 × 5", 6 to "6 × 6")) {
            val b = Button(this).apply {
                text = label; textSize = 15f
                setOnClickListener { showPanel.gridSetting = v; gridKeys.forEachIndexed { k, kb -> Keys.style(kb, listOf(0, 4, 5, 6)[k] == v) } }
            }
            Keys.style(b, showPanel.gridSetting == v)
            gridKeys.add(b)
            gridRow.addView(b, LinearLayout.LayoutParams(0, dp(50), 1f).apply { marginEnd = dp(6) })
        }
        box.addView(gridRow)

        // which pages show up as tabs
        box.addView(TextView(this).apply {
            text = tr("TABS", "TABS"); textSize = 13f; setTextColor(0xFFFFB300.toInt()); setPadding(0, pad, 0, dp(4))
        })
        box.addView(TextView(this).apply {
            text = tr("Welche Zusatz-Seiten oben als Tab erscheinen. Ausgeblendete Seiten laufen nicht.",
                "Which extra pages appear as tabs at the top. Hidden pages don't run.")
            alpha = 0.6f; textSize = 12f; setPadding(0, 0, 0, dp(6))
        })
        val tabChoices = listOf(tr("Monitor und Tinotronix", "Monitor and Tinotronix"), tr("Nur Monitor", "Monitor only"),
            tr("Nur Tinotronix", "Tinotronix only"), tr("Keine von beiden", "Neither"))
        val tabKeys = ArrayList<Button>()
        val tabRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for ((i, label) in tabChoices.withIndex()) {
            val b = Button(this).apply {
                text = label; textSize = 15f
                setOnClickListener {
                    extraTabs = i; prefs.edit().putInt(KEY_EXTRA_TABS, i).apply(); applyExtraTabs()
                    tabKeys.forEachIndexed { k, kb -> Keys.style(kb, k == i) }
                }
            }
            Keys.style(b, i == extraTabs)
            tabKeys.add(b)
            tabRow.addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(50)).apply { topMargin = dp(6) })
        }
        box.addView(tabRow)

        section(R.string.set_sec_output)
        box.addView(TextView(this).apply { text = tr("Ziel-IP für die Fader", "Target IP for the faders"); textSize = 15f; setPadding(0, dp(6), 0, 0) })
        box.addView(EditText(this).apply {
            setHint(R.string.target_hint); setText(targetEdit.text); textSize = 16f
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            keyListener = android.text.method.DigitsKeyListener.getInstance("0123456789.")
            addTextChangedListener(watcher { targetEdit.setText(text.toString()); saveState() })
        })
        switch(R.string.set_continuous, sender.continuous) { sender.continuous = it }
        hint(R.string.set_continuous_hint)
        number(R.string.set_maxrate, sender.maxRateHz, 1..44) { sender.maxRateHz = it }
        hint(R.string.set_maxrate_hint)
        number(R.string.set_keepalive, sender.keepAliveMs, 100..4000) { sender.keepAliveMs = it }
        hint(R.string.set_keepalive_hint)
        switch(R.string.set_limited_bc, limitedBroadcast) { limitedBroadcast = it; if (sendSwitch.isChecked) updateTarget() }
        hint(R.string.set_limited_bc_hint)
        switch(R.string.set_autostop, autoStop) { autoStop = it }
        hint(R.string.set_autostop_hint)

        section(R.string.set_sec_fader)
        switch(R.string.set_fader_hold, faderHold) { setFaderHold(it) }
        hint(R.string.set_fader_hold_hint)

        section(R.string.set_sec_monitor)
        switch(R.string.set_showown, monitor.showOwnPackets) { monitor.showOwnPackets = it; if (!it) monitor.clear() }
        switch(R.string.set_background, runInBackground) { runInBackground = it }
        hint(R.string.set_background_hint)

        section(R.string.set_sec_data)
        hint(R.string.set_data_hint)
        button(R.string.backup_share) { shareBackup() }
        button(R.string.backup_save) { saveBackup() }
        button(R.string.backup_import) { pickImport() }

        section(R.string.set_sec_about)
        box.addView(TextView(this).apply {
            text = getString(R.string.about_text, packageManager.getPackageInfo(packageName, 0).versionName)
            textSize = 13f; alpha = 0.8f
        })
        button(R.string.donate) {
            AlertDialog.Builder(this).setTitle(R.string.donate)
                .setItems(arrayOf("Ko-fi", "GitHub Sponsors")) { _, w -> openUrl(if (w == 0) KOFI_URL else DONATE_URL) }
                .show()
        }
        hint(R.string.donate_hint)
        button(R.string.source_code) { openUrl(REPO_URL) }
    }

    private fun openUrl(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Exception) {}
    }

    @Suppress("unused")
    private fun showSettings() {
        val pad = (16 * resources.displayMetrics.density).toInt()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        fun label(res: Int, hint: Boolean = false) = TextView(this).apply {
            setText(res)
            if (hint) { alpha = 0.6f; textSize = 12f } else { setPadding(0, pad / 2, 0, 0) }
        }
        val keepAlive = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(sender.keepAliveMs.toString())
        }
        val maxRate = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(sender.maxRateHz.toString())
        }
        val autoStopSwitch = Switch(this).apply {
            setText(R.string.set_autostop)
            isChecked = autoStop
            setPadding(0, pad / 2, 0, 0)
        }
        val showOwnSwitch = Switch(this).apply {
            setText(R.string.set_showown)
            isChecked = monitor.showOwnPackets
            setPadding(0, pad / 2, 0, 0)
        }
        val continuousSwitch = Switch(this).apply {
            setText(R.string.set_continuous)
            isChecked = sender.continuous
            setPadding(0, pad / 2, 0, 0)
        }
        val limitedSwitch = Switch(this).apply {
            setText(R.string.set_limited_bc)
            isChecked = limitedBroadcast
            setPadding(0, pad / 2, 0, 0)
        }
        box.addView(continuousSwitch); box.addView(label(R.string.set_continuous_hint, true))
        box.addView(label(R.string.set_maxrate)); box.addView(maxRate); box.addView(label(R.string.set_maxrate_hint, true))
        box.addView(label(R.string.set_keepalive)); box.addView(keepAlive); box.addView(label(R.string.set_keepalive_hint, true))
        box.addView(limitedSwitch); box.addView(label(R.string.set_limited_bc_hint, true))
        val backgroundSwitch = Switch(this).apply {
            setText(R.string.set_background)
            isChecked = runInBackground
            setPadding(0, pad / 2, 0, 0)
        }
        box.addView(autoStopSwitch)
        box.addView(showOwnSwitch)
        box.addView(backgroundSwitch)
        box.addView(label(R.string.set_background_hint, true))

        AlertDialog.Builder(this)
            .setTitle(R.string.settings)
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.ok) { _, _ ->
                keepAlive.text.toString().toIntOrNull()?.let { sender.keepAliveMs = it }
                maxRate.text.toString().toIntOrNull()?.let { sender.maxRateHz = it }
                sender.continuous = continuousSwitch.isChecked
                if (limitedBroadcast != limitedSwitch.isChecked) {
                    limitedBroadcast = limitedSwitch.isChecked
                    if (sendSwitch.isChecked) updateTarget()
                }
                autoStop = autoStopSwitch.isChecked
                monitor.showOwnPackets = showOwnSwitch.isChecked
                runInBackground = backgroundSwitch.isChecked
                if (monitor.showOwnPackets.not()) monitor.clear()
                saveState()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // --- Lamps ----------------------------------------------------------------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun renderLamps() {
        lampsContainer.removeAllViews()
        lampSwatches.clear()
        lampDims.clear()
        if (lamps.isEmpty()) {
            lampsContainer.addView(TextView(this).apply {
                setText(R.string.no_lamps); alpha = 0.6f; textSize = 13f
                setPadding(0, dp(4), 0, dp(8))
            })
            return
        }
        for (lamp in lamps) {
            val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(4)) }
            val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            top.addView(CheckBox(this).apply {
                isChecked = lamp.selected
                setOnCheckedChangeListener { _, c -> lamp.selected = c; saveLamps() }
            })
            val swatch = View(this).apply {
                setOnClickListener { pickLampColor(lamp) }
            }
            top.addView(swatch, LinearLayout.LayoutParams(dp(56), dp(36)).apply { marginEnd = dp(10) })
            top.addView(TextView(this).apply {
                text = "${lamp.name}\nDMX ${lamp.address}–${lamp.address + lamp.channelCount - 1} · ${lamp.layout}"
                textSize = 14f
                setOnClickListener { editLamp(lamp) }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            top.addView(Button(this, null, android.R.attr.borderlessButtonStyle).apply {
                text = "✎"
                contentDescription = getString(R.string.lamp_edit)
                setOnClickListener { editLamp(lamp) }
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
            box.addView(top)
            val dimRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            dimRow.addView(TextView(this).apply { setText(R.string.dimmer); minWidth = dp(40) })
            val dimVal = TextView(this).apply { minWidth = dp(40); gravity = Gravity.END; text = lamp.dimmer.toString() }
            val dim = SeekBar(this).apply {
                max = 255; progress = lamp.dimmer
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                        lamp.dimmer = p; dimVal.text = p.toString(); refreshLampSwatches(); pushDmx()
                    }
                    override fun onStartTrackingTouch(sb: SeekBar) {}
                    override fun onStopTrackingTouch(sb: SeekBar) { saveLamps() }
                })
            }
            dimRow.addView(dim, LinearLayout.LayoutParams(0, dp(40), 1f))
            dimRow.addView(dimVal)
            box.addView(dimRow)
            lampsContainer.addView(box)
            lampSwatches.add(swatch)
            lampDims.add(dim)
        }
        refreshLampSwatches()
        styleKeys(lampsContainer)
    }

    private fun refreshLampSwatches() {
        for ((i, v) in lampSwatches.withIndex()) {
            val lamp = lamps.getOrNull(i) ?: continue
            v.background = Keys.swatch(this, lamp.swatch())
        }
    }

    private fun addLamp() {
        val next = lamps.maxOfOrNull { it.address + it.channelCount } ?: 1
        LampDialogs.editLamp(this, null, next.coerceAtMost(512), onSave = { l ->
            lamps.add(l); renderLamps(); pushDmx(); saveLamps()
        }, onDelete = null)
    }

    private fun editLamp(lamp: Lamp) {
        LampDialogs.editLamp(this, lamp, lamp.address, onSave = {
            renderLamps(); pushDmx(); saveLamps()
        }, onDelete = {
            lamps.remove(lamp); renderLamps(); pushDmx(); saveLamps()
        })
    }

    private fun pickLampColor(lamp: Lamp) {
        LampDialogs.pickColor(this, getString(R.string.lamp_color_title, lamp.name), lamp.color()) { c ->
            lamp.setColor(c)
            if (lamp.dimmer == 0 && c.any { it > 0 }) { lamp.dimmer = 255; renderLamps() }
            refreshLampSwatches(); pushDmx(); saveLamps()
        }
    }

    /** One colour for every ticked lamp (or all, if none is ticked). */
    private fun colorForAll() {
        if (lamps.isEmpty()) { addLamp(); return }
        val targets = lamps.filter { it.selected }.ifEmpty { lamps.toList() }
        val backup = targets.map { it.color() to it.dimmer }
        LampDialogs.pickColor(this, getString(R.string.all_lamps_title), targets.first().color(), onCancel = {
            for ((l, b) in targets.zip(backup)) { l.setColor(b.first); l.dimmer = b.second }
            renderLamps(); pushDmx(); saveLamps()
        }) { c ->
            var dimChanged = false
            for (l in targets) {
                l.setColor(c)
                if (l.dimmer == 0 && c.any { it > 0 }) { l.dimmer = 255; dimChanged = true }
            }
            if (dimChanged) renderLamps() else refreshLampSwatches()
            pushDmx(); saveLamps()
        }
    }

    private fun saveLamps() {
        prefs.edit().putString(KEY_LAMPS, Lamp.listToJson(lamps).toString()).apply()
    }

    // --- Presets ---------------------------------------------------------------

    private fun loadPresetList(): JSONArray = try {
        JSONArray(prefs.getString(KEY_PRESETS, "[]"))
    } catch (_: Exception) { JSONArray() }

    private fun currentAsPreset(name: String) = JSONObject().apply {
        put("name", name)
        put("universe", universeEdit.text.toString())
        put("rows", rowsString())
        put("lamps", Lamp.listToJson(lamps))
    }

    private fun applyPreset(o: JSONObject) {
        universeEdit.setText(o.optString("universe", universeEdit.text.toString()))
        applyRows(o.optString("rows", ""))
        lamps.clear()
        lamps.addAll(Lamp.listFromJson(o.optJSONArray("lamps")?.toString()))
        renderLamps()
        pushDmx()
        saveLamps()
        saveState()
    }

    private fun showPresets() {
        val list = loadPresetList()
        val pad = dp(16)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        var dialog: AlertDialog? = null
        if (list.length() == 0) {
            box.addView(TextView(this).apply { setText(R.string.presets_empty); alpha = 0.7f })
        } else {
            box.addView(TextView(this).apply { setText(R.string.preset_hint); alpha = 0.6f; textSize = 12f })
            for (i in 0 until list.length()) {
                val o = list.getJSONObject(i)
                box.addView(TextView(this).apply {
                    text = o.optString("name")
                    textSize = 18f
                    setPadding(0, dp(12), 0, dp(12))
                    setOnClickListener { applyPreset(o); dialog?.dismiss() }
                    setOnLongClickListener {
                        val keep = JSONArray()
                        for (k in 0 until list.length()) if (k != i) keep.put(list.get(k))
                        prefs.edit().putString(KEY_PRESETS, keep.toString()).apply()
                        Toast.makeText(this@MainActivity, R.string.preset_deleted, Toast.LENGTH_SHORT).show()
                        dialog?.dismiss()
                        true
                    }
                })
            }
        }
        dialog = AlertDialog.Builder(this)
            .setTitle(R.string.presets)
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.preset_save) { _, _ -> askPresetName() }
            .setNeutralButton(R.string.backup_share_short) { _, _ -> shareBackup() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun askPresetName() {
        val edit = EditText(this).apply { hint = getString(R.string.preset_name); inputType = InputType.TYPE_CLASS_TEXT }
        AlertDialog.Builder(this)
            .setTitle(R.string.preset_name)
            .setView(LinearLayout(this).apply { setPadding(dp(16), dp(8), dp(16), 0); addView(edit, LinearLayout.LayoutParams(-1, -2)) })
            .setPositiveButton(R.string.ok) { _, _ ->
                val name = edit.text.toString().trim().ifEmpty { "Preset" }
                val list = loadPresetList()
                val out = JSONArray()
                for (k in 0 until list.length()) {
                    val o = list.getJSONObject(k)
                    if (o.optString("name") != name) out.put(o)
                }
                out.put(currentAsPreset(name))
                prefs.edit().putString(KEY_PRESETS, out.toString()).apply()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // --- Fader bank --------------------------------------------------------

    /** Channel values as "ch:value,…" (only the ones above 0) – the format presets and backups always had. */
    private fun rowsString() = (0 until 512).filter { bank[it] > 0 }.joinToString(",") { "${it + 1}:${bank[it]}" }

    private fun applyRows(s: String) {
        bank.fill(0)
        for (entry in s.split(",")) {
            val parts = entry.split(":")
            val ch = parts.getOrNull(0)?.toIntOrNull()?.takeIf { it in 1..512 } ?: continue
            bank[ch - 1] = maxOf(bank[ch - 1], (parts.getOrNull(1)?.toIntOrNull() ?: 0).coerceIn(0, 255))
        }
        if (::faderBank.isInitialized) faderBank.invalidate()
    }

    /** The fader layout: groups of faders (a fixture, or free channels). */
    private var faderGroups: MutableList<FaderGroup> = ArrayList()
    private var undoGroups: List<FaderGroup>? = null
    private var undoValues: IntArray? = null

    private fun setupFaderBank() {
        faderBank = findViewById(R.id.faderBank)
        faderBank.values = bank
        faderBank.onChange = { _, _ -> pushDmx(); updateSendInfo() }
        faderBank.onFlash = { pushDmx() }
        faderBank.onGroupTap = { groupMenu(it) }
        faderBank.onStripTap = { g, ch -> stripMenu(g, ch) }
        findViewById<Button>(R.id.faderAddFixture).setOnClickListener { addFixtureFaders() }
        findViewById<Button>(R.id.faderAddChannels).setOnClickListener { addChannelFaders() }
        findViewById<Button>(R.id.faderClear).setOnClickListener { clearOrUndo() }
        faderGroups = FaderGroup.listFromJson(prefs.getString(KEY_FADER_LAYOUT, null))
            ?: mutableListOf(FaderGroup(tr("Kanäle 1–16", "Channels 1–16"), (1..16).toMutableList(), MutableList(16) { "" }))
        applyFaderLayout(save = false)
    }

    private fun applyFaderLayout(save: Boolean = true) {
        faderBank.groups = faderGroups
        if (save) prefs.edit().putString(KEY_FADER_LAYOUT, FaderGroup.listToJson(faderGroups).toString()).apply()
    }

    /** Clear: no faders, all at 0. Pressed again within 6 s = undo. */
    private fun clearOrUndo() {
        val btn = findViewById<Button>(R.id.faderClear)
        val g = undoGroups; val v = undoValues
        if (g != null && v != null) {
            faderGroups = g.toMutableList(); v.copyInto(bank)
            undoGroups = null; undoValues = null
            btn.setText(R.string.fader_clear)
        } else {
            undoGroups = faderGroups.toList(); undoValues = bank.copyOf()
            faderGroups = ArrayList(); bank.fill(0)
            btn.setText(R.string.fader_undo)
            btn.postDelayed({ undoGroups = null; undoValues = null; btn.setText(R.string.fader_clear) }, 6000)
        }
        applyFaderLayout()
        pushDmx(); updateSendInfo()
    }

    private fun nextFreeChannel(): Int = (faderGroups.flatMap { it.channels }.maxOrNull() ?: 0) + 1

    /** + Channels: a run of free faders, from channel … how many. */
    private fun addChannelFaders() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        fun field(label: String, value: Int) = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER; setText(value.toString()); selectAll()
            box.addView(TextView(this@MainActivity).apply { text = label; alpha = 0.7f })
            box.addView(this)
        }
        val from = field(tr("Ab Kanal", "From channel"), nextFreeChannel().coerceAtMost(512))
        val count = field(tr("Anzahl", "How many"), 8)
        AlertDialog.Builder(this).setTitle(R.string.fader_add_channels).setView(box)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val a = from.text.toString().toIntOrNull()?.coerceIn(1, 512) ?: return@setPositiveButton
                val n = (count.text.toString().toIntOrNull() ?: 8).coerceIn(1, 512 - a + 1)
                val chans = (a until a + n).toMutableList()
                faderGroups.add(FaderGroup(tr("Kanäle", "Channels") + " $a–${a + n - 1}", chans, MutableList(n) { "" }))
                applyFaderLayout(); scrollFadersToEnd()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    /** + Fixture: one from the patch (its address), or any type from the library at an address you give. */
    private fun addFixtureFaders() {
        val fx = currentShow?.fixtures.orEmpty()
        val items = fx.map { "${it.name}  ·  U${it.universe} · DMX ${it.address}–${it.address + it.channels.size - 1}" } +
            tr("Anderes Gerät aus der Bibliothek …", "Other fixture from the library …")
        AlertDialog.Builder(this).setTitle(R.string.fader_add_fixture)
            .setItems(items.toTypedArray()) { _, w ->
                if (w < fx.size) {
                    val f = fx[w]
                    if (f.universe != parseUniverse(universeEdit)) {
                        universeEdit.setText(f.universe.toString())
                        Toast.makeText(this, tr("Fader-Universum auf ${f.universe} gestellt", "Fader universe set to ${f.universe}"), Toast.LENGTH_SHORT).show()
                    }
                    addFixtureGroup(f.name, f.address, f.channels)
                } else {
                    patchPanel.pickFixture(tr("Gerät für die Fader", "Fixture for the faders")) { _, type -> pickModeAndAddress(type) }
                }
            }.show()
    }

    private fun pickModeAndAddress(type: io.github.dertino.beamcheck.show.FixtureType) {
        fun ask(mode: io.github.dertino.beamcheck.show.FixtureMode) {
            val e = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(nextFreeChannel().coerceAtMost(512).toString()); selectAll() }
            AlertDialog.Builder(this).setTitle(tr("Startadresse", "Start address") + " · ${mode.channels.size} ch").setView(e)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    val a = e.text.toString().toIntOrNull()?.coerceIn(1, 512) ?: return@setPositiveButton
                    addFixtureGroup(type.name, a, mode.channels)
                }.setNegativeButton(android.R.string.cancel, null).show()
        }
        if (type.modes.size <= 1) type.modes.firstOrNull()?.let { ask(it) }
        else AlertDialog.Builder(this).setTitle(tr("Modus", "Mode"))
            .setItems(type.modes.map { "${it.name} (${it.channels.size} ch)" }.toTypedArray()) { _, w -> ask(type.modes[w]) }.show()
    }

    private fun addFixtureGroup(name: String, address: Int, chans: List<io.github.dertino.beamcheck.show.FixtureChannel>) {
        val idx = chans.indices.filter { address + it in 1..512 }
        faderGroups.add(FaderGroup(name, idx.map { address + it }.toMutableList(),
            idx.map { chans[it].label.ifBlank { chans[it].kind.label() } }.toMutableList()))
        applyFaderLayout(); scrollFadersToEnd()
    }

    private fun scrollFadersToEnd() {
        val sv = findViewById<HorizontalScrollView>(R.id.faderScroll)
        sv.post { sv.fullScroll(View.FOCUS_RIGHT) }
    }

    /** Tap on a group bar: rename, move, all to 0, remove. */
    private fun groupMenu(gi: Int) {
        val g = faderGroups.getOrNull(gi) ?: return
        val opts = arrayOf(tr("Umbenennen", "Rename"), tr("Nach links", "Move left"), tr("Nach rechts", "Move right"),
            tr("Alle auf 0", "All to 0"), tr("Gruppe entfernen", "Remove group"))
        AlertDialog.Builder(this).setTitle(g.name).setItems(opts) { _, w ->
            when (w) {
                0 -> {
                    val e = EditText(this).apply { setText(g.name); selectAll() }
                    AlertDialog.Builder(this).setTitle(opts[0]).setView(e)
                        .setPositiveButton(android.R.string.ok) { _, _ -> g.name = e.text.toString().trim().ifEmpty { g.name }; applyFaderLayout(); faderBank.invalidate() }
                        .setNegativeButton(android.R.string.cancel, null).show()
                }
                1 -> if (gi > 0) { faderGroups.add(gi - 1, faderGroups.removeAt(gi)); applyFaderLayout() }
                2 -> if (gi < faderGroups.size - 1) { faderGroups.add(gi + 1, faderGroups.removeAt(gi)); applyFaderLayout() }
                3 -> { g.channels.forEach { bank[it - 1] = 0 }; faderBank.invalidate(); pushDmx() }
                4 -> { g.channels.forEach { ch -> if (faderGroups.none { it !== g && ch in it.channels }) bank[ch - 1] = 0 }
                    faderGroups.removeAt(gi); applyFaderLayout(); pushDmx() }
            }
        }.show()
    }

    /** Tap on a fader's number: name it or remove just this fader. */
    private fun stripMenu(gi: Int, ch: Int) {
        val g = faderGroups.getOrNull(gi) ?: return
        val k = g.channels.indexOf(ch).takeIf { it >= 0 } ?: return
        AlertDialog.Builder(this).setTitle(tr("Kanal", "Channel") + " $ch")
            .setItems(arrayOf(tr("Beschriften", "Label"), tr("Fader entfernen", "Remove fader"))) { _, w ->
                if (w == 0) {
                    val e = EditText(this).apply { setText(g.labels.getOrNull(k).orEmpty()); hint = "Red, Dimmer, Pan …" }
                    AlertDialog.Builder(this).setTitle(tr("Beschriften", "Label")).setView(e)
                        .setPositiveButton(android.R.string.ok) { _, _ -> g.labels[k] = e.text.toString().trim(); applyFaderLayout() }
                        .setNegativeButton(android.R.string.cancel, null).show()
                } else {
                    g.channels.removeAt(k); g.labels.removeAt(k)
                    if (faderGroups.none { ch in it.channels }) bank[ch - 1] = 0
                    if (g.channels.isEmpty()) faderGroups.removeAt(gi)
                    applyFaderLayout(); pushDmx()
                }
            }.show()
    }

    /** What the patch has on each channel of the fader universe, for faders without their own label. */
    private fun updateBankLabels() {
        if (!::faderBank.isInitialized) return
        val labels = arrayOfNulls<String>(513)
        val u = parseUniverse(universeEdit)
        currentShow?.fixtures?.filter { it.universe == u }?.forEach { f ->
            for ((i, ch) in f.channels.withIndex()) {
                val a = f.address + i
                if (a in 1..512) labels[a] = f.name + "\n" + ch.label.ifBlank { ch.kind.label() }
            }
        }
        faderBank.patchLabels = labels
    }

    // --- Persistence -------------------------------------------------------

    private fun saveState() {
        prefs.edit()
            .putString(KEY_UNIVERSE, universeEdit.text.toString())
            .putString(KEY_TARGET, targetEdit.text.toString())
            .putString(KEY_ROWS, rowsString())
            .putString(KEY_MON_UNIVERSE, monitorUniverseEdit.text.toString())
            .putInt(KEY_KEEPALIVE, sender.keepAliveMs)
            .putInt(KEY_MAXRATE, sender.maxRateHz)
            .putBoolean(KEY_CONTINUOUS, sender.continuous)
            .putBoolean(KEY_LIMITED_BC, limitedBroadcast)
            .putBoolean(KEY_AUTOSTOP, autoStop)
            .putBoolean(KEY_SHOWOWN, monitor.showOwnPackets)
            .putBoolean(KEY_BACKGROUND, runInBackground)
            .putString(KEY_LAMPS, Lamp.listToJson(lamps).toString())
            .apply()
    }

    private fun restoreState() {
        universeEdit.setText(prefs.getString(KEY_UNIVERSE, "0"))
        targetEdit.setText(prefs.getString(KEY_TARGET, ""))
        monitorUniverseEdit.setText(prefs.getString(KEY_MON_UNIVERSE, "0"))
        sender.keepAliveMs = prefs.getInt(KEY_KEEPALIVE, ArtNetSender.DEFAULT_KEEP_ALIVE_MS)
        sender.maxRateHz = prefs.getInt(KEY_MAXRATE, ArtNetSender.DEFAULT_MAX_RATE_HZ)
        sender.continuous = prefs.getBoolean(KEY_CONTINUOUS, true)
        limitedBroadcast = prefs.getBoolean(KEY_LIMITED_BC, true)
        autoStop = prefs.getBoolean(KEY_AUTOSTOP, true)
        monitor.showOwnPackets = prefs.getBoolean(KEY_SHOWOWN, true)
        runInBackground = prefs.getBoolean(KEY_BACKGROUND, true)
        faderMode = if (prefs.getBoolean(KEY_FADER_HOLD, false)) FADER_HOLD else FADER_OFF
        lamps.addAll(Lamp.listFromJson(prefs.getString(KEY_LAMPS, null)))
        renderLamps()
        scopeKey = prefs.getString(KEY_SCOPE_SRC, null)
        scopeView.sourceKey = scopeKey

        applyRows(prefs.getString(KEY_ROWS, "").orEmpty())
        sender.universe = parseUniverse(universeEdit)
        monitor.watchedUniverse = parseUniverse(monitorUniverseEdit)
        pushDmx()

        val fmt = prefs.getInt(KEY_FORMAT, 0).coerceIn(0, DmxGridView.Format.values().size - 1)
        setFormat(DmxGridView.Format.values()[fmt])
        // older versions stored only "monitor tab yes/no"
        val tab = if (prefs.contains(KEY_TAB)) prefs.getInt(KEY_TAB, TAB_SHOW) else TAB_SHOW
        extraTabs = prefs.getInt(KEY_EXTRA_TABS, 0).coerceIn(0, 3)
        styleKeys(faderPage); styleKeys(monitorPage)
        showTab(if (tab == TAB_PADS || tab == TAB_SETTINGS) TAB_SHOW else tab.coerceIn(TAB_FADER, TAB_PATCH))
        applyExtraTabs()
        applyFaderMode()
    }

    private fun watcher(onChange: () -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) = onChange()
    }

    companion object {
        private const val REFRESH_MS = 100L
        private const val KEY_UNIVERSE = "universe"
        private const val KEY_TARGET = "target"
        private const val KEY_ROWS = "rows"
        private const val KEY_MON_UNIVERSE = "monitor_universe"
        private const val KEY_KEEPALIVE = "keepalive_ms"
        private const val KEY_MAXRATE = "max_rate_hz"
        private const val KEY_CONTINUOUS = "send_continuous"
        private const val KEY_LIMITED_BC = "limited_broadcast"
        private const val KEY_AUTOSTOP = "auto_stop"
        private const val KEY_SHOWOWN = "show_own"
        private const val KEY_FORMAT = "format"
        private const val KEY_MONITOR_TAB = "monitor_tab"
        private const val KEY_TAB = "tab"
        private const val KEY_BACKGROUND = "run_in_background"
        private const val KEY_LAMPS = "lamps"
        private const val KEY_PRESETS = "presets"
        private const val KEY_SCOPE_SRC = "scope_source"
        private const val TAB_FADER = 0
        private const val TAB_MONITOR = 1
        private const val TAB_SCOPE = 2
        private const val TAB_PADS = 3   // removed; old saved tab → Show
        private const val TAB_SHOW = 4
        private const val TAB_SETTINGS = 6
        private const val REQ_SAVE = 42
        private const val KEY_FADER_HOLD = "fader_hold"
        const val DONATE_URL = "https://github.com/sponsors/Der-Tino"
        const val KOFI_URL = "https://ko-fi.com/dertino"
        const val REPO_URL = "https://github.com/Der-Tino/TinoDMX"
        private const val STALE_MS = 3000L
        private const val KEY_COLUMNS = "monitor_columns"
        private const val KEY_EXTRA_TABS = "extra_tabs"
        private const val KEY_FADER_LAYOUT = "fader_layout"
        private const val FADER_OFF = 0
        private const val FADER_TEST = 1
        private const val FADER_HOLD = 2
        private val TAB_IDS = setOf(R.id.tabShow, R.id.tabPatch, R.id.tabFader, R.id.tabMonitor, R.id.tabScope)
        private const val TAB_PATCH = 5
        private const val KEY_PATCH = "show_patch"
        private const val REQ_IMPORT = 41
    }
}
