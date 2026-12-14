package com.offgrid.messenger

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.UUID

class MainActivity : Activity() {
    private val bg = Color.rgb(8, 15, 27)
    private val panel = Color.rgb(18, 29, 46)
    private val panel2 = Color.rgb(24, 39, 59)
    private val mint = Color.rgb(67, 224, 170)
    private val white = Color.rgb(238, 245, 250)
    private val muted = Color.rgb(145, 163, 182)
    private lateinit var store: RelayStore
    private lateinit var router: MeshRouter
    private lateinit var messages: LinearLayout
    private lateinit var destination: EditText
    private lateinit var composer: EditText
    private lateinit var nodeId: String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = RelayStore(this)
        nodeId = getSharedPreferences("offgrid", MODE_PRIVATE).getString("node_id", null)
            ?: UUID.randomUUID().toString().take(8).also {
                getSharedPreferences("offgrid", MODE_PRIVATE).edit().putString("node_id", it).apply()
            }
        router = MeshRouter(nodeId, store)
        buildUi()
        refreshMessages()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun rounded(color: Int, radius: Int = 18): GradientDrawable =
        GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = value; textSize = size; setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(panel)
        setPadding(dp(18), dp(16), dp(18), dp(16))
    }

    private fun button(label: String, fill: Int, ink: Int = Color.BLACK): Button =
        Button(this).apply {
            text = label; textSize = 14f; isAllCaps = false
            setTextColor(ink); background = rounded(fill, 14)
            stateListAnimator = null; minimumHeight = dp(48)
            setPadding(dp(16), 0, dp(16), 0)
        }

    private fun field(hintText: String): EditText = EditText(this).apply {
        hint = hintText; setHintTextColor(muted); setTextColor(white); textSize = 15f
        background = rounded(panel2, 13); setPadding(dp(14), dp(12), dp(14), dp(12))
        minHeight = dp(50); singleLine = true
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg) }
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(28))
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; orientation = LinearLayout.HORIZONTAL }
        val logo = TextView(this).apply {
            text = "O"; textSize = 25f; gravity = Gravity.CENTER; setTextColor(bg)
            typeface = Typeface.DEFAULT_BOLD; background = rounded(mint, 15)
        }
        top.addView(logo, LinearLayout.LayoutParams(dp(48), dp(48)))
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
        brand.addView(text("OFFGRID", 23f, white, true))
        brand.addView(text("MESSAGES WITHOUT BORDERS", 10f, muted, true))
        top.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(text("●  MESH CORE", 10f, mint, true).apply {
            background = rounded(Color.rgb(17, 54, 52), 20); setPadding(dp(11), dp(8), dp(11), dp(8))
        })
        content.addView(top)

        val hero = card().apply {
            background = rounded(Color.rgb(17, 48, 53), 22)
            setPadding(dp(19), dp(19), dp(19), dp(18))
        }
        hero.addView(text("Your messages can travel.", 21f, white, true))
        hero.addView(text("Phones become relay points. A message can move from A → B → C when devices meet.", 13f, Color.rgb(180, 215, 210)).apply {
            setPadding(0, dp(7), 0, dp(15))
        })
        val nodeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        nodeRow.addView(text("THIS DEVICE", 10f, Color.rgb(180, 215, 210), true))
        nodeRow.addView(text("  •  $nodeId", 12f, mint, true))
        hero.addView(nodeRow)
        content.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(22) })

        val network = card()
        network.addView(text("NETWORK STATUS", 11f, muted, true))
        val statusRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val state = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        state.addView(text("0 relay links", 19f, white, true))
        state.addView(text("Radio transport is not connected yet", 12f, muted).apply { setPadding(0, dp(4), 0, 0) })
        statusRow.addView(state, LinearLayout.LayoutParams(0, -2, 1f))
        statusRow.addView(text("OFFLINE", 10f, mint, true).apply {
            background = rounded(Color.rgb(17, 54, 52), 20); setPadding(dp(12), dp(8), dp(12), dp(8))
        })
        network.addView(statusRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        content.addView(network, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(13) })

        val compose = card()
        compose.addView(text("NEW MESSAGE", 11f, muted, true))
        destination = field("Destination node ID")
        compose.addView(destination, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        composer = field("Write a message…")
        compose.addView(composer, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(9) })
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val send = button("Queue message  →", mint)
        send.setOnClickListener { queueMessage(false) }
        actions.addView(send, LinearLayout.LayoutParams(0, dp(50), 1f))
        val sos = button("SOS", Color.rgb(112, 42, 55), Color.WHITE)
        sos.setOnClickListener { queueMessage(true) }
        actions.addView(sos, LinearLayout.LayoutParams(dp(84), dp(50)).apply { leftMargin = dp(9) })
        compose.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        content.addView(compose, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(13) })

        val titleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        titleRow.addView(text("MESSAGE ACTIVITY", 12f, white, true), LinearLayout.LayoutParams(0, -2, 1f))
        titleRow.addView(text("Stored on this phone", 11f, muted))
        content.addView(titleRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(23); bottomMargin = dp(10) })
        messages = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(messages)
        content.addView(text("Privacy-first by design • Relay phones forward packets, not conversations.", 11f, muted).apply {
            gravity = Gravity.CENTER; setPadding(dp(8), dp(22), dp(8), 0)
        })
        scroll.addView(content)
        root.addView(scroll)
        setContentView(root)
    }

    private fun queueMessage(isSos: Boolean) {
        val body = if (isSos) "SOS: I need assistance. Please relay this message." else composer.text.toString().trim()
        val target = if (isSos) "SOS-BROADCAST" else destination.text.toString().trim()
        if (body.isBlank() || target.isBlank()) {
            Toast.makeText(this, "Destination aur message likho.", Toast.LENGTH_SHORT).show()
            return
        }
        router.createMessage(target, body)
        composer.text.clear()
        refreshMessages()
        Toast.makeText(this, "Saved in offline queue. Nearby radio relay is not active yet.", Toast.LENGTH_LONG).show()
    }

    private fun refreshMessages() {
        if (!::messages.isInitialized) return
        messages.removeAllViews()
        val items = store.recent()
        if (items.isEmpty()) {
            val empty = card()
            empty.addView(text("No messages yet", 16f, white, true))
            empty.addView(text("Your offline message queue will appear here.", 12f, muted).apply { setPadding(0, dp(5), 0, 0) })
            messages.addView(empty)
            return
        }
        items.forEach { item ->
            val bubble = card().apply { background = rounded(panel2, 16) }
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(text("TO  ${item.destination}", 10f, mint, true), LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(text(item.status, 9f, muted, true))
            bubble.addView(row)
            bubble.addView(text(item.body, 14f, white).apply { setPadding(0, dp(9), 0, dp(5)) })
            bubble.addView(text("Queued locally  •  ${item.id.take(8)}", 10f, muted))
            messages.addView(bubble, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
        }
    }

    override fun onDestroy() {
        store.close()
        super.onDestroy()
    }
}
