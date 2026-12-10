package io.github.dertino.beamcheck

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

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
    private lateinit var sourcesText: TextView
    private lateinit var nodesText: TextView
    private lateinit var dmxGrid: DmxGridView
    private lateinit var formatButtons: List<Button>

    private lateinit var tabFader: Button
    private lateinit var tabMonitor: Button

    private var localNet: LocalNet? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var shownUniverses = emptyList<Int>()

    // Settings
    private var autoStop = true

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
        sourcesText = findViewById(R.id.sourcesText)
        nodesText = findViewById(R.id.nodesText)
        dmxGrid = findViewById(R.id.dmxGrid)
        formatButtons = listOf(findViewById(R.id.formatDec), findViewById(R.id.formatHex), findViewById(R.id.formatPercent))

        tabFader = findViewById(R.id.tabFader)
        tabMonitor = findViewById(R.id.tabMonitor)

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
        tabFader.setOnClickListener { showTab(monitorTab = false) }
        tabMonitor.setOnClickListener { showTab(monitorTab = true) }
        findViewById<Button>(R.id.settingsButton).setOnClickListener { showSettings() }

        // --- fader page ---
        universeEdit.addTextChangedListener(watcher { sender.universe = parseUniverse(universeEdit) })
        targetEdit.addTextChangedListener(watcher { updateTarget() })
        sendSwitch.setOnCheckedChangeListener { _, on -> if (on) startSending() else stopSending() }
        findViewById<Button>(R.id.addButton).setOnClickListener {
            addRow(nextChannel(), 0)
            pushDmx()
        }
        findViewById<Button>(R.id.blackoutButton).setOnClickListener {
            rows.forEach { it.seek.progress = 0 }
            pushDmx()
        }

        // --- monitor page ---
        monitorUniverseEdit.addTextChangedListener(watcher { monitor.watchedUniverse = parseUniverse(monitorUniverseEdit) })
        listenSwitch.setOnCheckedChangeListener { _, on -> if (on) startListening() else stopListening() }
        findViewById<Button>(R.id.pollButton).setOnClickListener { pollNodes() }
        DmxGridView.Format.values().forEachIndexed { i, f ->
            formatButtons[i].setOnClickListener { setFormat(f) }
        }

        restoreState()
    }

    override fun onResume() {
        super.onResume()
        updateTarget()
        ui.post(refresh)
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(refresh)
        // Focus lost (other app, notification shade, split screen): stop sending if wanted.
        if (autoStop) sendSwitch.isChecked = false
        saveState()
    }

    override fun onStop() {
        super.onStop()
        // Listening in the background makes no sense and costs battery.
        listenSwitch.isChecked = false
    }

    override fun onDestroy() {
        sender.stop()
        monitor.stop()
        releaseMulticastLock()
        super.onDestroy()
    }

    // --- Tabs ------------------------------------------------------------------

    private fun showTab(monitorTab: Boolean) {
        faderPage.visibility = if (monitorTab) View.GONE else View.VISIBLE
        monitorPage.visibility = if (monitorTab) View.VISIBLE else View.GONE
        tabFader.alpha = if (monitorTab) 0.5f else 1f
        tabMonitor.alpha = if (monitorTab) 1f else 0.5f
        prefs.edit().putBoolean(KEY_MONITOR_TAB, monitorTab).apply()
        updateStatus()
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
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun stopSending() {
        sender.stop()
        if (!listenSwitch.isChecked) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        updateStatus()
    }

    /** Resolves the destination; returns false if there is nothing to send to. */
    private fun updateTarget(): Boolean {
        val local = NetUtil.findLocalNetwork(this)
        localNet = local
        monitor.ownAddress = local?.localAddress
        val manual = targetEdit.text.toString().trim()
        val target = if (manual.isNotEmpty()) NetUtil.parseIPv4(manual) else local?.broadcast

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
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        updateStatus()
    }

    private fun stopListening() {
        monitor.stop()
        releaseMulticastLock()
        if (!sendSwitch.isChecked) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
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
            targetText.text = getString(R.string.sent_status, t, localNet?.name ?: "–", sender.packetsSent.toInt())
        }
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

        sourcesText.text = if (snap.sources.isEmpty()) getString(R.string.none_yet) else
            snap.sources.joinToString("\n") { s ->
                val own = if (s.own) " " + getString(R.string.own_suffix) else ""
                "%-15s U%-5d %3d/s%s".format(s.ip, s.universe, s.packetsPerSecond, own)
            }
        nodesText.text = if (snap.nodes.isEmpty()) getString(R.string.nodes_hint) else
            snap.nodes.joinToString("\n") { n ->
                val name = n.shortName.ifEmpty { n.longName }
                "%-15s %s  v%s".format(n.ip, name, n.firmware)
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
        box.addView(label(R.string.set_keepalive)); box.addView(keepAlive); box.addView(label(R.string.set_keepalive_hint, true))
        box.addView(label(R.string.set_maxrate)); box.addView(maxRate); box.addView(label(R.string.set_maxrate_hint, true))
        box.addView(autoStopSwitch)
        box.addView(showOwnSwitch)

        AlertDialog.Builder(this)
            .setTitle(R.string.settings)
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.ok) { _, _ ->
                keepAlive.text.toString().toIntOrNull()?.let { sender.keepAliveMs = it }
                maxRate.text.toString().toIntOrNull()?.let { sender.maxRateHz = it }
                autoStop = autoStopSwitch.isChecked
                monitor.showOwnPackets = showOwnSwitch.isChecked
                if (monitor.showOwnPackets.not()) monitor.clear()
                saveState()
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
            .putBoolean(KEY_AUTOSTOP, autoStop)
            .putBoolean(KEY_SHOWOWN, monitor.showOwnPackets)
            .apply()
    }

    private fun restoreState() {
        universeEdit.setText(prefs.getString(KEY_UNIVERSE, "0"))
        targetEdit.setText(prefs.getString(KEY_TARGET, ""))
        monitorUniverseEdit.setText(prefs.getString(KEY_MON_UNIVERSE, "0"))
        sender.keepAliveMs = prefs.getInt(KEY_KEEPALIVE, ArtNetSender.DEFAULT_KEEP_ALIVE_MS)
        sender.maxRateHz = prefs.getInt(KEY_MAXRATE, ArtNetSender.DEFAULT_MAX_RATE_HZ)
        autoStop = prefs.getBoolean(KEY_AUTOSTOP, true)
        monitor.showOwnPackets = prefs.getBoolean(KEY_SHOWOWN, false)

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
        showTab(prefs.getBoolean(KEY_MONITOR_TAB, false))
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
        private const val KEY_AUTOSTOP = "auto_stop"
        private const val KEY_SHOWOWN = "show_own"
        private const val KEY_FORMAT = "format"
        private const val KEY_MONITOR_TAB = "monitor_tab"
    }
}
