package io.github.dertino.beamcheck

import android.app.Activity
import android.os.Bundle
import android.text.Editable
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
    private val rows = mutableListOf<ChannelRow>()

    private lateinit var rowsContainer: LinearLayout
    private lateinit var universeEdit: EditText
    private lateinit var targetEdit: EditText
    private lateinit var targetText: TextView
    private lateinit var sendSwitch: Switch

    private val prefs by lazy { getSharedPreferences("state", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        rowsContainer = findViewById(R.id.rowsContainer)
        universeEdit = findViewById(R.id.universeEdit)
        targetEdit = findViewById(R.id.targetEdit)
        targetText = findViewById(R.id.targetText)
        sendSwitch = findViewById(R.id.sendSwitch)

        sender.onError = { message, fatal ->
            runOnUiThread {
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                if (fatal) sendSwitch.isChecked = false
            }
        }

        universeEdit.addTextChangedListener(watcher { sender.universe = parseUniverse() })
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

        restoreState()
    }

    override fun onResume() {
        super.onResume()
        updateTarget()
    }

    override fun onStop() {
        super.onStop()
        // Never keep sending in the background.
        sendSwitch.isChecked = false
        saveState()
    }

    override fun onDestroy() {
        sender.stop()
        super.onDestroy()
    }

    // --- Sending -----------------------------------------------------------

    private fun startSending() {
        if (!updateTarget()) {
            sendSwitch.isChecked = false
            return
        }
        sender.universe = parseUniverse()
        pushDmx()
        sender.start()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun stopSending() {
        sender.stop()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /** Resolves the destination; returns false if there is nothing to send to. */
    private fun updateTarget(): Boolean {
        val local = NetUtil.findLocalNetwork(this)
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

    private fun parseUniverse(): Int =
        universeEdit.text.toString().toIntOrNull()?.coerceIn(0, ArtNetSender.MAX_UNIVERSE) ?: 0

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
            .apply()
    }

    private fun restoreState() {
        universeEdit.setText(prefs.getString(KEY_UNIVERSE, "0"))
        targetEdit.setText(prefs.getString(KEY_TARGET, ""))
        val saved = prefs.getString(KEY_ROWS, "1:0").orEmpty()
        for (entry in saved.split(",")) {
            val parts = entry.split(":")
            val ch = parts.getOrNull(0)?.toIntOrNull() ?: continue
            val value = parts.getOrNull(1)?.toIntOrNull() ?: 0
            addRow(ch, value)
        }
        if (rows.isEmpty()) addRow(1, 0)
        sender.universe = parseUniverse()
        pushDmx()
    }

    private fun watcher(onChange: () -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) = onChange()
    }

    companion object {
        private const val KEY_UNIVERSE = "universe"
        private const val KEY_TARGET = "target"
        private const val KEY_ROWS = "rows"
    }
}
