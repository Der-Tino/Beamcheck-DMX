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
import io.github.dertino.beamcheck.show.ConfigStore
import io.github.dertino.beamcheck.show.Importer
import io.github.dertino.beamcheck.show.LoadedShow
import io.github.dertino.beamcheck.show.PatchPanel
import io.github.dertino.beamcheck.show.ShowEngine
import io.github.dertino.beamcheck.show.ShowPanel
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
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.ToggleButton
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : Activity() {

    private class ChannelRow(
        val view: View,
        val channelEdit: EditText,
        val seek: SeekBar,
        val valueText: TextView,
    ) {
        fun channel(): Int? = channelEdit.text.toString().toIntOrNull()?.takeIf { it in 1..512 }
    }

    private val sender = ArtNetSender()
    private val monitor = ArtNetMonitor()
    private val rows = mutableListOf<ChannelRow>()
    private val ui = Handler(Looper.getMainLooper())

    // Fader page
    private lateinit var faderPage: View
    private lateinit var rowsContainer: LinearLayout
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
    private lateinit var nodesText: TextView
    private lateinit var dmxGrid: DmxGridView
    private lateinit var formatButtons: List<Button>

    private lateinit var tabFader: Button
    private lateinit var tabMonitor: Button
    private lateinit var tabScope: Button
    private lateinit var tabPads: Button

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
        rowsContainer = findViewById(R.id.rowsContainer)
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
        nodesText = findViewById(R.id.nodesText)
        dmxGrid = findViewById(R.id.dmxGrid)
        formatButtons = listOf(findViewById(R.id.formatDec), findViewById(R.id.formatHex), findViewById(R.id.formatPercent))

        tabFader = findViewById(R.id.tabFader)
        tabMonitor = findViewById(R.id.tabMonitor)
        tabScope = findViewById(R.id.tabScope)
        tabPads = findViewById(R.id.tabPads)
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
        tabPads.setOnClickListener { showTab(TAB_PADS) }
        // the Pads page is superseded by the Show page
        tabPads.visibility = View.GONE
        setupShow()
        findViewById<Button>(R.id.settingsButton).setOnClickListener { showSettings() }

        // --- fader page ---
        universeEdit.addTextChangedListener(watcher { sender.universe = parseUniverse(universeEdit) })
        targetEdit.addTextChangedListener(watcher { updateTarget() })
        sendSwitch.setOnCheckedChangeListener { _, on ->
            if (::padsSendSwitch.isInitialized && padsSendSwitch.isChecked != on) padsSendSwitch.isChecked = on
            if (on) startSending() else stopSending()
            updatePadsHint()
            if (::showPanel.isInitialized) showPanel.updateOutput()
        }
        findViewById<Button>(R.id.addButton).setOnClickListener {
            addRow(nextChannel(), 0)
            pushDmx()
        }
        findViewById<Button>(R.id.blackoutButton).setOnClickListener {
            rows.forEach { it.seek.progress = 0 }
            lamps.forEach { it.dimmer = 0 }
            lampDims.forEach { it.progress = 0 }
            padActive.fill(false)
            padGrid.invalidate()
            refreshLampSwatches()
            pushDmx()
        }
        findViewById<Button>(R.id.addLampButton).setOnClickListener { addLamp() }
        findViewById<Button>(R.id.allColorButton).setOnClickListener { colorForAll() }
        findViewById<Button>(R.id.presetsButton).setOnClickListener { showPresets() }

        setupPads()

        // --- monitor page ---
        monitorUniverseEdit.addTextChangedListener(watcher { monitor.watchedUniverse = parseUniverse(monitorUniverseEdit) })
        listenSwitch.setOnCheckedChangeListener { _, on -> if (on) startListening() else stopListening() }
        findViewById<Button>(R.id.pollButton).setOnClickListener { pollNodes() }
        DmxGridView.Format.values().forEachIndexed { i, f ->
            formatButtons[i].setOnClickListener { setFormat(f) }
        }

        restoreState()
    }

    override fun onStart() {
        super.onStart()
        // coming back to the monitor or the scope: listen again
        if ((currentTab == TAB_MONITOR || currentTab == TAB_SCOPE) && !listenSwitch.isChecked) listenSwitch.isChecked = true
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
        if (strobeHeld || blinderHeld || pads.indices.any { padActive[it] && pads[it].mode == Pad.MODE_FLASH }) {
            strobeHeld = false; blinderHeld = false; ui.removeCallbacks(strobeTick); strobePhase = true
            for (k in pads.indices) if (pads[k].mode == Pad.MODE_FLASH) padActive[k] = false
            padGrid.invalidate()
            pushDmx()
        }
        // In the background the monitor only keeps running if the user asked for it
        // (then Tinotronix MEMORY keeps collecting).
        if (!runInBackground) listenSwitch.isChecked = false
    }

    override fun onDestroy() {
        sender.stop()
        monitor.stop()
        releaseMulticastLock()
        super.onDestroy()
    }

    // --- Show + Patch (TinoDMX) ---------------------------------------------------

    private val showEngine = ShowEngine()
    private lateinit var config: ConfigStore
    private lateinit var showPanel: ShowPanel
    private lateinit var patchPanel: PatchPanel

    private fun setupShow() {
        config = ConfigStore(this)
        showPanel = ShowPanel(this, showEngine, setSending = { on -> sendSwitch.isChecked = on }, isSending = { sendSwitch.isChecked })
        patchPanel = PatchPanel(this, config, onChanged = { loadPatch(it) }, requestImport = { pickImport() })
        findViewById<android.widget.FrameLayout>(R.id.showPage).addView(showPanel.root)
        findViewById<android.widget.FrameLayout>(R.id.patchPage).addView(patchPanel.root)
        findViewById<View>(R.id.tabShow).setOnClickListener { showTab(TAB_SHOW) }
        findViewById<View>(R.id.tabPatch).setOnClickListener { showTab(TAB_PATCH) }
        sender.provider = { showEngine.render() }
        loadPatch(prefs.getString(KEY_PATCH, "") ?: "")
        // after onCreate has set everything up
        ui.post { handleIncoming(intent) }
    }

    /** Loads a patch in the background (the library may need unpacking first). */
    private fun loadPatch(name: String) {
        prefs.edit().putString(KEY_PATCH, name).apply()
        Thread {
            val s: LoadedShow? = try { config.load(name) } catch (e: Exception) { null }
            runOnUiThread {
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
            for (u in uris) {
                try {
                    val r = importer.import(u)
                    lines.addAll(r.lines)
                    r.patch?.let { patch = it }
                } catch (e: Exception) {
                    lines.add("⚠ " + (e.message ?: e.toString()))
                }
            }
            runOnUiThread {
                AlertDialog.Builder(this).setTitle(getString(R.string.import_done))
                    .setMessage(lines.joinToString("\n"))
                    .setPositiveButton(android.R.string.ok, null).show()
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

    private fun showTab(tab: Int) {
        if (tab != currentTab && currentTab != TAB_SCOPE) previousTab = currentTab
        currentTab = tab
        // the scope gets the whole screen: no tab bar (EXIT or the back gesture lead out)
        val bar = if (tab == TAB_SCOPE) View.GONE else View.VISIBLE
        findViewById<View>(R.id.tabBar).visibility = bar
        findViewById<View>(R.id.tabDivider).visibility = bar
        faderPage.visibility = if (tab == TAB_FADER) View.VISIBLE else View.GONE
        monitorPage.visibility = if (tab == TAB_MONITOR) View.VISIBLE else View.GONE
        scopePage.visibility = if (tab == TAB_SCOPE) View.VISIBLE else View.GONE
        padsPage.visibility = if (tab == TAB_PADS) View.VISIBLE else View.GONE
        findViewById<View>(R.id.showPage).visibility = if (tab == TAB_SHOW) View.VISIBLE else View.GONE
        findViewById<View>(R.id.patchPage).visibility = if (tab == TAB_PATCH) View.VISIBLE else View.GONE
        findViewById<View>(R.id.tabShow).alpha = if (tab == TAB_SHOW) 1f else 0.5f
        findViewById<View>(R.id.tabPatch).alpha = if (tab == TAB_PATCH) 1f else 0.5f
        tabPads.alpha = if (tab == TAB_PADS) 1f else 0.5f
        tabFader.alpha = if (tab == TAB_FADER) 1f else 0.5f
        tabMonitor.alpha = if (tab == TAB_MONITOR) 1f else 0.5f
        tabScope.alpha = if (tab == TAB_SCOPE) 1f else 0.5f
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
    }

    // --- Tinotronix source ----------------------------------------------------

    private fun setScopeKey(key: String?) {
        scopeKey = key
        scopeView.sourceKey = key
        prefs.edit().putString(KEY_SCOPE_SRC, key).apply()
        shownSourceKeys = emptyList() // re-highlight the sender list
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
            return false
        }
        sender.network = local?.network
        sender.target = target
        targetText.text = getString(R.string.target_info, target.hostAddress, local?.name ?: "–")
        return true
    }

    private fun parseUniverse(edit: EditText): Int =
        edit.text.toString().toIntOrNull()?.coerceIn(0, ArtNetSender.MAX_UNIVERSE) ?: 0

    /** Builds the 512-byte frame from all rows. Same channel twice: highest value wins. */
    private fun pushDmx() {
        val frame = ByteArray(ArtNetSender.DMX_CHANNELS)
        for (row in rows) {
            val ch = row.channel() ?: continue
            val value = row.seek.progress
            if (value > (frame[ch - 1].toInt() and 0xFF)) frame[ch - 1] = value.toByte()
        }
        // lamps: own colour, active pads and blinder mix highest-takes-precedence; master scales them,
        // the blinder ignores it. Strobe: lamps with an S channel strobe themselves, the others are blinked here.
        val strobeVal = if (strobeHeld) 10 + (strobeRate - 1) * 245 / 19 else 0
        val dark = strobeHeld && !strobePhase
        for (lamp in lamps) {
            // lamps left out of the strobe neither blink nor get an S value
            val sv = if (lamp.strobe && lamp.ownStrobe()) strobeVal else 0
            if (dark && lamp.strobe && !lamp.ownStrobe()) continue
            lamp.copy(dimmer = lamp.dimmer * master / 255).writeInto(frame, sv)
            for ((i, pad) in pads.withIndex()) {
                val on = padActive[i] || i == previewPad
                if (!on || !pad.used || lamp.address !in pad.lamps) continue
                val src = if (i == previewPad) previewCopy ?: pad else pad
                lamp.copy(dimmer = src.dimmer * master / 255).also { it.setColor(src.color) }.writeInto(frame, sv)
            }
            if (blinderHeld && lamp.blinder) lamp.writeBlinder(frame, sv)
        }
        sender.setDmx(frame)
    }

    // --- Pads, master, strobe, blinder --------------------------------------

    private lateinit var padsPage: View
    private lateinit var padGrid: PadGridView
    private lateinit var padsSendSwitch: Switch
    private lateinit var padsEdit: ToggleButton
    private lateinit var padsHint: TextView
    private val pads = mutableListOf<Pad>()
    private val padActive = BooleanArray(Pad.COUNT)
    private var previewPad = -1
    private var previewCopy: Pad? = null
    private var master = 255
    private var strobeRate = 8
    private var strobeHeld = false
    private var strobePhase = true
    private var blinderHeld = false

    private val strobeTick = object : Runnable {
        override fun run() {
            if (!strobeHeld) return
            strobePhase = !strobePhase
            pushDmx()
            ui.postDelayed(this, (500L / strobeRate).coerceAtLeast(20L))
        }
    }

    private fun setupPads() {
        padsPage = findViewById(R.id.padsPage)
        padGrid = findViewById(R.id.padGrid)
        padsSendSwitch = findViewById(R.id.padsSendSwitch)
        padsEdit = findViewById(R.id.padsEdit)
        padsHint = findViewById(R.id.padsHint)

        pads.clear()
        pads.addAll(Pad.listFromJson(prefs.getString(KEY_PADS, null)))
        padGrid.pads = pads
        padGrid.active = padActive
        padGrid.onPress = { i -> onPadPress(i) }
        padGrid.onRelease = { i -> onPadRelease(i) }

        padsSendSwitch.setOnCheckedChangeListener { _, on -> if (sendSwitch.isChecked != on) sendSwitch.isChecked = on }
        padsEdit.setOnCheckedChangeListener { _, on ->
            padGrid.editMode = on
            padGrid.invalidate()
            updatePadsHint()
        }
        findViewById<Button>(R.id.padsAllOff).setOnClickListener {
            padActive.fill(false); padGrid.invalidate(); pushDmx()
        }

        master = prefs.getInt(KEY_MASTER, 255).coerceIn(0, 255)
        val masterValue = findViewById<TextView>(R.id.masterValue)
        findViewById<SeekBar>(R.id.masterBar).apply {
            progress = master
            masterValue.text = "${master * 100 / 255} %"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    master = p; masterValue.text = "${p * 100 / 255} %"; pushDmx()
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) { prefs.edit().putInt(KEY_MASTER, master).apply() }
            })
        }

        strobeRate = prefs.getInt(KEY_STROBE_RATE, 8).coerceIn(1, 20)
        val rateValue = findViewById<TextView>(R.id.strobeRateValue)
        findViewById<SeekBar>(R.id.strobeRateBar).apply {
            progress = strobeRate - 1
            rateValue.text = getString(R.string.hz, strobeRate)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    strobeRate = p + 1; rateValue.text = getString(R.string.hz, strobeRate)
                    if (strobeHeld) pushDmx()
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) { prefs.edit().putInt(KEY_STROBE_RATE, strobeRate).apply() }
            })
        }

        holdButton(findViewById(R.id.strobeButton), 0xFFE0E0E0.toInt(), onProgram = { programStrobe() }) { down ->
            strobeHeld = down
            ui.removeCallbacks(strobeTick)
            strobePhase = true
            if (down) ui.postDelayed(strobeTick, (500L / strobeRate).coerceAtLeast(20L))
            pushDmx()
        }
        holdButton(findViewById(R.id.blinderButton), 0xFFFFF4D6.toInt(), onProgram = { programBlinder() }) { down ->
            blinderHeld = down
            pushDmx()
        }
        updatePadsHint()
    }

    /** A button that is "on" only while a finger rests on it. */
    @Suppress("ClickableViewAccessibility")
    private fun holdButton(b: Button, litColor: Int, onProgram: () -> Unit, onChange: (Boolean) -> Unit) {
        val idle = GradientDrawable().apply { setColor(0xFF262626.toInt()); cornerRadius = dp(10).toFloat(); setStroke(dp(1), 0xFF555555.toInt()) }
        val lit = GradientDrawable().apply { setColor(litColor); cornerRadius = dp(10).toFloat() }
        b.background = idle
        b.setTextColor(0xFFFFFFFF.toInt())
        b.setOnTouchListener { v, e ->
            // in program mode a tap sets up which lamps and channels the button uses
            if (padsEdit.isChecked) {
                if (e.actionMasked == MotionEvent.ACTION_UP) onProgram()
                return@setOnTouchListener true
            }
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    b.background = lit; b.setTextColor(0xFF000000.toInt())
                    v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                    onChange(true)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    b.background = idle; b.setTextColor(0xFFFFFFFF.toInt())
                    onChange(false)
                }
            }
            true
        }
    }

    private fun lampDialog(title: Int, build: (LinearLayout) -> Unit, onSave: () -> Unit) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), 0) }
        if (lamps.isEmpty()) box.addView(TextView(this).apply { setText(R.string.pad_no_lamps); alpha = 0.7f })
        else build(box)
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.save) { _, _ -> onSave(); saveLamps(); pushDmx() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun lampHeader(box: LinearLayout, lamp: Lamp, checked: Boolean, onCheck: (Boolean) -> Unit): CheckBox =
        CheckBox(this).apply {
            text = "${lamp.name}  ·  DMX ${lamp.address}  ·  ${lamp.layout}"
            isChecked = checked
            setPadding(0, dp(8), 0, dp(8))
            setOnCheckedChangeListener { _, c -> onCheck(c) }
        }.also { box.addView(it) }

    /** BLINDER: which lamps, and which of their colour channels go to full. */
    private fun programBlinder() {
        val use = lamps.map { it.blinder }.toMutableList()
        val chans = lamps.map { StringBuilder(it.blinderChannels()) }
        lampDialog(R.string.blinder_setup, build = { box ->
            box.addView(TextView(this).apply { setText(R.string.blinder_setup_hint); alpha = 0.6f; textSize = 12f })
            for ((i, lamp) in lamps.withIndex()) {
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(32), 0, 0, dp(6)) }
                lampHeader(box, lamp, use[i]) { c -> use[i] = c; row.alpha = if (c) 1f else 0.35f }
                row.alpha = if (use[i]) 1f else 0.35f
                val cc = lamp.colourChannels()
                if (cc.isEmpty()) row.addView(TextView(this).apply { setText(R.string.blinder_no_colour); alpha = 0.7f })
                for (c in cc) row.addView(ToggleButton(this).apply {
                    textOn = channelName(c); textOff = channelName(c)
                    isChecked = chans[i].contains(c)
                    minWidth = 0; minimumWidth = dp(44)
                    setOnCheckedChangeListener { _, on ->
                        if (on) { if (!chans[i].contains(c)) chans[i].append(c) }
                        else chans[i].deleteCharAt(chans[i].indexOf(c.toString()))
                    }
                })
                box.addView(row)
            }
        }) {
            for ((i, lamp) in lamps.withIndex()) {
                lamp.blinder = use[i]
                val picked = "RGBWAU".filter { chans[i].contains(it) }
                // nothing picked = full white default; keep that explicit default empty
                lamp.blinderCh = if (picked == "RGBW".filter { lamp.layout.contains(it) }) "" else picked
                if (picked.isEmpty() && lamp.colourChannels().isNotEmpty()) lamp.blinder = false
            }
        }
    }

    /** STROBE: which lamps strobe, and whether they use their own S channel or are blinked by the app. */
    private fun programStrobe() {
        val use = lamps.map { it.strobe }.toMutableList()
        val blink = lamps.map { it.strobeBlink }.toMutableList()
        lampDialog(R.string.strobe_setup, build = { box ->
            box.addView(TextView(this).apply { setText(R.string.strobe_setup_hint); alpha = 0.6f; textSize = 12f })
            for ((i, lamp) in lamps.withIndex()) {
                val sub = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(32), 0, 0, dp(6)) }
                lampHeader(box, lamp, use[i]) { c -> use[i] = c; sub.alpha = if (c) 1f else 0.35f }
                sub.alpha = if (use[i]) 1f else 0.35f
                if (lamp.layout.contains('S')) {
                    val ids = intArrayOf(View.generateViewId(), View.generateViewId())
                    val g = RadioGroup(this)
                    g.addView(RadioButton(this).apply { id = ids[0]; setText(R.string.strobe_own) })
                    g.addView(RadioButton(this).apply { id = ids[1]; setText(R.string.strobe_blink) })
                    g.check(if (blink[i]) ids[1] else ids[0])
                    g.setOnCheckedChangeListener { _, id -> blink[i] = id == ids[1] }
                    sub.addView(g)
                } else {
                    sub.addView(TextView(this).apply { setText(R.string.strobe_blink_only); alpha = 0.7f; textSize = 13f })
                }
                box.addView(sub)
            }
        }) {
            for ((i, lamp) in lamps.withIndex()) { lamp.strobe = use[i]; lamp.strobeBlink = blink[i] }
        }
    }

    private fun channelName(c: Char) = when (c) {
        'R' -> "R"; 'G' -> "G"; 'B' -> "B"; 'W' -> "W"; 'A' -> getString(R.string.ch_amber); 'U' -> "UV"; else -> c.toString()
    }

    private fun updatePadsHint() {
        if (!::padsHint.isInitialized) return
        padsHint.setText(when {
            padsEdit.isChecked -> R.string.pads_hint_edit2
            pads.none { it.used } -> R.string.pads_hint_empty
            !sendSwitch.isChecked -> R.string.pads_hint_nosend
            else -> R.string.pads_hint
        })
    }

    private fun onPadPress(i: Int) {
        val pad = pads[i]
        // programming happens only in program mode; during the show an empty pad does nothing
        if (padsEdit.isChecked) { editPad(i); return }
        if (!pad.used) return
        when (pad.mode) {
            Pad.MODE_FLASH -> padActive[i] = true
            Pad.MODE_EXCLUSIVE -> {
                val on = !padActive[i]
                for ((k, p) in pads.withIndex()) if (p.mode == Pad.MODE_EXCLUSIVE) padActive[k] = false
                padActive[i] = on
            }
            else -> padActive[i] = !padActive[i]
        }
        padGrid.invalidate()
        pushDmx()
    }

    private fun onPadRelease(i: Int) {
        if (pads[i].mode == Pad.MODE_FLASH && padActive[i]) {
            padActive[i] = false
            padGrid.invalidate()
            pushDmx()
        }
    }

    private fun savePads() {
        prefs.edit().putString(KEY_PADS, Pad.listToJson(pads).toString()).apply()
    }

    /** Programs pad [i]; it lights up live while the dialog is open. */
    private fun editPad(i: Int) {
        if (previewPad >= 0) return
        val work = pads[i].deepCopy()
        if (!work.used && work.lamps.isEmpty()) work.lamps.addAll(lamps.filter { it.selected }.map { it.address })
        previewPad = i
        previewCopy = work
        pushDmx()

        val pad = dp(16)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        fun label(res: Int) = TextView(this).apply { setText(res); setPadding(0, dp(10), 0, dp(2)); alpha = 0.8f }

        box.addView(label(R.string.pad_name))
        val nameEdit = EditText(this).apply {
            setText(work.name); hint = getString(R.string.pad_title, i + 1); inputType = InputType.TYPE_CLASS_TEXT
        }
        box.addView(nameEdit)

        box.addView(label(R.string.pad_mode))
        val modeIds = intArrayOf(View.generateViewId(), View.generateViewId(), View.generateViewId())
        val modes = RadioGroup(this)
        for ((m, res) in listOf(R.string.pad_mode_toggle, R.string.pad_mode_flash, R.string.pad_mode_exclusive).withIndex()) {
            modes.addView(RadioButton(this).apply { id = modeIds[m]; setText(res) })
        }
        modes.check(modeIds[work.mode])
        box.addView(modes)

        box.addView(label(R.string.pad_color))
        val colorRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val swatch = View(this)
        fun paintSwatch() {
            swatch.background = GradientDrawable().apply {
                setColor(work.swatch()); cornerRadius = dp(6).toFloat(); setStroke(dp(1), 0xFF666666.toInt())
            }
        }
        paintSwatch()
        swatch.setOnClickListener {
            val before = work.color.copyOf()
            LampDialogs.pickColor(this, getString(R.string.pad_color), work.color, onCancel = {
                work.color = before; paintSwatch(); pushDmx()
            }) { c -> work.color = c.copyOf(); paintSwatch(); pushDmx() }
        }
        colorRow.addView(swatch, LinearLayout.LayoutParams(dp(72), dp(40)).apply { marginEnd = dp(12) })
        val dimVal = TextView(this).apply { minWidth = dp(40); gravity = Gravity.END; text = work.dimmer.toString() }
        colorRow.addView(SeekBar(this).apply {
            max = 255; progress = work.dimmer
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    work.dimmer = p; dimVal.text = p.toString(); paintSwatch(); pushDmx()
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }, LinearLayout.LayoutParams(0, dp(40), 1f))
        colorRow.addView(dimVal)
        box.addView(colorRow)

        box.addView(label(R.string.pad_lamps))
        if (lamps.isEmpty()) {
            box.addView(TextView(this).apply { setText(R.string.pad_no_lamps); alpha = 0.7f })
        } else for (lamp in lamps) {
            box.addView(CheckBox(this).apply {
                text = "${lamp.name}  ·  DMX ${lamp.address}"
                isChecked = lamp.address in work.lamps
                setOnCheckedChangeListener { _, c ->
                    if (c) work.lamps.add(lamp.address) else work.lamps.remove(lamp.address)
                    pushDmx()
                }
            })
        }
        box.addView(TextView(this).apply { setText(R.string.pad_preview); alpha = 0.5f; textSize = 12f; setPadding(0, dp(10), 0, 0) })

        val dialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.pad_title, i + 1))
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.save) { _, _ ->
                work.name = nameEdit.text.toString().trim()
                work.mode = modeIds.indexOf(modes.checkedRadioButtonId).coerceAtLeast(0)
                work.used = true
                pads[i] = work
                padActive[i] = false
                savePads()
            }
            .setNegativeButton(R.string.cancel, null)
            .apply {
                if (pads[i].used) setNeutralButton(R.string.pad_clear) { _, _ ->
                    pads[i] = Pad(); padActive[i] = false; savePads()
                }
            }
            .create()
        dialog.setOnDismissListener {
            previewPad = -1
            previewCopy = null
            padGrid.pads = pads
            padGrid.invalidate()
            updatePadsHint()
            pushDmx()
        }
        dialog.show()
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

    private fun setFormat(f: DmxGridView.Format) {
        dmxGrid.format = f
        formatButtons.forEachIndexed { i, b -> b.alpha = if (i == f.ordinal) 1f else 0.45f }
        prefs.edit().putInt(KEY_FORMAT, f.ordinal).apply()
    }

    // --- Status (runs every REFRESH_MS while the app is visible) -------------

    private fun updateStatus() {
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
        monitorStatus.text = if (snap.universeData == null) {
            getString(R.string.monitor_waiting, uni)
        } else {
            getString(R.string.monitor_status, uni, rate, formatAge(snap.universeAgeMs))
        }
        dmxGrid.setData(snap.universeData)

        // Active universes as buttons (rebuilt only when the set changes)
        val active = snap.sources.map { it.universe }.distinct().sorted()
        if (active != shownUniverses) {
            shownUniverses = active
            universeButtons.removeAllViews()
            for (u in active) {
                val b = Button(this, null, android.R.attr.borderlessButtonStyle)
                b.text = "U$u"
                b.setOnClickListener { monitorUniverseEdit.setText(u.toString()) }
                universeButtons.addView(b)
            }
        }
        universeButtons.let { bar ->
            for (i in 0 until bar.childCount) {
                val b = bar.getChildAt(i) as Button
                b.alpha = if (b.text.toString() == "U$uni") 1f else 0.5f
            }
        }

        updateSourceRows(snap.sources)
        nodesText.text = if (snap.nodes.isEmpty()) getString(R.string.nodes_hint) else
            snap.nodes.joinToString("\n") { n ->
                val name = n.shortName.ifEmpty { n.longName }
                "%-15s %s  v%s".format(n.ip, name, n.firmware)
            }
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
    }

    private fun refreshLampSwatches() {
        for ((i, v) in lampSwatches.withIndex()) {
            val lamp = lamps.getOrNull(i) ?: continue
            v.background = GradientDrawable().apply {
                setColor(lamp.swatch()); cornerRadius = dp(6).toFloat(); setStroke(dp(1), 0xFF666666.toInt())
            }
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
        put("rows", rows.joinToString(",") { "${it.channelEdit.text}:${it.seek.progress}" })
        put("lamps", Lamp.listToJson(lamps))
    }

    private fun applyPreset(o: JSONObject) {
        universeEdit.setText(o.optString("universe", universeEdit.text.toString()))
        rows.clear()
        rowsContainer.removeAllViews()
        for (entry in o.optString("rows", "").split(",")) {
            val parts = entry.split(":")
            val ch = parts.getOrNull(0)?.toIntOrNull() ?: continue
            addRow(ch, parts.getOrNull(1)?.toIntOrNull() ?: 0)
        }
        if (rows.isEmpty()) addRow(1, 0)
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

    // --- Channel rows ------------------------------------------------------

    private fun addRow(channel: Int, value: Int) {
        val view = layoutInflater.inflate(R.layout.item_channel, rowsContainer, false)
        val row = ChannelRow(
            view,
            view.findViewById(R.id.channelEdit),
            view.findViewById(R.id.seek),
            view.findViewById(R.id.valueText),
        )
        row.channelEdit.setText(channel.toString())
        row.seek.progress = value.coerceIn(0, 255)
        row.valueText.text = row.seek.progress.toString()

        row.channelEdit.addTextChangedListener(watcher { pushDmx() })
        row.seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                row.valueText.text = progress.toString()
                pushDmx()
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })
        view.findViewById<Button>(R.id.removeButton).setOnClickListener {
            rowsContainer.removeView(view)
            rows.remove(row)
            pushDmx()
        }

        rows.add(row)
        rowsContainer.addView(view)
    }

    private fun nextChannel(): Int = ((rows.lastOrNull()?.channel() ?: 0) + 1).coerceAtMost(512)

    // --- Persistence -------------------------------------------------------

    private fun saveState() {
        prefs.edit()
            .putString(KEY_UNIVERSE, universeEdit.text.toString())
            .putString(KEY_TARGET, targetEdit.text.toString())
            .putString(KEY_ROWS, rows.joinToString(",") { "${it.channelEdit.text}:${it.seek.progress}" })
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
        lamps.addAll(Lamp.listFromJson(prefs.getString(KEY_LAMPS, null)))
        renderLamps()
        scopeKey = prefs.getString(KEY_SCOPE_SRC, null)
        scopeView.sourceKey = scopeKey

        val saved = prefs.getString(KEY_ROWS, "1:0").orEmpty()
        for (entry in saved.split(",")) {
            val parts = entry.split(":")
            val ch = parts.getOrNull(0)?.toIntOrNull() ?: continue
            val value = parts.getOrNull(1)?.toIntOrNull() ?: 0
            addRow(ch, value)
        }
        if (rows.isEmpty()) addRow(1, 0)
        sender.universe = parseUniverse(universeEdit)
        monitor.watchedUniverse = parseUniverse(monitorUniverseEdit)
        pushDmx()

        val fmt = prefs.getInt(KEY_FORMAT, 0).coerceIn(0, DmxGridView.Format.values().size - 1)
        setFormat(DmxGridView.Format.values()[fmt])
        // older versions stored only "monitor tab yes/no"
        val tab = if (prefs.contains(KEY_TAB)) prefs.getInt(KEY_TAB, TAB_SHOW) else TAB_SHOW
        showTab(if (tab == TAB_PADS) TAB_SHOW else tab.coerceIn(TAB_FADER, TAB_PATCH))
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
        private const val TAB_PADS = 3
        private const val TAB_SHOW = 4
        private const val TAB_PATCH = 5
        private const val KEY_PATCH = "show_patch"
        private const val REQ_IMPORT = 41
        private const val KEY_PADS = "pads"
        private const val KEY_MASTER = "master"
        private const val KEY_STROBE_RATE = "strobe_rate"
    }
}
