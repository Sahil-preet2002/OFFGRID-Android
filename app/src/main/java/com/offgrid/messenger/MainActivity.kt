package com.offgrid.messenger

import android.Manifest
import android.app.Activity
import android.net.wifi.p2p.*
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.net.NetworkInfo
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
    private var wifiP2pManager: WifiP2pManager? = null
    private var channel: WifiP2pManager.Channel? = null
    private var receiver: BroadcastReceiver? = null
    private val peers = linkedMapOf<String, WifiP2pDevice>()
    private val mainHandler = Handler(mainLooper)
    private var selectedPeer: String? = null

    private val peerListListener = WifiP2pManager.PeerListListener { list ->
        peers.clear()
        list.deviceList.forEach { device -> peers[device.deviceAddress] = device }
        renderPeers()
        status.text = "Wi-Fi Direct · " + peers.size + " nearby device(s)"
    }

    private val connectionListener = WifiP2pManager.ConnectionInfoListener { info ->
        if (info.groupFormed) {
            status.text = if (info.isGroupOwner) "Connected · hosting local mesh link"
                else "Connected · joined local mesh link"
        }
    }

    private fun hasNearbyPermission(): Boolean =
        requiredPermissions().all {
            checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }

    private val p2pReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!hasNearbyPermission()) {
                status.text = "Nearby Wi-Fi permission is required."
                return
            }
            try {
                when (intent.action) {
                    WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                        val state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                        status.text = if (state == WifiP2pManager.WIFI_P2P_STATE_ENABLED)
                            "Wi-Fi Direct ready · searching…" else "Turn on Wi-Fi to find nearby phones."
                    }
                    WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                        val manager = wifiP2pManager ?: return
                        val activeChannel = channel ?: return
                        manager.requestPeers(activeChannel, peerListListener)
                    }
                    WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                        val manager = wifiP2pManager ?: return
                        val activeChannel = channel ?: return
                        manager.requestConnectionInfo(activeChannel, connectionListener)
                    }
                }
            } catch (e: SecurityException) {
                status.text = "Nearby Wi-Fi permission is missing. Allow it in App settings."
            } catch (e: IllegalStateException) {
                status.text = "Wi-Fi Direct is restarting. Please wait and retry."
            } catch (e: Exception) {
                status.text = "Wi-Fi Direct error: " + (e.message ?: e.javaClass.simpleName)
            }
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
        try {
            startDiscoveryWhenAllowed()
        } catch (e: Exception) {
            status.text = "Discovery error: " + (e.message ?: e.javaClass.simpleName)
        }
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
        root.addView(label("Wi-Fi Direct discovery. Direct message transport and multi-hop relay are being built.", 11f, muted).apply {
            setPadding(0, dp(20), 0, 0)
        })
        setContentView(root)
    }

    private fun requiredPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun startDiscoveryWhenAllowed() {
        val missing = requiredPermissions().filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 41) else startDiscovery()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 41 && grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) startDiscovery()
        else status.text = "Nearby Wi-Fi permission is required."
    }

    @Suppress("MissingPermission")
    private fun startDiscovery() {
        wifiP2pManager = getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
        val manager = wifiP2pManager
        if (manager == null) {
            status.text = "Wi-Fi Direct is not available on this phone."
            return
        }
        channel = manager.initialize(this, mainLooper, null)
        if (channel == null) {
            status.text = "Wi-Fi Direct could not initialize on this phone."
            return
        }
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
        }
        receiver = p2pReceiver
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(p2pReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(p2pReceiver, filter)
        try {
            manager.discoverPeers(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() { status.text = "Searching nearby Wi-Fi Direct devices…" }
            override fun onFailure(reason: Int) {
                status.text = "Wi-Fi Direct search failed (code $reason). Check Wi-Fi and permissions."
            }
            })
        } catch (e: SecurityException) {
            status.text = "Permission error: " + (e.message ?: "Nearby Wi-Fi permission denied")
        } catch (e: Exception) {
            status.text = "Discovery error: " + (e.message ?: e.javaClass.simpleName)
        }
    }

    @Suppress("MissingPermission")
    private fun connectTo(device: WifiP2pDevice) {
        val config = WifiP2pConfig().apply { deviceAddress = device.deviceAddress }
        wifiP2pManager?.connect(channel, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() { status.text = "Connecting to " + device.deviceName + "…" }
            override fun onFailure(reason: Int) { status.text = "Connection failed (code $reason)." }
        })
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
                    selectedLabel.text = "Connecting to " + (peers[id]?.deviceName ?: id)
                    peers[id]?.let { connectTo(it) }
                    renderPeers()
                }
            }
            val name = label((peers[id]?.deviceName?.takeIf { it.isNotBlank() } ?: "Nearby phone") + " · " + id.takeLast(5), 15f, ink, id == selectedPeer)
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
        Toast.makeText(this, "Saved to relay queue. Wi-Fi Direct message socket is next.", Toast.LENGTH_LONG).show()
    }

    @Suppress("MissingPermission")
    override fun onDestroy() {
        try { receiver?.let { unregisterReceiver(it) } } catch (_: Exception) { }
        store.close()
        super.onDestroy()
    }
}
