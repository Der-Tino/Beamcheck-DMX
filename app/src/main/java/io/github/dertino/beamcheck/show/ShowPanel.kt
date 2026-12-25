package io.github.dertino.beamcheck.show

import android.app.Activity
import android.app.AlertDialog
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.Toast
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

fun tr(de: String, en: String) = if (Lang.de) de else en

/**
 * The live page: scene pads, show keys (blackout, smoke, strobe, blinder, tap), fixture
 * groups and the colour / dimmer / movement pages with their effects – after the Wolfmix.
 */
class ShowPanel(
    private val act: Activity,
    private val engine: ShowEngine,
    private val setSending: (Boolean) -> Unit,
    private val isSending: () -> Boolean,
    /** Save the show: as TinoDMX file or QLC+ workspace. */
    private val onSaveShow: () -> Unit = {},
    /** Make a patch group from these fixtures. */
    private val onAddGroup: (String, List<PatchedFixture>) -> Unit = { _, _ -> },
) {
    private val d = act.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()

    val root = LinearLayout(act)
    private val gridBox = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
    private val controls = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), 0, dp(6), dp(12)) }
    private val controlsScroll = ScrollView(act).apply { addView(controls); isFillViewport = true }
    private val grid = SceneGridView(act)
    private val stage = StageView(act)
    private var showStage = false
    private var gridSizeBtn: Button? = null
    private lateinit var viewSwitch: Selector
    private lateinit var modeSwitch: Selector
    private lateinit var arrangeBtn: Button
    private lateinit var groupBtn: Button
    private lateinit var editBar: LinearLayout
    private lateinit var editInfo: TextView
    /** Edit mode: changes don't go out; tapping a pad opens it for editing. */
    private var editMode = false
    private var editTarget = -1
    private var liveScene = -1
    private val hint = TextView(act).apply { alpha = 0.7f; setPadding(dp(8), dp(8), dp(8), dp(8)) }

    private var show: LoadedShow? = null
    private var dataFile: File? = null
    private val scenes = arrayOfNulls<Scene>(MAX_SCENES)
    private var gridSize = 4          // 0 = by screen size
    private var activeScene = -1

    private val selection = LinkedHashSet<String>()   // chosen group keys
    private var page = 0                               // 0 colour, 1 dimmer, 2 movement
    private var paletteTarget = 0                      // 0 static colour, 1 FX colour A, 2 FX colour B
    private var fxA = 0xFF0000
    private var fxB = 0x0000FF
    private var speed = 4
    private var size = 1f
    private var fan = 0.5f

    private lateinit var recBtn: Button
    private lateinit var tapBtn: Button
    private lateinit var outBtn: Button
    private lateinit var groupRow: LinearLayout
    private lateinit var pageBox: LinearLayout
    private val pageTabs = ArrayList<Button>()
    private var recording = false
    private var savePending = false
    // declared before init: the pages are built while the panel is constructed
    private val forColor: (PatchedFixture) -> Boolean = { it.hasColor }
    private val forDim: (PatchedFixture) -> Boolean = { it.lightOutput }
    private val forMove: (PatchedFixture) -> Boolean = { it.canMove }

    init {
        grid.onTap = { onScene(it) }
        grid.onLongTap = { if (editMode) editScene(it) }
        stage.frames = { engine.previewFrames }
        engine.onEdited = {
            // edit mode: every change lands in the scene being edited
            if (editMode && editTarget >= 0) scenes[editTarget]?.let { sc ->
                sc.look = synchronized(engine.lock) { engine.look.copy() }
                saveSoon(); act.runOnUiThread { refreshGrid() }
            }
        }
        stage.onTap = { n -> toggleLamp(n) }
        stage.onMoved = { saveSoon() }
        buildGridBox()
        buildControls()
        arrange()
    }

    // ------------------------------------------------------------------ layout

    fun arrange() {
        root.removeAllViews()
        (gridBox.parent as? ViewGroup)?.removeView(gridBox)
        (controlsScroll.parent as? ViewGroup)?.removeView(controlsScroll)
        val land = act.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        root.orientation = if (land) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        if (land) {
            root.addView(gridBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.1f))
            root.addView(controlsScroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        } else {
            root.addView(gridBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            root.addView(controlsScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.15f))
        }
        applyGridSize()
    }

    private fun applyGridSize() {
        val sw = act.resources.configuration.smallestScreenWidthDp
        val n = if (gridSize > 0) gridSize else when { sw >= 720 -> 6; sw >= 600 -> 5; else -> 4 }
        grid.cols = n; grid.rows = n
        refreshGrid()
    }

    private fun buildGridBox() {
        val head = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), 0, dp(6), 0) }
        fun lp(w: Int = ViewGroup.LayoutParams.WRAP_CONTENT, gap: Int = 6) = LinearLayout.LayoutParams(w, dp(46)).apply { marginStart = dp(gap) }
        // view: scenes or stage – two keys side by side
        // view and mode: selector switches, one position always set
        viewSwitch = Selector(act, listOf("▦ " + tr("Szenen", "Scenes"), "◉ " + tr("Bühne", "Stage")), listOf(Keys.CYAN, Keys.CYAN)) { showStage = it == 1; updateLeft() }
        head.addView(viewSwitch, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(50)))
        // mode: live or edit
        modeSwitch = Selector(act, listOf("LIVE", "✎ EDIT"), listOf(Keys.RED, Keys.CYAN)) { setEditMode(it == 1) }
        head.addView(modeSwitch, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(50)).apply { marginStart = dp(12) })
        head.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))
        recBtn = headBtn(captureLabel()) { recording = !recording; if (showStage) { showStage = false; updateLeft() }; refreshGrid() }
        recBtn.textSize = 20f
        recBtn.setOnLongClickListener { Toast.makeText(act, tr("Aufnehmen: speichert, was gerade läuft, auf ein Pad (überschreibt es).", "Capture: stores what is running now onto a pad (overwrites it)."), Toast.LENGTH_LONG).show(); true }
        arrangeBtn = headBtn("✥ " + tr("Anordnen", "Arrange")) {
            stage.arranging = !stage.arranging
            Keys.style(arrangeBtn, stage.arranging, Keys.CYAN)
        }
        groupBtn = headBtn("▣+ " + tr("Gruppe", "Group")) { groupFromSelection() }
        for (b in listOf(recBtn, arrangeBtn, groupBtn)) head.addView(b, lp())
        head.addView(headBtn("💾") { onSaveShow() }, lp())
        head.addView(headBtn("?") { Help.show(act) }, LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginStart = dp(6) })
        gridBox.addView(HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; isFillViewport = true; addView(head) })
        // edit bar: what edit mode does, and send the edited look out
        editBar = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(4), dp(6), dp(2)) }
        editInfo = TextView(act).apply { textSize = 13f; setTextColor(0xFF7FD0FF.toInt()) }
        editBar.addView(editInfo, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        editBar.addView(headBtn(tr("→ Live senden", "→ Send live")) {
            engine.goLive(); liveScene = editTarget
            Toast.makeText(act, tr("Jetzt live", "Now live"), Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)))
        gridBox.addView(editBar)
        gridBox.addView(hint)
        gridBox.addView(grid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        gridBox.addView(stage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        updateLeft()
        updateMode()
    }

    /** Live: pads play, everything goes out. Edit: the output keeps running, you change scenes blind. */
    private fun setEditMode(on: Boolean) {
        if (on == editMode) return
        editMode = on
        recording = false
        if (on) {
            liveScene = activeScene
            engine.setBlind(true)
            editTarget = activeScene
        } else {
            engine.setBlind(false)
            editTarget = -1
            activeScene = liveScene
        }
        updateMode(); refreshGrid(); buildPage()
    }

    private fun updateMode() {
        if (!::modeSwitch.isInitialized) return
        modeSwitch.select(if (editMode) 1 else 0)
        editBar.visibility = if (editMode) View.VISIBLE else View.GONE
        editInfo.text = tr("EDIT – die Ausgabe läuft unverändert weiter. Pad = bearbeiten (wird gleich gespeichert), + = neue Szene, lange drücken = umbenennen/löschen.",
            "EDIT – the output keeps running unchanged. Pad = edit it (saved as you go), + = new scene, long-press = rename/delete.")
        recBtn.visibility = if (!showStage && !editMode) View.VISIBLE else View.GONE
    }

    /** Left side: scene pads or the stage. */
    private fun updateLeft() {
        viewSwitch.select(if (showStage) 1 else 0)
        grid.visibility = if (showStage) View.GONE else View.VISIBLE
        stage.visibility = if (showStage) View.VISIBLE else View.GONE
        recBtn.visibility = if (showStage || editMode) View.GONE else View.VISIBLE
        arrangeBtn.visibility = if (showStage) View.VISIBLE else View.GONE
        groupBtn.visibility = if (showStage) View.VISIBLE else View.GONE
        if (!showStage) { stage.arranging = false; Keys.style(arrangeBtn) }
        syncStage()
    }

    /** Stage: the lamps chosen there become a patch group. */
    private fun groupFromSelection() {
        val fx = if (selection.isEmpty()) emptyList() else selected { true }
        if (fx.isEmpty()) {
            Toast.makeText(act, tr("Erst Lampen auf der Bühne antippen.", "Tap some lamps on the stage first."), Toast.LENGTH_SHORT).show(); return
        }
        val e = EditText(act).apply { hint = tr("Name, z. B. Front, Links, Movers", "Name, e.g. Front, Left, Movers"); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
        AlertDialog.Builder(act).setTitle(tr("Gruppe aus ${fx.size} Lampen", "Group of ${fx.size} lamps")).setView(e)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val n = e.text.toString().trim().ifEmpty { tr("Gruppe", "Group") + " ${(show?.doc?.groups?.size ?: 0) + 1}" }
                onAddGroup(n, fx)
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    /** A lamp tapped on the stage: on or off in the selection (also when it came in through a key). */
    private fun toggleLamp(n: String) {
        val k = "f:$n"
        val inSel = selected { true }.any { it.name == n } && selection.isNotEmpty()
        if (selection.remove(k)) { /* was single */ }
        else if (inSel) {
            // chosen through a key or group: break that up into single lamps, minus this one
            val rest = selected { true }.map { it.name }.filter { it != n }
            selection.clear(); rest.forEach { selection.add("f:$it") }
        } else selection.add(k)
        buildGroups(); buildPage(); syncStage()
    }

    private fun syncStage() {
        stage.selected = selection.filter { it.startsWith("f:") }.map { it.substring(2) }.toSet() +
            (groups().filter { it.first in selection }.flatMap { g -> g.third.map { it.name } })
        stage.invalidate()
    }

    private fun buildControls() {
        // show keys
        val keys = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false }
        keys.addView(latchKey("BLACKOUT", 0xFFD03030.toInt()) { on -> engine.blackout = on }, keyLp())
        keys.addView(holdKey(tr("NEBEL", "SMOKE"), 0xFFB0B0B0.toInt()) { on -> engine.smoke = on }, keyLp())
        keys.addView(holdKey("STROBE", 0xFFE0E0E0.toInt()) { on -> engine.strobe = on }, keyLp())
        keys.addView(holdKey("BLINDER", 0xFFFFF0C8.toInt()) { on -> engine.blinder = on }, keyLp())
        tapBtn = Button(act).apply {
            Keys.style(this); textSize = 14f
            setOnClickListener { engine.tap(); updateTap(); saveSoon() }
            setOnLongClickListener { askBpm(); true }
        }
        keys.addView(tapBtn, keyLp())
        controls.addView(keys)
        updateTap()

        controls.addView(sliderRow("Master", 100, (engine.master * 100).toInt(), { "$it %" }) { engine.master = it / 100f; saveSoon() })
        controls.addView(sliderRow(tr("Strobe-Hz", "Strobe Hz"), 24, engine.strobeHz.toInt() - 1, { "${it + 1} Hz" }) { engine.strobeHz = it + 1f; saveSoon() })
        controls.addView(sliderRow(tr("Überblenden", "Fade"), 50, (engine.fadeMs / 100).toInt(), { String.format("%.1f s", it / 10f) }) { engine.fadeMs = it * 100L; saveSoon() })

        // groups
        groupRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        controls.addView(label(tr("GERÄTE", "FIXTURES")))
        controls.addView(HorizontalScrollView(act).apply { addView(groupRow); isHorizontalScrollBarEnabled = false })

        // pages
        val tabs = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        for ((i, t) in listOf(tr("FARBE", "COLOUR"), "DIMMER", tr("BEWEGUNG", "MOVE"), tr("OPTIK", "BEAM")).withIndex()) {
            val b = smallBtn(t) { page = i; buildPage() }
            pageTabs.add(b)
            tabs.addView(b, LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(2), 0, dp(2), 0) })
        }
        controls.addView(tabs)
        pageBox = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        controls.addView(pageBox)

        // bottom
        val bottom = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        // output on/off is the global SEND switch in the tab bar (same place on every page)
        outBtn = smallBtn("") { setSending(!isSending()); updateOutput() }
        bottom.addView(smallBtn(tr("Blinder/Strobe …", "Blinder/strobe …")) { setupKeys() }, LinearLayout.LayoutParams(0, dp(46), 1f))
        controls.addView(bottom)
        buildPage()
        updateOutput()
    }

    fun updateOutput() {
        if (!::outBtn.isInitialized) return
        val on = isSending()
        outBtn.text = if (on) tr("● AUSGABE AN", "● OUTPUT ON") else tr("○ AUSGABE AUS", "○ OUTPUT OFF")
        outBtn.alpha = if (on) 1f else 0.6f
    }

    private fun keyLp() = LinearLayout.LayoutParams(0, dp(60), 1f).apply { marginEnd = dp(4) }

    private fun bg(color: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color); cornerRadius = 8f * d; if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun holdKey(t: String, lit: Int, onChange: (Boolean) -> Unit): Button = Button(act).apply {
        text = t; textSize = 14f; typeface = android.graphics.Typeface.DEFAULT_BOLD
        Keys.style(this)
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { Keys.style(this, true, lit); v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); onChange(true) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { Keys.style(this); onChange(false) }
            }
            true
        }
    }

    private fun latchKey(t: String, lit: Int, onChange: (Boolean) -> Unit): Button = Button(act).apply {
        var on = false
        text = t; textSize = 14f; typeface = android.graphics.Typeface.DEFAULT_BOLD
        Keys.style(this)
        setOnClickListener {
            on = !on
            Keys.style(this, on, lit)
            onChange(on)
        }
    }

    private fun smallBtn(t: String, onClick: () -> Unit) = Button(act).apply {
        text = t; textSize = 15f; minHeight = 0; minimumHeight = 0; Keys.style(this); setOnClickListener { onClick() }
    }

    /** The chosen one lit amber, the others plain steel keys. */
    private fun markSelected(list: List<Button>, sel: Int) = list.forEachIndexed { i, b ->
        b.alpha = 1f
        Keys.style(b, i == sel)
    }

    /** Stores the current look on the next pad tapped. */
    /** Capture: store what is running now onto a pad (overwrites it). */
    private fun captureLabel() = "⏺"

    /** Header buttons: big, clear symbols with a word next to them. */
    private fun headBtn(t: String, onClick: () -> Unit) = Button(act).apply {
        text = t; textSize = 17f
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0; setPadding(dp(12), 0, dp(12), 0)
        Keys.style(this)
        setOnClickListener { onClick() }
    }

    private fun label(t: String) = TextView(act).apply {
        text = t; textSize = 12f; setTextColor(0xFFE9DCC0.toInt()); letterSpacing = 0.08f
        typeface = android.graphics.Typeface.DEFAULT_BOLD; setPadding(dp(2), dp(12), 0, dp(4))
    }

    private fun sliderRow(name: String, max: Int, value: Int, fmt: (Int) -> String, onChange: (Int) -> Unit): View {
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(TextView(act).apply { text = name; minWidth = dp(84); textSize = 13f })
        val v = TextView(act).apply { minWidth = dp(52); gravity = Gravity.END; textSize = 13f; text = fmt(value) }
        row.addView(SeekBar(act).apply {
            this.max = max; progress = value.coerceIn(0, max)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) { v.text = fmt(p); if (fromUser) onChange(p) }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }, LinearLayout.LayoutParams(0, dp(40), 1f))
        row.addView(v)
        return row
    }

    private fun updateTap() { tapBtn.text = "TAP\n${engine.bpm.toInt()} BPM" }

    private fun askBpm() {
        val e = EditText(act).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(engine.bpm.toInt().toString()) }
        AlertDialog.Builder(act).setTitle("BPM").setView(e)
            .setPositiveButton(android.R.string.ok) { _, _ -> e.text.toString().toFloatOrNull()?.let { engine.setBpm(it); updateTap(); saveSoon() } }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    // ------------------------------------------------------------------ groups / selection

    /** key → (label, fixtures) */
    private fun groups(): List<Triple<String, String, List<PatchedFixture>>> {
        val s = show ?: return emptyList()
        val out = ArrayList<Triple<String, String, List<PatchedFixture>>>()
        out.add(Triple("*", tr("Alle", "All"), s.fixtures))
        for ((ei, e) in s.doc.entries.withIndex()) {
            val fx = s.fixtures.filter { it.entry == ei }
            if (fx.isNotEmpty()) out.add(Triple("e$ei", if (fx.size > 1) "${e.name} (${fx.size})" else e.name, fx))
        }
        for ((gi, g) in s.doc.groups.withIndex()) {
            val fx = s.fixtures.filter { f ->
                val e = s.doc.entries.getOrNull(f.entry) ?: return@filter false
                g.members.any { m -> m.entry.equals(e.name, true) && (m.instances.isEmpty() || (f.instance + 1) in m.instances) }
            }
            if (fx.isNotEmpty()) out.add(Triple("g$gi", "▣ ${g.name}", fx))
        }
        return out
    }

    private fun buildGroups() {
        groupRow.removeAllViews()
        // what is chosen, however (keys, groups or lamps on the stage) – keys light up when all their
        // fixtures are chosen, and show "k/n" in blue when only some are
        val chosen = if (selection.isEmpty()) emptySet() else selected { true }.map { it.name }.toSet()
        for ((key, name, fx) in groups()) {
            val part = if (key == "*" || key in selection) 0 else fx.count { it.name in chosen }
            val on = if (key == "*") selection.isEmpty() else key in selection || (part == fx.size && fx.isNotEmpty())
            val some = !on && part > 0
            groupRow.addView(Button(act).apply {
                text = if (some) "$name  $part/${fx.size}" else name
                textSize = 15f; minHeight = 0; minimumHeight = 0
                setPadding(dp(14), 0, dp(14), 0)
                Keys.style(this, on || some, if (some) Keys.CYAN else Keys.AMBER)
                setOnClickListener {
                    if (key == "*") selection.clear() else if (!selection.remove(key)) selection.add(key)
                    buildGroups(); buildPage(); syncStage()
                }
                // hold = only this one (exclusive)
                setOnLongClickListener {
                    performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    selection.clear(); if (key != "*") selection.add(key)
                    buildGroups(); buildPage(); syncStage(); true
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(46)).apply { marginEnd = dp(6) })
        }
    }

    /** Chosen fixtures in patch order, only those that can do what the page is for. */
    private fun selected(filter: (PatchedFixture) -> Boolean): List<PatchedFixture> {
        val s = show ?: return emptyList()
        val all = groups()
        val singles = selection.filter { it.startsWith("f:") }.map { it.substring(2) }.toSet()
        val chosen = if (selection.isEmpty()) s.fixtures.toSet()
        else (all.filter { it.first in selection }.flatMap { it.third } + s.fixtures.filter { it.name in singles }).toSet()
        return s.fixtures.filter { it in chosen && filter(it) }
    }


    // ------------------------------------------------------------------ pages

    private fun buildPage() {
        // page keys in their own colour, like COLOR FX / MOVE FX / BEAM FX on the W1
        pageTabs.forEachIndexed { i, b -> Keys.style(b, i == page, Keys.PAGES[i], Keys.PAGES[i]) }
        pageBox.removeAllViews()
        when (page) {
            0 -> colorPage()
            1 -> dimmerPage()
            2 -> movePage()
            else -> { opticsPage(); return }
        }
        fxParams()
    }

    private fun colorPage() {
        val targets = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        val tb = ArrayList<Button>()
        for ((i, t) in listOf(tr("Farbe", "Colour"), "FX A", "FX B").withIndex()) {
            val b = smallBtn(t) { paletteTarget = i; buildPage() }
            tb.add(b); targets.addView(b, LinearLayout.LayoutParams(0, dp(46), 1f).apply { setMargins(dp(2), dp(4), dp(2), dp(2)) })
        }
        markSelected(tb, paletteTarget)
        pageBox.addView(targets)
        val pal = ShowEngine.PALETTE
        // the colour that is set now lights up: static colour of the chosen fixtures, or FX A / FX B
        val cur = when (paletteTarget) {
            1 -> fxA
            2 -> fxB
            else -> selected(forColor).mapNotNull { engine.look.color[it.name] }.distinct().singleOrNull()
        }
        for (row in 0 until 2) {
            val r = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
            for (k in 0 until 8) {
                val c = pal[row * 8 + k]
                val chosen = c == cur
                r.addView(TextView(act).apply {
                    background = Keys.swatch(act, ShowEngine.display(c), chosen)
                    gravity = Gravity.CENTER; textSize = 15f; typeface = android.graphics.Typeface.DEFAULT_BOLD
                    when (c) {
                        ShowEngine.UV_COLOR -> { text = "UV"; setTextColor(if (chosen) Keys.DARK_INK else 0xFFFFFFFF.toInt()) }
                        ShowEngine.BLACK -> { text = tr("AUS", "OFF"); setTextColor(0xFFB0B6BE.toInt()) }
                    }
                    isClickable = true
                    setOnClickListener { onPalette(c) }
                }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) })
            }
            pageBox.addView(r)
        }
        fxGrid(if (Lang.de) ShowEngine.COLOR_FX_DE else ShowEngine.COLOR_FX_EN, { it.colorFx }, forColor)
    }

    private fun onPalette(c: Int) {
        when (paletteTarget) {
            1 -> { fxA = c; updateSlots { it.colorA = c } }
            2 -> { fxB = c; updateSlots { it.colorB = c } }
            else -> {
                val fx = selected(forColor)
                engine.edit { l -> for (f in fx) { l.color[f.name] = c; l.colorFx.remove(f.name) } }
            }
        }
        buildPage()
    }

    private fun dimmerPage() {
        val fx = selected(forDim)
        val cur = fx.firstOrNull()?.let { engine.look.dimmer[it.name] } ?: 1f
        pageBox.addView(sliderRow(tr("Helligkeit", "Intensity"), 100, (cur * 100).toInt(), { "$it %" }) { v ->
            val list = selected(forDim)
            engine.edit { l -> for (f in list) l.dimmer[f.name] = v / 100f }
        })
        fxGrid(if (Lang.de) ShowEngine.BEAM_FX_DE else ShowEngine.BEAM_FX_EN, { it.beamFx }, forDim)
    }

    private fun movePage() {
        val pad = XYPadView(act)
        selected(forMove).firstOrNull()?.let { pad.px = engine.look.pan[it.name] ?: 0.5f; pad.py = engine.look.tilt[it.name] ?: 0.5f }
        pad.onChange = { x, y ->
            val list = selected(forMove)
            engine.edit { l -> for (f in list) { l.pan[f.name] = x; l.tilt[f.name] = y } }
        }
        pageBox.addView(pad, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(170)))
        pageBox.addView(smallBtn(tr("Mitte", "Centre")) { pad.px = 0.5f; pad.py = 0.5f; pad.invalidate(); pad.onChange?.invoke(0.5f, 0.5f) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)).apply { topMargin = dp(4) })
        fxGrid(if (Lang.de) ShowEngine.MOVE_FX_DE else ShowEngine.MOVE_FX_EN, { it.moveFx }, forMove)
    }

    /** Gobo, prism, zoom … straight from the fixture definitions of the chosen devices. */
    private fun opticsPage() {
        val kinds = listOf(ChanKind.GOBO, ChanKind.GOBO_ROTATION, ChanKind.PRISM, ChanKind.PRISM_ROTATION, ChanKind.ZOOM,
            ChanKind.FOCUS, ChanKind.IRIS, ChanKind.FROST, ChanKind.ROTATION, ChanKind.EFFECT, ChanKind.EFFECT_SPEED, ChanKind.CTO)
        val sel = selected { f -> kinds.any { f.has(it) } }
        if (sel.isEmpty()) {
            pageBox.addView(TextView(act).apply {
                text = tr("Die gewählten Geräte haben keine Gobo-, Prisma-, Zoom- oder Fokus-Kanäle.",
                    "The chosen fixtures have no gobo, prism, zoom or focus channels.")
                alpha = 0.6f; setPadding(dp(4), dp(12), dp(4), dp(12))
            })
            return
        }
        for (k in kinds) {
            val owners = sel.filter { it.has(k) }
            if (owners.isEmpty()) continue
            val ch = owners.first().channels.first { it.kind == k }
            val named = ch.caps.filter { it.label.isNotBlank() && it.effect != Effect.Nothing }
            val cur = engine.look.raw[owners.first().name]?.get(k.keyword) ?: ch.rest
            if (named.size in 2..24) {
                pageBox.addView(label(k.label().uppercase()))
                var row: LinearLayout? = null
                for ((i, cap) in named.withIndex()) {
                    if (i % 4 == 0) row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }.also { pageBox.addView(it) }
                    val on = cur in cap.min..cap.max
                    row!!.addView(Button(act).apply {
                        text = cap.label; textSize = 12f; maxLines = 2; minHeight = 0; minimumHeight = 0
                        Keys.style(this, on, Keys.PAGE_BEAM)
                        setOnClickListener { setRaw(owners, k) { c -> c.caps.firstOrNull { it.label.equals(cap.label, true) } ?: c.caps.getOrNull(ch.caps.indexOf(cap)) }; buildPage() }
                    }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) })
                }
                val last = row!!
                for (i in named.size % 4 until 4) if (named.size % 4 != 0) last.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))
            } else {
                pageBox.addView(sliderRow(k.label(), 255, cur, { "$it" }) { v ->
                    val list = selected { it.has(k) }
                    engine.edit { l -> list.forEach { l.raw.getOrPut(it.name) { HashMap() }[k.keyword] = v } }
                })
            }
        }
        pageBox.addView(smallBtn(tr("Optik zurücksetzen", "Reset beam")) {
            engine.edit { l -> sel.forEach { l.raw.remove(it.name) } }
            buildPage()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)).apply { topMargin = dp(6) })
    }

    /** Sets channel [k] on every fixture to the middle of the slot [pick] finds in its own definition. */
    private fun setRaw(list: List<PatchedFixture>, k: ChanKind, pick: (FixtureChannel) -> Capability?) {
        engine.edit { l ->
            for (f in list) {
                val c = f.channels.firstOrNull { it.kind == k } ?: continue
                val cap = pick(c) ?: continue
                l.raw.getOrPut(f.name) { HashMap() }[k.keyword] = (cap.min + cap.max) / 2
            }
        }
    }

    private fun fxMap(l: Look) = when (page) { 0 -> l.colorFx; 1 -> l.beamFx; else -> l.moveFx }

    private fun fxGrid(names: Array<String>, map: (Look) -> HashMap<String, FxSlot>, filter: (PatchedFixture) -> Boolean) {
        pageBox.addView(label("FX"))
        val running = selected(filter).mapNotNull { map(engine.look)[it.name]?.type }.toSet()
        for (row in 0 until 2) {
            val r = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
            for (k in 0 until 4) {
                val type = row * 4 + k
                r.addView(Button(act).apply {
                    text = names[type]; textSize = 15f; minHeight = 0; minimumHeight = 0
                    Keys.style(this, type in running, Keys.PAGES[page.coerceIn(0, 3)])
                    setOnClickListener { startFx(type, map, filter) }
                    setOnLongClickListener { Help.fx(act, page, type); true }
                }, LinearLayout.LayoutParams(0, dp(50), 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) })
            }
            pageBox.addView(r)
        }
        val offRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        offRow.addView(smallBtn(tr("■ FX aus", "■ FX off")) {
            val list = selected(filter)
            engine.edit { l -> list.forEach { map(l).remove(it.name) } }
            buildPage()
        }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { setMargins(dp(2), dp(4), dp(2), 0) })
        pageBox.addView(offRow)
    }

    private fun startFx(type: Int, map: (Look) -> HashMap<String, FxSlot>, filter: (PatchedFixture) -> Boolean) {
        val list = selected(filter)
        if (list.isEmpty()) return
        val same = list.all { map(engine.look)[it.name]?.type == type }
        engine.edit { l ->
            val m = map(l)
            if (same) list.forEach { m.remove(it.name) }
            else {
                val slot = FxSlot(type, list.map { it.name }, speed, size, fan, fxA, fxB)
                list.forEach { m[it.name] = slot }
            }
        }
        buildPage()
    }

    private fun updateSlots(change: (FxSlot) -> Unit) {
        val list = selected { true }
        engine.edit { l -> list.mapNotNull { fxMap(l)[it.name] }.distinct().forEach(change) }
    }

    private fun fxParams() {
        pageBox.addView(label(tr("TEMPO (Beats pro Durchlauf)", "SPEED (beats per cycle)")))
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        val bs = ArrayList<Button>()
        for ((i, t) in ShowEngine.DIVISION_LABELS.withIndex()) {
            val b = smallBtn(t) { speed = i; markSelected(bs, i); updateSlots { it.speed = i } }
            b.minWidth = 0; b.minimumWidth = 0
            b.setPadding(0, dp(2), 0, dp(5))
            bs.add(b); row.addView(b, LinearLayout.LayoutParams(0, dp(44), 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) })
        }
        markSelected(bs, speed)
        pageBox.addView(row)
        pageBox.addView(sliderRow(tr("Größe", "Size"), 100, (size * 100).toInt(), { "$it %" }) { size = it / 100f; updateSlots { s -> s.size = size } })
        pageBox.addView(sliderRow(tr("Fächer", "Fan"), 100, (fan * 100).toInt(), { "$it %" }) { fan = it / 100f; updateSlots { s -> s.fan = fan } })
    }

    // ------------------------------------------------------------------ scenes

    private fun refreshGrid() {
        if (!::recBtn.isInitialized) return
        val n = grid.cols * grid.rows
        grid.items = List(n) { i -> scenes[i]?.let { SceneGridView.Item(it.name, it.padColor(), true) } ?: SceneGridView.Item("", 0, false) }
        grid.active = activeScene
        grid.active = if (editMode) editTarget else activeScene
        grid.recording = recording
        grid.editing = editMode
        // states by colour, never by fading the button out
        Keys.style(recBtn, recording, Keys.RED, 0xFFFF7A7A.toInt())
        recBtn.text = if (recording) "⏺ " + tr("Pad antippen …", "Tap a pad …") else captureLabel()
        grid.invalidate()
    }

    private fun onScene(i: Int) {
        when {
            recording -> {
                val name = scenes[i]?.name ?: "${tr("Szene", "Scene")} ${i + 1}"
                scenes[i] = Scene(name, synchronized(engine.lock) { engine.look.copy() })
                activeScene = i
                recording = false
                save()
            }
            editMode && scenes[i] == null -> {
                // + : new scene from what is in the editor now
                scenes[i] = Scene("${tr("Szene", "Scene")} ${i + 1}", synchronized(engine.lock) { engine.look.copy() })
                editTarget = i; save(); buildPage()
            }
            editMode -> { engine.recall(scenes[i]!!); editTarget = i; buildPage() }
            scenes[i] != null -> { engine.recall(scenes[i]!!); activeScene = i; buildPage() }
        }
        refreshGrid()
    }

    private fun editScene(i: Int) {
        val s = scenes[i] ?: return
        val e = EditText(act).apply { setText(s.name); inputType = InputType.TYPE_CLASS_TEXT }
        AlertDialog.Builder(act).setTitle(tr("Szene", "Scene") + " ${i + 1}").setView(e)
            .setPositiveButton(android.R.string.ok) { _, _ -> s.name = e.text.toString().trim().ifEmpty { s.name }; save(); refreshGrid() }
            .setNeutralButton(tr("Löschen", "Delete")) { _, _ ->
                scenes[i] = null
                if (activeScene == i) activeScene = -1
                if (editTarget == i) editTarget = -1
                if (liveScene == i) liveScene = -1
                save(); refreshGrid()
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    /** Scene grid: 0 = by screen size, else 4, 5 or 6 (set in the settings). */
    var gridSetting: Int
        get() = gridSize
        set(v) { gridSize = if (v in 4..6) v else 0; applyGridSize(); save() }

    private fun pickGridSize() {
        val labels = arrayOf(tr("Automatisch", "Automatic"), "4 × 4", "5 × 5", "6 × 6")
        AlertDialog.Builder(act).setTitle(tr("Szenen-Raster", "Scene grid"))
            .setItems(labels) { _, w -> gridSize = if (w == 0) 0 else w + 3; applyGridSize(); save() }.show()
    }

    private fun setupKeys() {
        val s = show ?: return
        val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), 0) }
        box.addView(TextView(act).apply {
            text = tr("Welche Geräte machen bei BLINDER und STROBE mit? Geräte mit Strobe-Kanal blitzen selbst, die anderen blinkt die App.",
                "Which fixtures take part in BLINDER and STROBE? Fixtures with a strobe channel strobe themselves, the app blinks the others.")
            alpha = 0.7f; textSize = 12f
        })
        val rows = ArrayList<Triple<String, CheckBox, CheckBox>>()
        for (f in s.fixtures.filter { it.lightOutput }) {
            val r = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            r.addView(TextView(act).apply { text = f.name }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val b = CheckBox(act).apply { text = "Blinder"; isChecked = f.name !in engine.noBlinder }
            val st = CheckBox(act).apply { text = "Strobe"; isChecked = f.name !in engine.noStrobe }
            r.addView(b); r.addView(st)
            rows.add(Triple(f.name, b, st))
            box.addView(r)
        }
        AlertDialog.Builder(act).setTitle(tr("Blinder & Strobe", "Blinder & strobe")).setView(ScrollView(act).apply { addView(box) })
            .setPositiveButton(android.R.string.ok) { _, _ ->
                synchronized(engine.lock) {
                    for ((n, b, st) in rows) {
                        if (b.isChecked) engine.noBlinder.remove(n) else engine.noBlinder.add(n)
                        if (st.isChecked) engine.noStrobe.remove(n) else engine.noStrobe.add(n)
                    }
                }
                save()
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    // ------------------------------------------------------------------ show / storage

    /** Scenes in pad order, for exporting. */
    fun allScenes(): List<Scene> = scenes.filterNotNull()

    fun setShow(s: LoadedShow?) {
        save()
        show = s
        engine.show = s
        selection.clear()
        activeScene = -1
        scenes.fill(null)
        dataFile = s?.let { File(File(act.filesDir, "shows").apply { mkdirs() }, (it.name.ifEmpty { "_default" }) + ".json") }
        load()
        hint.visibility = if (s == null || s.fixtures.isEmpty()) View.VISIBLE else View.GONE
        hint.text = tr("Noch keine Geräte gepatcht – im Tab „Patch“ Geräte anlegen oder einen Patch importieren.",
            "No fixtures patched yet – add fixtures or import a patch in the “Patch” tab.")
        stage.fixtures = s?.fixtures.orEmpty()
        stage.defaultLayout()
        buildGroups()
        buildPage()
        applyGridSize()
        syncStage()
    }

    private fun load() {
        val f = dataFile ?: return
        engine.edit { l -> l.color.clear(); l.dimmer.clear(); l.pan.clear(); l.tilt.clear(); l.colorFx.clear(); l.beamFx.clear(); l.moveFx.clear(); l.raw.clear() }
        engine.noBlinder.clear(); engine.noStrobe.clear()
        stage.pos.clear()
        if (!f.exists()) return
        try {
            val o = JSONObject(f.readText())
            o.optJSONArray("scenes")?.let { a -> for (i in 0 until minOf(a.length(), MAX_SCENES)) a.optJSONObject(i)?.let { scenes[i] = Scene.fromJson(it) } }
            gridSize = o.optInt("grid", 4)
            engine.setBpm(o.optDouble("bpm", 120.0).toFloat())
            engine.fadeMs = o.optLong("fade", 0)
            engine.master = o.optDouble("master", 1.0).toFloat()
            engine.strobeHz = o.optDouble("strobeHz", 10.0).toFloat()
            o.optJSONArray("noBlinder")?.let { a -> for (i in 0 until a.length()) engine.noBlinder.add(a.optString(i)) }
            o.optJSONArray("noStrobe")?.let { a -> for (i in 0 until a.length()) engine.noStrobe.add(a.optString(i)) }
            o.optJSONObject("stage")?.let { st -> st.keys().forEach { n -> st.optJSONArray(n)?.let { a -> stage.pos[n] = a.optDouble(0).toFloat() to a.optDouble(1).toFloat() } } }
            o.optJSONObject("live")?.let { val l = Look.fromJson(it); engine.edit { cur ->
                cur.color.putAll(l.color); cur.dimmer.putAll(l.dimmer); cur.pan.putAll(l.pan); cur.tilt.putAll(l.tilt)
                cur.colorFx.putAll(l.colorFx); cur.beamFx.putAll(l.beamFx); cur.moveFx.putAll(l.moveFx); cur.raw.putAll(l.raw)
            } }
        } catch (_: Exception) {}
        updateTap()
    }

    private fun saveSoon() {
        if (savePending) return
        savePending = true
        root.postDelayed({ savePending = false; save() }, 1500)
    }

    fun save() {
        val f = dataFile ?: return
        try {
            val o = JSONObject()
            o.put("scenes", JSONArray().apply { scenes.forEach { put(it?.toJson() ?: JSONObject.NULL) } })
            o.put("grid", gridSize); o.put("bpm", engine.bpm.toDouble()); o.put("fade", engine.fadeMs)
            o.put("master", engine.master.toDouble()); o.put("strobeHz", engine.strobeHz.toDouble())
            o.put("noBlinder", JSONArray(engine.noBlinder.toList())); o.put("noStrobe", JSONArray(engine.noStrobe.toList()))
            o.put("live", synchronized(engine.lock) { engine.look.toJson() })
            o.put("stage", JSONObject().apply { stage.pos.forEach { (n, p) -> put(n, JSONArray().put(p.first.toDouble()).put(p.second.toDouble())) } })
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(o.toString())
            tmp.renameTo(f)
        } catch (_: Exception) {}
    }

    companion object { const val MAX_SCENES = 36 }
}
