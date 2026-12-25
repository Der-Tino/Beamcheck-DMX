package io.github.dertino.beamcheck.show

import android.app.Activity
import android.app.AlertDialog
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Short explanations for the Show page: how it works and what each effect does. */
object Help {
    enum class Topic { GENERAL, COLOUR, DIMMER, MOVE }

    private val COLOUR_DE = arrayOf(
        "Alle Farben laufen nacheinander durch. Mit Fächer bekommt jedes Gerät eine andere Farbe, Größe macht die Farben satter oder blasser.",
        "Ein Gerät nach dem anderen leuchtet in Farbe A, alle anderen in Farbe B – das Licht wandert durch die Reihe.",
        "Jedes zweite Gerät hat Farbe A, die anderen B, im Takt tauschen sie.",
        "Alle blenden weich zwischen Farbe A und B hin und her.",
        "Jedes Gerät springt im Takt auf eine zufällige Farbe aus der Palette.",
        "Eine Welle aus Farbe A läuft über die Geräte, der Rest ist B. Größe = wie breit die Welle ist.",
        "Linke Hälfte A, rechte Hälfte B – im Takt tauschen die Hälften.",
        "Auf jeden Beat blitzt Farbe A auf und klingt zu B ab. Größe = wie stark.",
    )
    private val COLOUR_EN = arrayOf(
        "All colours run through one after another. With Fan every fixture gets a different colour; Size makes them richer or paler.",
        "One fixture after the other lights in colour A, all others in colour B – the light runs along the row.",
        "Every other fixture is colour A, the rest B; they swap in time.",
        "All fade smoothly back and forth between colour A and B.",
        "Each fixture jumps to a random palette colour in time.",
        "A wave of colour A runs across the fixtures, the rest is B. Size = how wide the wave is.",
        "Left half A, right half B – the halves swap in time.",
        "On every beat colour A flashes up and decays to B. Size = how strong.",
    )
    private val DIMMER_DE = arrayOf(
        "Immer nur ein Gerät ist an, das Licht läuft durch die Reihe.",
        "Die Helligkeit schwillt weich auf und ab, mit Fächer versetzt.",
        "Auf jeden Beat hell, dann klingt es ab.",
        "Zufällige Geräte blitzen auf – Funkeln.",
        "Wie Lauflicht, aber hin und zurück.",
        "Gerade und ungerade Geräte wechseln sich ab.",
        "Wird langsam hell und fällt dann auf einmal ab (Sägezahn).",
        "Kurzer Blitz auf jeden Beat.",
    )
    private val DIMMER_EN = arrayOf(
        "Only one fixture is on at a time, the light runs along the row.",
        "Brightness swells up and down smoothly, offset by Fan.",
        "Bright on every beat, then it decays.",
        "Random fixtures flash up – sparkle.",
        "Like Chase, but back and forth.",
        "Odd and even fixtures take turns.",
        "Slowly gets brighter, then drops at once (saw tooth).",
        "Short flash on every beat.",
    )
    private val MOVE_DE = arrayOf(
        "Die Köpfe fahren Kreise.", "Die Köpfe fahren eine liegende Acht.", "Schwenk nach links und rechts.",
        "Nicken nach oben und unten.", "Die Köpfe fahren ein Quadrat ab.", "Flache Ellipse, wie ein Ballyhoo.",
        "Die Köpfe springen im Takt auf zufällige Positionen.", "Die Köpfe fächern auf und wieder zusammen.",
    )
    private val MOVE_EN = arrayOf(
        "The heads move in circles.", "The heads draw a figure 8.", "Sweep left and right.",
        "Nod up and down.", "The heads trace a square.", "Flat ellipse, like a ballyhoo.",
        "The heads jump to random positions in time.", "The heads fan out and back together.",
    )

    private fun general() = tr(
        """SZENEN
Pad antippen = Szene abrufen. ⏺ und dann ein Pad antippen speichert, was gerade läuft (überschreibt das Pad). Raster-Größe: Einstellungen. LIVE / EDIT: In LIVE geht alles sofort raus. In EDIT läuft die Ausgabe unverändert weiter – Pad antippen öffnet die Szene zum Bearbeiten (Änderungen werden gleich in ihr gespeichert), + auf einem leeren Pad legt eine neue an, lange drücken = umbenennen/löschen. „→ Live senden“ schickt den Stand raus.
SZENEN / BÜHNE: Auf der Bühne Lampen antippen wählt sie aus (rechts leuchten die Tasten mit, blau mit „1/2“ wenn nur ein Teil gewählt ist). „Anordnen“ = verschieben, gewählte Lampen wandern zusammen. „▣+ Gruppe“ macht aus den gewählten Lampen eine Gruppe.
💾 speichert die Show als TinoDMX-Datei (alles) oder als QLC+-Projekt.

SO BAUST DU EINEN LOOK
1. Unter GERÄTE wählen, welche Lampen du ändern willst (Alle, einzelne oder Gruppen – mehrere gehen). Lange drücken = nur dieses Gerät bzw. nur diese Gruppe.
2. Seite wählen: FARBE, DIMMER, BEWEGUNG oder OPTIK.
3. Farbe antippen oder einen Effekt starten. Nochmal antippen stoppt den Effekt.

EFFEKTE (FX)
Ein Effekt läuft auf den gerade gewählten Geräten. Blau leuchtende Tasten = läuft.
Für Farb-Effekte: erst „FX A“ oder „FX B“ wählen, dann eine Farbe antippen – das sind die zwei Farben, zwischen denen der Effekt wechselt.
TEMPO: wie viele Beats ein Durchlauf dauert, im Takt von TAP. 4 = ein Takt.
GRÖSSE: wie stark der Effekt ist.
FÄCHER: 0 % = alle Geräte gleich, 100 % = über die Geräte verteilt (z. B. Regenbogen über die Reihe).
Tipp: Lange auf einen Effekt drücken erklärt ihn.

TASTEN
BLACKOUT rastet ein. NEBEL, STROBE und BLINDER wirken, solange du drückst. TAP: im Takt tippen (30–300 BPM), lange drücken = BPM eingeben.
Ausgabe an/aus ist der Schalter „Senden“ oben rechts.""",
        """SCENES
Tap a pad = recall the scene. ⏺, then tap a pad, stores what is running now (overwrites the pad). Grid size: settings. LIVE / EDIT: in LIVE everything goes out at once. In EDIT the output keeps running unchanged – tap a pad to edit that scene (changes are saved into it as you go), + on an empty pad makes a new one, long-press = rename/delete. “→ Send live” puts it out.
SCENES / STAGE: tap lamps on the stage to choose them (the keys on the right light up with them, blue with “1/2” when only some are chosen). “Arrange” = move them, chosen lamps move together. “▣+ Group” makes a group of the chosen lamps.
💾 saves the show as TinoDMX file (everything) or as QLC+ project.

BUILDING A LOOK
1. Under FIXTURES choose which lights to change (All, single ones or groups – several at once work). Long-press = only this one.
2. Pick a page: COLOUR, DIMMER, MOVE or BEAM.
3. Tap a colour or start an effect. Tapping it again stops the effect.

EFFECTS (FX)
An effect runs on the fixtures chosen right now. Keys lit blue = running.
For colour effects: first choose “FX A” or “FX B”, then tap a colour – these are the two colours the effect switches between.
SPEED: how many beats one cycle lasts, in time with TAP. 4 = one bar.
SIZE: how strong the effect is.
FAN: 0 % = all fixtures the same, 100 % = spread across the fixtures (e.g. a rainbow along the row).
Tip: long-press an effect to have it explained.

KEYS
BLACKOUT latches. SMOKE, STROBE and BLINDER work while you hold them. TAP: tap in time (30–300 BPM), long-press = type the BPM.
Output on/off is the “Send” switch at the top right.""")

    private fun list(names: Array<String>, texts: Array<String>) =
        names.indices.joinToString("\n\n") { "${names[it].uppercase()}\n${texts[it]}" }

    fun text(t: Topic): Pair<String, String> = when (t) {
        Topic.GENERAL -> tr("So funktioniert Show", "How Show works") to general()
        Topic.COLOUR -> tr("Farb-Effekte", "Colour effects") to (tr("Laufen zwischen Farbe A und B (oben „FX A“ / „FX B“ wählen, dann Farbe antippen).\n\n", "Switch between colour A and B (choose “FX A” / “FX B” above, then tap a colour).\n\n") +
            list(if (Lang.de) ShowEngine.COLOR_FX_DE else ShowEngine.COLOR_FX_EN, if (Lang.de) COLOUR_DE else COLOUR_EN))
        Topic.DIMMER -> tr("Dimmer-Effekte", "Dimmer effects") to (tr("Größe = wie tief es dunkel wird.\n\n", "Size = how dark it gets.\n\n") +
            list(if (Lang.de) ShowEngine.BEAM_FX_DE else ShowEngine.BEAM_FX_EN, if (Lang.de) DIMMER_DE else DIMMER_EN))
        Topic.MOVE -> tr("Bewegungs-Effekte", "Movement effects") to (tr("Nur für Moving Heads. Größe = wie weit sie fahren.\n\n", "Moving heads only. Size = how far they move.\n\n") +
            list(if (Lang.de) ShowEngine.MOVE_FX_DE else ShowEngine.MOVE_FX_EN, if (Lang.de) MOVE_DE else MOVE_EN))
    }

    fun show(act: Activity, topic: Topic = Topic.GENERAL) {
        val d = act.resources.displayMetrics.density
        val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding((20 * d).toInt(), (8 * d).toInt(), (20 * d).toInt(), (8 * d).toInt()) }
        val (title, body) = text(topic)
        box.addView(TextView(act).apply { text = body; textSize = 15f; setLineSpacing(0f, 1.15f) })
        val b = AlertDialog.Builder(act).setTitle(title).setView(ScrollView(act).apply { addView(box) })
            .setPositiveButton(android.R.string.ok, null)
        if (topic == Topic.GENERAL) b.setNeutralButton(tr("Effekte …", "Effects …")) { _, _ -> pickFx(act) }
        else b.setNeutralButton(tr("Grundlagen", "Basics")) { _, _ -> show(act) }
        b.show()
    }

    private fun pickFx(act: Activity) {
        AlertDialog.Builder(act).setTitle(tr("Welche Effekte?", "Which effects?"))
            .setItems(arrayOf(tr("Farbe", "Colour"), "Dimmer", tr("Bewegung", "Move"))) { _, w -> show(act, Topic.values()[w + 1]) }.show()
    }

    /** Long-press on one effect key. */
    fun fx(act: Activity, page: Int, type: Int) {
        val names = when (page) { 0 -> if (Lang.de) ShowEngine.COLOR_FX_DE else ShowEngine.COLOR_FX_EN
            1 -> if (Lang.de) ShowEngine.BEAM_FX_DE else ShowEngine.BEAM_FX_EN
            else -> if (Lang.de) ShowEngine.MOVE_FX_DE else ShowEngine.MOVE_FX_EN }
        val texts = when (page) { 0 -> if (Lang.de) COLOUR_DE else COLOUR_EN
            1 -> if (Lang.de) DIMMER_DE else DIMMER_EN
            else -> if (Lang.de) MOVE_DE else MOVE_EN }
        AlertDialog.Builder(act).setTitle(names.getOrNull(type) ?: "FX")
            .setMessage(texts.getOrNull(type) ?: "")
            .setPositiveButton(android.R.string.ok, null).show()
    }
}
