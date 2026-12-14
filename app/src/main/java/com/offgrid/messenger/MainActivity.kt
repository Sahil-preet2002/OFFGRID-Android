package com.offgrid.messenger

import android.Manifest
import android.app.Activity
import android.net.wifi.aware.*
import android.os.Handler
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.*
import java.util.UUID

class MainActivity : Activity() {
    private val ink = Color.rgb(18, 18, 18)
    private val muted = Color.rgb(115, 115, 115)
    private val line = Color.rgb(232, 232, 232)
    private lateinit var store: RelayStore
    private lateinit var router: MeshRouter
    private lateinit var nodeId: String
    private lateinit var deviceList: LinearLayout
    private lateinit var selectedLabel: TextView
    private lateinit var composer: EditText
    private lateinit var status: TextView
    private var awareManager: WifiAwareManager? = null
    private var awareSession: WifiAwareSession? = null
    private var publishSession: PublishDiscoverySession? = null
    private var subscribeSession: SubscribeDiscoverySession? = null
    private val mainHandler = Handler(mainLooper)
    private val peers = linkedMapOf<String, PeerHandle>()
    private var selectedPeer: String? = null

    private val publishCallback = object : DiscoverySessionCallback() {
        override fun onPublishStarted(session: PublishDiscoverySession) {
            publishSession = session
            runOnUiThread { status.text = "Wi-Fi mesh active · finding nearby phones…" }
        }
        override fun onSessionConfigFailed() {
            runOnUiThread { status.text = "Wi-Fi Aware publish failed. Check Wi-Fi and device support." }
        }
    }

    private val subscribeCallback = object : DiscoverySessionCallback() {
        override fun onSubscribeStarted(session: SubscribeDiscoverySession) {
            subscribeSession = session
            runOnUiThread { status.text = "Wi-Fi mesh active · scanning nearby phones…" }
        }
        override fun onServiceDiscovered(
            peerHandle: PeerHandle,
            serviceSpecificInfo: ByteArray?,
            matchFilter: List<ByteArray>?
        ) {
            val peerId = serviceSpecificInfo?.toString(Charsets.UTF_8)?.takeIf { it.isNotBlank() }
                ?: ("OFFGRID-" + peerHandle.hashCode().toString(16))
            if (peerId == nodeId) return
            runOnUiThread {
                peers[peerId] = peerHandle
                renderPeers()
                status.text = "Wi-Fi Aware · " + peers.size + " nearby device(s)"
            }
        }
        override fun onSessionConfigFailed() {
            runOnUiThread { status.text = "Wi-Fi Aware scan failed. Try toggling Wi-Fi." }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = RelayStore(this)
        nodeId = getSharedPreferences("offgrid", MODE_PRIVATE).getString("node_id", null)
            ?: UUID.randomUUID().toString().take(8).also {
                getSharedPreferences("offgrid", MODE_PRIVATE).edit().putString("node_id", it).apply()
            }
        router = MeshRouter(nodeId, store)
        buildUi()
        startDiscoveryWhenAllowed()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun label(value: String, size: Float, color: Int = ink, bold: Boolean = false) =
        TextView(this).apply {
            text = value; textSize = size; setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(dp(22), dp(28), dp(22), dp(18))
        }
        root.addView(label("OFFGRID", 28f, ink, true))
        root.addView(label("Private messages. No internet required.", 13f, muted).apply {
            setPadding(0, dp(3), 0, dp(24))
        })
        root.addView(label("NEARBY DEVICES", 11f, muted, true))
        status = label("Starting nearby discovery…", 13f, muted)
        root.addView(status.apply { setPadding(0, dp(8), 0, dp(10)) })
        deviceList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(deviceList)
        selectedLabel = label("Select a nearby device to start", 13f, muted)
        root.addView(selectedLabel.apply { setPadding(0, dp(22), 0, dp(8)) })
        composer = EditText(this).apply {
            hint = "Write a message"
            setTextColor(ink); setHintTextColor(muted); textSize = 16f
            maxLines = 3
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(247,247,247)); cornerRadius = dp(12).toFloat()
            }
        }
        root.addView(composer, LinearLayout.LayoutParams(-1, dp(94)))
        val send = Button(this).apply {
            text = "Send"; isAllCaps = false; setTextColor(Color.WHITE)
            backgroundTintList = android.content.res.ColorStateList.valueOf(ink)
            setOnClickListener { sendMessage() }
        }
        root.addView(send, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(10) })
        root.addView(label("Wi-Fi Aware discovery prototype. Message transfer and background mesh relay are still being built.", 11f, muted).apply {
            setPadding(0, dp(20), 0, 0)
        })
        setContentView(root)
    }

    private fun requiredPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun startDiscoveryWhenAllowed() {
        val missing = requiredPermissions().filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 41)
        else startDiscovery()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 41 && grantResults.isNotEmpty() &&
            grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            startDiscovery()
        } else status.text = "Nearby Wi-Fi permission is required."
    }

    @Suppress("MissingPermission")
    private fun startDiscovery() {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE)) {
            status.text = "This phone does not support Wi-Fi Aware. Bluetooth is not used."
            return
        }
        awareManager = getSystemService(Context.WIFI_AWARE_SERVICE) as? WifiAwareManager
        val manager = awareManager
        if (manager == null || !manager.isAvailable) {
            status.text = "Wi-Fi Aware is unavailable. Turn on Wi-Fi and check device support."
            return
        }
        try {
            manager.attach(object : AttachCallback() {
                override fun onAttached(session: WifiAwareSession) {
                    awareSession = session
                    val info = nodeId.toByteArray(Charsets.UTF_8)
                    val publishConfig = PublishConfig.Builder()
                        .setServiceName("offgrid-mesh-v1")
                        .setServiceSpecificInfo(info)
                        .build()
                    val subscribeConfig = SubscribeConfig.Builder()
                        .setServiceName("offgrid-mesh-v1")
                        .build()
                    session.publish(publishConfig, publishCallback, mainHandler)
                    session.subscribe(subscribeConfig, subscribeCallback, mainHandler)
                }
                override fun onAttachFailed() {
                    runOnUiThread { status.text = "Could not start Wi-Fi Aware. Check Wi-Fi and permissions." }
                }
            }, mainHandler)
        } catch (e: Exception) {
            status.text = "Wi-Fi Aware could not start: " + e.javaClass.simpleName
        }
    }

    private fun renderPeers() {
        deviceList.removeAllViews()
        if (peers.isEmpty()) {
            deviceList.addView(label("No nearby devices found yet", 14f, muted).apply {
                setPadding(0, dp(10), 0, dp(10))
            })
            return
        }
        peers.keys.forEach { id ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, dp(12))
                setOnClickListener {
                    selectedPeer = id
                    selectedLabel.text = "Message to $id"
                    renderPeers()
                }
            }
            val name = label("OFFGRID · $id", 15f, ink, id == selectedPeer)
            item.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
            item.addView(label(if (id == selectedPeer) "SELECTED" else "NEARBY", 10f, muted, true))
            deviceList.addView(item)
            val divider = android.view.View(this).apply { setBackgroundColor(line) }
            deviceList.addView(divider, LinearLayout.LayoutParams(-1, dp(1)))
        }
    }

    private fun sendMessage() {
        val target = selectedPeer
        val body = composer.text.toString().trim()
        if (target == null || body.isBlank()) {
            Toast.makeText(this, "Pehle nearby device select karo aur message likho.", Toast.LENGTH_SHORT).show()
            return
        }
        router.createMessage(target, body)
        composer.text.clear()
        Toast.makeText(this, "Saved locally. Live message transfer is not connected yet.", Toast.LENGTH_LONG).show()
    }

    @Suppress("MissingPermission")
    override fun onDestroy() {
        publishSession?.close()
        subscribeSession?.close()
        awareSession?.close()
        store.close()
        super.onDestroy()
    }
}
