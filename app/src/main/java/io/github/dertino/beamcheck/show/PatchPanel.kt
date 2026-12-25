package io.github.dertino.beamcheck.show

import android.app.Activity
import android.app.AlertDialog
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView

/**
 * Patch page: which devices hang where. Same files as the DMX Bridge plugin – fixtures from the
 * built-in QLC+ library, own fixtures and generic templates; patches can be imported.
 */
class PatchPanel(
    private val act: Activity,
    private val store: ConfigStore,
    private val onChanged: (String) -> Unit,
    private val requestImport: () -> Unit,
    private val onOutputs: () -> Unit,
) {
    private val d = act.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()

    val root = ScrollView(act)
    private val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(4), dp(12), dp(24)) }
    private val list = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
    private val msgView = TextView(act).apply { textSize = 12f; setTextColor(0xFFFF8A65.toInt()); setPadding(0, dp(6), 0, dp(6)) }
    private val patchBtn = Button(act).apply { textSize = 16f; Keys.style(this) }

    var patchName = ""
        private set
    private var show: LoadedShow? = null

    init {
        root.addView(box)
        val top = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        patchBtn.setOnClickListener { pickPatch() }
        top.addView(patchBtn, LinearLayout.LayoutParams(0, dp(50), 1f))
        top.addView(btn(tr("Importieren …", "Import …")) { requestImport() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(50)).apply { marginStart = dp(8) })
        top.addView(btn(tr("+ Gerät", "+ Fixture"), true) { addFixture() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(50)).apply { marginStart = dp(8) })
        box.addView(top)
        box.addView(TextView(act).apply {
            text = tr("Importiert werden Patches und Fixtures vom DMX-Bridge-Plugin (.dmxpatch, .fixture, ganzer Ordner als .zip) und QLC+ (.qxw, .qxf).",
                "Imports patches and fixtures from the DMX Bridge plugin (.dmxpatch, .fixture, the whole folder as .zip) and QLC+ (.qxw, .qxf).")
            textSize = 12f; alpha = 0.55f; setPadding(0, dp(8), 0, dp(4))
        })
        box.addView(msgView)
        box.addView(list)
    }

    private fun btn(t: String, lit: Boolean = false, onClick: () -> Unit) = Button(act).apply {
        text = t; textSize = 15f; minHeight = 0; minimumHeight = 0; setPadding(dp(16), 0, dp(16), 0)
        Keys.style(this, lit); setOnClickListener { onClick() }
    }

    /** A patch line as a card you can tap, with an edit key on the right. */
    private fun card(onClick: () -> Unit) = LinearLayout(act).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), dp(10), dp(10), dp(10))
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = 8f * d; setColor(0xFF262A30.toInt()); setStroke(dp(1), 0xFF3C434D.toInt())
        }
        isClickable = true; isFocusable = true
        foreground = android.util.TypedValue().let { tv -> act.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true); act.getDrawable(tv.resourceId) }
        setOnClickListener { onClick() }
    }

    private fun editKey(onClick: () -> Unit) = Button(act).apply {
        text = "✎"; textSize = 18f; minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        Keys.style(this); setOnClickListener { onClick() }
    }

    private fun cardLp() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }

    private fun label(name: String) = if (name.isEmpty()) tr("Standard-Patch", "Default patch") else name

    fun setShow(name: String, s: LoadedShow?) {
        patchName = name
        show = s
        patchBtn.text = "Patch: ${label(name)} ▾"
        msgView.text = s?.messages?.take(8)?.joinToString("\n").orEmpty()
        msgView.visibility = if (msgView.text.isEmpty()) View.GONE else View.VISIBLE
        list.removeAllViews()
        val doc = s?.doc ?: return
        if (doc.entries.isEmpty()) {
            list.addView(TextView(act).apply {
                text = tr("Noch leer. Mit „+ Gerät“ aus der Bibliothek (1781 Geräte) hinzufügen oder einen Patch importieren.",
                    "Still empty. Add fixtures from the library (1781 devices) with “+ Fixture” or import a patch.")
                alpha = 0.7f; setPadding(0, dp(12), 0, 0)
            })
        }
        for ((i, e) in doc.entries.withIndex()) {
            val fx = s.fixtures.filter { it.entry == i }
            val chans = fx.firstOrNull()?.channels?.size ?: 0
            val first = fx.firstOrNull()?.address ?: e.address
            val last = fx.lastOrNull()?.let { it.address + it.channels.size - 1 } ?: e.address
            val row = card { editEntry(i) }
            val t = TextView(act).apply {
                text = buildString {
                    append(e.name); if (e.count > 1) append("  ×").append(e.count)
                    append("\n").append(fx.firstOrNull()?.typeName ?: e.fixture)
                    fx.firstOrNull()?.modeName?.let { if (it != "Standard") append(" · ").append(it) }
                    append(" · $chans ch · U${e.universe} · DMX $first–$last")
                }
                textSize = 15f; setLineSpacing(0f, 1.1f)
            }
            row.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(editKey { editEntry(i) }, LinearLayout.LayoutParams(dp(52), dp(48)))
            list.addView(row, cardLp())
        }
        groupsSection(s)
        outputsSection(s)
    }

    // ------------------------------------------------------------------ groups

    /** Groups: one card each with its members; + Group; tap = rename / members / delete. */
    private fun groupsSection(s: LoadedShow) {
        val doc = s.doc
        val head = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(18), 0, dp(2)) }
        head.addView(TextView(act).apply { text = tr("GRUPPEN", "GROUPS"); textSize = 12f; alpha = 0.6f },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(btn(tr("+ Gruppe", "+ Group")) { editGroup(-1) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(46)))
        list.addView(head)
        list.addView(TextView(act).apply {
            text = tr("Gruppen erscheinen auf der Show-Seite neben den Geräten. Antippen = Name und Mitglieder ändern.",
                "Groups show up on the Show page next to the fixtures. Tap = change name and members.")
            textSize = 12f; alpha = 0.5f
        })
        if (doc.groups.isEmpty()) {
            list.addView(TextView(act).apply { text = tr("Noch keine Gruppen.", "No groups yet."); alpha = 0.6f; setPadding(0, dp(8), 0, 0) })
            return
        }
        for ((gi, g) in doc.groups.withIndex()) {
            val members = s.fixtures.filter { f -> inGroup(g, doc, f) }
            list.addView(card { editGroup(gi) }.apply {
                addView(TextView(act).apply {
                    text = g.name + "\n" + (if (members.isEmpty()) tr("– leer –", "– empty –") else members.joinToString(", ") { it.name })
                    textSize = 15f; setLineSpacing(0f, 1.1f)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(editKey { editGroup(gi) }, LinearLayout.LayoutParams(dp(52), dp(48)))
            }, cardLp())
        }
    }

    private fun inGroup(g: Group, doc: PatchDoc, f: PatchedFixture): Boolean {
        val e = doc.entries.getOrNull(f.entry) ?: return false
        return g.members.any { m -> m.entry.equals(e.name, true) && (m.instances.isEmpty() || (f.instance + 1) in m.instances) }
    }

    /** New (gi = -1) or existing group: name and members as tick boxes, one per device. */
    private fun editGroup(gi: Int) {
        val s = show ?: return
        val doc = s.doc
        val g = doc.groups.getOrNull(gi)
        val fx = s.fixtures
        if (fx.isEmpty()) { toast(tr("Erst Geräte patchen.", "Patch some fixtures first.")); return }
        val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val name = EditText(act).apply {
            hint = tr("Name, z. B. Links, Front, Movers", "Name, e.g. Left, Front, Movers")
            setText(g?.name ?: ""); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        box.addView(name)
        box.addView(TextView(act).apply { text = tr("Mitglieder", "Members"); alpha = 0.7f; setPadding(0, dp(10), 0, dp(4)) })
        val checks = fx.map { f ->
            android.widget.CheckBox(act).apply {
                text = f.name; textSize = 16f
                isChecked = g != null && inGroup(g, doc, f)
                box.addView(this)
            }
        }
        val dlg = AlertDialog.Builder(act).setTitle(if (g == null) tr("Neue Gruppe", "New group") else g.name)
            .setView(ScrollView(act).apply { addView(box) })
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val n = name.text.toString().trim().ifEmpty { g?.name ?: tr("Gruppe", "Group") + " ${doc.groups.size + 1}" }
                // members per patch line: whole line when all its devices are ticked, else the device numbers
                val members = ArrayList<GroupMember>()
                for ((ei, e) in doc.entries.withIndex()) {
                    val mine = fx.withIndex().filter { (_, f) -> f.entry == ei }
                    val on = mine.filter { (k, _) -> checks[k].isChecked }.map { (_, f) -> f.instance + 1 }
                    if (on.isEmpty()) continue
                    members.add(GroupMember(e.name, 1, if (on.size == mine.size) emptyList() else on))
                }
                if (g == null) doc.groups.add(Group(n, members)) else { g.name = n; g.members = members }
                save(doc)
            }
            .setNegativeButton(android.R.string.cancel, null)
        if (g != null) dlg.setNeutralButton(tr("Löschen", "Delete")) { _, _ -> doc.groups.removeAt(gi); save(doc) }
        dlg.show()
    }

    // ------------------------------------------------------------------ outputs

    private fun outputsSection(s: LoadedShow) {
        val outs = store.readOutputs()
        val unis = (s.universes + outs.keys).distinct().sorted()
        if (unis.isEmpty()) return
        list.addView(TextView(act).apply {
            text = tr("AUSGÄNGE", "OUTPUTS"); textSize = 12f; alpha = 0.6f; setPadding(0, dp(18), 0, dp(2))
        })
        list.addView(TextView(act).apply {
            text = tr("Ohne Eintrag geht ein Universum an das Ziel aus den Einstellungen (Broadcast oder Ziel-IP).",
                "Without an entry a universe goes to the target from the settings (broadcast or target IP).")
            textSize = 12f; alpha = 0.5f
        })
        for (u in unis) {
            val v = outs[u]
            val txt = when {
                v == null -> tr("Standard (Einstellungen)", "Default (settings)")
                v == "off" -> tr("aus", "off")
                v.startsWith("artnet ") -> "Art-Net → " + v.removePrefix("artnet ").trim()
                v == "artnet" -> tr("Standard (Einstellungen)", "Default (settings)")
                else -> "$v – " + tr("geht auf Android nicht, Standard", "not on Android, default")
            }
            list.addView(card { editOutput(u, v) }.apply {
                addView(TextView(act).apply { text = tr("Universum", "Universe") + " $u"; textSize = 15f }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(TextView(act).apply { text = txt; textSize = 15f; setPadding(0, 0, dp(10), 0) })
                addView(editKey { editOutput(u, v) }, LinearLayout.LayoutParams(dp(52), dp(48)))
            }, cardLp())
        }
    }

    private fun editOutput(u: Int, cur: String?) {
        val labels = arrayOf(tr("Standard (Einstellungen)", "Default (settings)"), tr("An eine IP-Adresse …", "To an IP address …"), tr("Aus", "Off"))
        AlertDialog.Builder(act).setTitle(tr("Ausgang Universum", "Output universe") + " $u").setItems(labels) { _, w ->
            val m = store.readOutputs().toMutableMap()
            when (w) {
                0 -> { m.remove(u); store.writeOutputs(m); onOutputs(); onChanged(patchName) }
                2 -> { m[u] = "off"; store.writeOutputs(m); onOutputs(); onChanged(patchName) }
                else -> askName(tr("IP-Adresse (z. B. 192.168.1.50)", "IP address (e.g. 192.168.1.50)"),
                    cur?.removePrefix("artnet")?.trim()?.takeIf { it.isNotEmpty() && it != "off" } ?: "") { ip ->
                    val ok = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(ip) && ip.split('.').all { it.toInt() <= 255 }
                    if (!ok) { toast(tr("Keine gültige IP-Adresse", "Not a valid IP address")); return@askName }
                    m[u] = "artnet $ip"; store.writeOutputs(m); onOutputs(); onChanged(patchName)
                }
            }
        }.show()
    }

    // ------------------------------------------------------------------ patches

    private fun pickPatch() {
        val names = store.listPatches()
        val labels = names.map { label(it) } + listOf(tr("+ Neuer Patch …", "+ New patch …")) +
            (if (patchName.isNotEmpty()) listOf(tr("„${label(patchName)}“ löschen", "Delete “${label(patchName)}”")) else emptyList())
        AlertDialog.Builder(act).setTitle("Patch").setItems(labels.toTypedArray()) { _, w ->
            when {
                w < names.size -> onChanged(names[w])
                w == names.size -> askName(tr("Neuer Patch", "New patch"), "") { n ->
                    val clean = store.sanitizePatchName(n)
                    if (clean.isNotEmpty()) { store.writePatch(clean, PatchDoc()); onChanged(clean) }
                }
                else -> AlertDialog.Builder(act).setMessage(tr("Patch „${label(patchName)}“ löschen?", "Delete patch “${label(patchName)}”?"))
                    .setPositiveButton(tr("Löschen", "Delete")) { _, _ -> store.deletePatch(patchName); onChanged("") }
                    .setNegativeButton(android.R.string.cancel, null).show()
            }
        }.show()
    }

    private fun askName(title: String, initial: String, ok: (String) -> Unit) {
        val e = EditText(act).apply { setText(initial); inputType = InputType.TYPE_CLASS_TEXT }
        AlertDialog.Builder(act).setTitle(title).setView(e)
            .setPositiveButton(android.R.string.ok) { _, _ -> ok(e.text.toString().trim()) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun save(doc: PatchDoc) { store.writePatch(patchName, doc); onChanged(patchName) }

    // ------------------------------------------------------------------ add / edit

    private class Choice(val id: String, val title: String, val sub: String, val lib: Library.Entry?) {
        override fun toString() = if (sub.isEmpty()) title else "$title\n$sub"
    }

    /** Search: own fixtures and templates first, then the QLC+ library. */
    private fun addFixture() = pickFixture(tr("Gerät hinzufügen", "Add fixture")) { id, type ->
        entryDialog(null, PatchEntry(type.name.take(30), id, 0, 1), type)
    }

    /** Fixture search (own / templates / QLC+ library); [onPicked] gets its id and type. */
    fun pickFixture(title: String, onPicked: (String, FixtureType) -> Unit) {
        val layout = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), 0) }
        val search = EditText(act).apply { hint = tr("Suchen: Hersteller, Modell, Typ …", "Search: manufacturer, model, type …"); inputType = InputType.TYPE_CLASS_TEXT }
        val status = TextView(act).apply { textSize = 12f; alpha = 0.6f }
        val lv = ListView(act)
        val adapter = ArrayAdapter<Choice>(act, android.R.layout.simple_list_item_1, ArrayList())
        lv.adapter = adapter
        layout.addView(search); layout.addView(status)
        layout.addView(lv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(360)))
        val own = store.ownTypes().map { (id, ft) -> Choice(id, ft.name, tr("Eigenes / Vorlage", "Own / template"), null) }
        var lib: Library? = null
        fun refresh() {
            val q = search.text.toString().trim().lowercase()
            val words = q.split(Regex("\\s+")).filter { it.isNotEmpty() }
            val items = ArrayList<Choice>()
            items.addAll(own.filter { c -> words.all { c.title.lowercase().contains(it) || c.id.contains(it) } })
            lib?.let { l -> l.search(q, 200).forEach { e -> items.add(Choice(Library.LIB_PREFIX + e.slug, e.title, e.kind, e)) } }
            adapter.clear(); adapter.addAll(items)
            status.text = if (lib == null) tr("Bibliothek wird geladen …", "Loading library …") else "${items.size} " + tr("Treffer", "results")
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = refresh()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        val dialog = AlertDialog.Builder(act).setTitle(title).setView(layout)
            .setNegativeButton(android.R.string.cancel, null).create()
        lv.setOnItemClickListener { _, _, pos, _ ->
            val c = adapter.getItem(pos) ?: return@setOnItemClickListener
            dialog.dismiss()
            val type = try {
                if (c.lib != null) lib!!.type(c.lib) else store.ownTypes()[c.id]
            } catch (e: Exception) { null }
            if (type == null) { toast(tr("Gerät nicht lesbar", "Could not read this fixture")); return@setOnItemClickListener }
            onPicked(c.id, type)
        }
        dialog.show()
        refresh()
        Thread {
            val l = try { Library.get(act) } catch (e: Exception) { null }
            act.runOnUiThread { lib = l; if (l == null) status.text = tr("Bibliothek nicht ladbar", "Library could not be loaded") else refresh() }
        }.start()
    }

    private fun typeOf(e: PatchEntry): FixtureType? = try {
        store.ownTypes()[e.fixture] ?: if (e.fixture.startsWith(Library.LIB_PREFIX)) {
            val l = Library.get(act); l.bySlug(e.fixture.removePrefix(Library.LIB_PREFIX))?.let { l.type(it) }
        } else null
    } catch (_: Exception) { null }

    private fun editEntry(i: Int) {
        val doc = show?.doc ?: return
        val e = doc.entries.getOrNull(i) ?: return
        Thread {
            val t = typeOf(e)
            act.runOnUiThread { entryDialog(i, e.copy(), t) }
        }.start()
    }

    /** First free address in [universe] for [len] channels, after everything patched. */
    private fun nextFree(universe: Int, len: Int, skip: Int?): Int {
        val s = show ?: return 1
        val used = BooleanArray(513)
        s.fixtures.filter { it.universe == universe && it.entry != skip }.forEach { f ->
            for (a in f.address until f.address + f.channels.size) if (a in 1..512) used[a] = true
        }
        var a = 1
        while (a + len - 1 <= 512) {
            if ((a until a + len).none { used[it] }) return a
            a++
        }
        return 1
    }

    private fun entryDialog(index: Int?, e: PatchEntry, type: FixtureType?) {
        val doc = show?.doc ?: PatchDoc()
        val layout = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), 0) }
        fun field(label: String, value: String, number: Boolean): EditText {
            layout.addView(TextView(act).apply { text = label; alpha = 0.7f; setPadding(0, dp(8), 0, 0) })
            return EditText(act).apply {
                setText(value); inputType = if (number) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT
            }.also { layout.addView(it) }
        }
        layout.addView(TextView(act).apply { text = type?.name ?: e.fixture; textSize = 15f })
        val modes = type?.modes.orEmpty()
        var mode = type?.pickMode(e.mode) ?: modes.firstOrNull()
        val modeBtn = Button(act).apply { isAllCaps = false }
        fun modeText() { modeBtn.text = "${tr("Modus", "Mode")}: ${mode?.name ?: "–"} (${mode?.channels?.size ?: 0} ch) ▾" }
        modeText()
        modeBtn.setOnClickListener {
            AlertDialog.Builder(act).setItems(modes.map { "${it.name} (${it.channels.size} ch)" }.toTypedArray()) { _, w -> mode = modes[w]; modeText() }.show()
        }
        if (modes.size > 1) layout.addView(modeBtn)
        val name = field("Name", e.name, false)
        val count = field(tr("Anzahl gleicher Geräte", "Number of identical devices"), e.count.toString(), true)
        val uni = field(tr("Universum (Art-Net, ab 0)", "Universe (Art-Net, from 0)"), e.universe.toString(), true)
        val len = mode?.channels?.size ?: 1
        val addr = field(tr("Startadresse (1–512)", "Start address (1–512)"),
            (if (index == null) nextFree(e.universe, len * e.count, null) else e.address).toString(), true)
        val b = AlertDialog.Builder(act).setTitle(if (index == null) tr("Gerät hinzufügen", "Add fixture") else tr("Gerät bearbeiten", "Edit fixture"))
            .setView(ScrollView(act).apply { addView(layout) })
            .setPositiveButton(android.R.string.ok) { _, _ ->
                e.name = name.text.toString().trim().ifEmpty { e.name }
                e.count = count.text.toString().toIntOrNull()?.coerceIn(1, 512) ?: 1
                e.universe = uni.text.toString().toIntOrNull()?.coerceIn(0, 32767) ?: 0
                e.address = addr.text.toString().toIntOrNull()?.coerceIn(1, 512) ?: 1
                e.mode = if (modes.size > 1) mode?.name else e.mode
                if (index == null) doc.entries.add(e) else {
                    // renamed: groups follow the new name
                    val old = doc.entries[index].name
                    if (!old.equals(e.name, true)) doc.groups.forEach { g ->
                        g.members = g.members.map { m -> if (m.entry.equals(old, true)) m.copy(entry = e.name) else m }
                    }
                    doc.entries[index] = e
                }
                save(doc)
            }
            .setNegativeButton(android.R.string.cancel, null)
        if (index != null) b.setNeutralButton(tr("Löschen", "Delete")) { _, _ ->
            val gone = doc.entries.removeAt(index).name
            // take it out of the groups too
            doc.groups.forEach { g -> g.members = g.members.filterNot { it.entry.equals(gone, true) } }
            save(doc)
        }
        b.show()
    }

    private fun toast(t: String) = android.widget.Toast.makeText(act, t, android.widget.Toast.LENGTH_LONG).show()
}
