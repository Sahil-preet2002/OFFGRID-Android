package com.offgrid.messenger

import android.Manifest
import android.app.Activity
import android.net.wifi.p2p.*
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.*
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val ink = Color.rgb(18, 18, 18)
    private val muted = Color.rgb(115, 115, 115)
    private val line = Color.rgb(232, 232, 232)
    private val io = Executors.newFixedThreadPool(3)
    private lateinit var store: RelayStore
    private lateinit var router: MeshRouter
    @Volatile private var crypto: CryptoManager? = null
    private val peerPublicKeys = java.util.concurrent.ConcurrentHashMap<String, String>()
    @Volatile private var activePeerNodeId: String? = null
    private lateinit var nodeId: String
    private lateinit var deviceList: LinearLayout
    private lateinit var messageLog: LinearLayout
    private lateinit var selectedLabel: TextView
    private lateinit var composer: EditText
    private lateinit var status: TextView
    private lateinit var diagnosticsPanel: LinearLayout
    private lateinit var diagnosticsText: TextView
    private val diagnosticLines = java.util.concurrent.ConcurrentLinkedDeque<String>()
    private var wifiP2pManager: WifiP2pManager? = null
    private var channel: WifiP2pManager.Channel? = null
    private var receiver: BroadcastReceiver? = null
    private val peers = linkedMapOf<String, WifiP2pDevice>()
    private var selectedPeer: String? = null
    @Volatile private var connectionRequestPending = false
    @Volatile private var socketSetupKey: String? = null
    @Volatile private var socketSetupInProgress = false
    @Volatile private var activeSocket: Socket? = null
    @Volatile private var socketWriter: PrintWriter? = null
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var isClosing = false

    private val peerListListener = WifiP2pManager.PeerListListener { list ->
        logEvent("INFO", "Peer scan result: ${list.deviceList.size} device(s)")
        peers.clear()
        list.deviceList.forEach { device -> peers[device.deviceAddress] = device }
        renderPeers()
        status.text = "Wi-Fi Direct · " + peers.size + " nearby device(s)"
    }

    private val connectionListener = WifiP2pManager.ConnectionInfoListener { info ->
        connectionRequestPending = false
        logEvent("INFO", "P2P state: groupFormed=${info.groupFormed}, groupOwner=${info.isGroupOwner}")
        if (info.groupFormed) {
            val host = info.groupOwnerAddress?.hostAddress
            val setupKey = if (info.isGroupOwner) "group-owner" else "client:$host"
            val shouldStart = synchronized(this) {
                if (socketSetupKey == setupKey &&
                    (socketSetupInProgress || activeSocket?.isConnected == true && activeSocket?.isClosed == false)) {
                    false
                } else {
                    socketSetupKey = setupKey
                    socketSetupInProgress = true
                    true
                }
            }
            if (!shouldStart) {
                logEvent("INFO", "Repeated P2P callback ignored; socket setup already active")
                return@ConnectionInfoListener
            }
            runOnUiThread {
                status.text = if (info.isGroupOwner) "Wi-Fi group ready · opening message link…"
                    else "Wi-Fi group ready · joining message link…"
            }
            if (info.isGroupOwner) startSocketServer()
            else connectSocketClient(host)
        } else {
            closeSocket()
            runOnUiThread { status.text = "Not connected · select a nearby device to connect." }
        }
    }

    private fun hasNearbyPermission(): Boolean =
        requiredPermissions().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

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
                        logEvent("INFO", "Wi-Fi P2P radio state=$state")
                        status.text = if (state == WifiP2pManager.WIFI_P2P_STATE_ENABLED)
                            "Wi-Fi Direct ready · searching…" else "Turn on Wi-Fi to find nearby phones."
                    }
                    WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                        val manager = wifiP2pManager ?: return
                        val activeChannel = channel ?: return
                        manager.requestPeers(activeChannel, peerListListener)
                    }
                    WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                        logEvent("INFO", "Wi-Fi P2P connection-change broadcast received")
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
        logEvent("INFO", "Activity created")
        super.onCreate(savedInstanceState)
        store = RelayStore(this)
        nodeId = getSharedPreferences("offgrid", MODE_PRIVATE).getString("node_id", null)
            ?: UUID.randomUUID().toString().take(8).also {
                getSharedPreferences("offgrid", MODE_PRIVATE).edit().putString("node_id", it).apply()
            }
        router = MeshRouter(nodeId, store)
        buildUi()
        io.execute {
            try {
                crypto = CryptoManager()
                runOnUiThread { status.text = "Private identity ready · searching nearby…" }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Secure identity error: " + (e.message ?: e.javaClass.simpleName) }
            }
        }
        try { startDiscoveryWhenAllowed() }
        catch (e: Exception) { status.text = "Discovery error: " + (e.message ?: e.javaClass.simpleName) }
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
        val logsToggle = Button(this).apply {
            text = "Show diagnostic logs"; isAllCaps = false
            setOnClickListener {
                diagnosticsPanel.visibility = if (diagnosticsPanel.visibility == android.view.View.VISIBLE) android.view.View.GONE else android.view.View.VISIBLE
                text = if (diagnosticsPanel.visibility == android.view.View.VISIBLE) "Hide diagnostic logs" else "Show diagnostic logs"
            }
        }
        root.addView(logsToggle, LinearLayout.LayoutParams(-1, dp(42)))
        diagnosticsText = label("Diagnostic console ready", 11f, muted)
        diagnosticsPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = android.view.View.GONE
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(247,247,247)); cornerRadius = dp(10).toFloat()
            }
        }
        val diagnosticScroll = ScrollView(this).apply { addView(diagnosticsText) }
        diagnosticsPanel.addView(diagnosticScroll, LinearLayout.LayoutParams(-1, dp(150)))
        root.addView(diagnosticsPanel, LinearLayout.LayoutParams(-1, dp(165)).apply { topMargin = dp(6) })
        deviceList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(deviceList)
        selectedLabel = label("Select a nearby device to start", 13f, muted)
        root.addView(selectedLabel.apply { setPadding(0, dp(22), 0, dp(8)) })
        messageLog = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            addView(messageLog)
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        composer = EditText(this).apply {
            hint = "Write a message"
            setTextColor(ink); setHintTextColor(muted); textSize = 16f
            maxLines = 3
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(247,247,247)); cornerRadius = dp(12).toFloat()
            }
        }
        root.addView(composer, LinearLayout.LayoutParams(-1, dp(78)))
        val send = Button(this).apply {
            text = "Send"; isAllCaps = false; setTextColor(Color.WHITE)
            backgroundTintList = android.content.res.ColorStateList.valueOf(ink)
            setOnClickListener { sendMessage() }
        }
        root.addView(send, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(10) })
        setContentView(root)
    }

    private fun logEvent(level: String, message: String) {
        val safeMessage = message.replace("\n", " ").take(240)
        val entry = "${java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date())} [$level] $safeMessage"
        diagnosticLines.addLast(entry)
        while (diagnosticLines.size > 160) diagnosticLines.pollFirst()
        if (::diagnosticsText.isInitialized) runOnUiThread {
            diagnosticsText.text = diagnosticLines.joinToString("\n")
        }
        android.util.Log.println(if (level == "ERROR") android.util.Log.ERROR else android.util.Log.INFO, "OFFGRID", safeMessage)
    }

    private fun requiredPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun startDiscoveryWhenAllowed() {
        val missing = requiredPermissions().filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        logEvent("INFO", "Permission check: missing=${missing.size}")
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
        if (manager == null) { status.text = "Wi-Fi Direct is not available on this phone."; return }
        channel = manager.initialize(this, mainLooper, null)
        val activeChannel = channel
        if (activeChannel == null) { status.text = "Wi-Fi Direct could not initialize."; return }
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
            logEvent("INFO", "Starting Wi-Fi Direct discovery")
            manager.discoverPeers(activeChannel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() { logEvent("INFO", "Discovery request accepted"); status.text = "Searching nearby Wi-Fi Direct devices…" }
                override fun onFailure(reason: Int) { logEvent("ERROR", "Discovery failed: code=$reason"); status.text = "Search failed (code $reason). Check Wi-Fi and permissions." }
            })
        } catch (e: Exception) { status.text = "Discovery error: " + (e.message ?: e.javaClass.simpleName) }
    }

    @Suppress("MissingPermission")
    private fun connectTo(device: WifiP2pDevice) {
        val manager = wifiP2pManager ?: return
        val activeChannel = channel ?: return
        if (connectionRequestPending) {
            logEvent("INFO", "Connect ignored: a connection request is already pending")
            return
        }
        connectionRequestPending = true
        closeSocket()
        logEvent("INFO", "Connect requested for peer suffix=${device.deviceAddress.takeLast(5)}")
        selectedPeer = device.deviceAddress
        selectedLabel.text = "Requesting connection to " + (device.deviceName ?: "phone") + "…"
        status.text = "Asking Android to connect…"
        try {
            val config = WifiP2pConfig().apply {
                deviceAddress = device.deviceAddress
                groupOwnerIntent = 0
            }
            manager.connect(activeChannel, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    logEvent("INFO", "Android accepted Wi-Fi Direct connect request")
                    runOnUiThread { status.text = "Connection request accepted · waiting for peer…" }
                }
                override fun onFailure(reason: Int) {
                    connectionRequestPending = false
                    logEvent("ERROR", "Wi-Fi Direct connect request failed: code=$reason")
                    runOnUiThread { status.text = "Connection request failed (code $reason)." }
                }
            })
        } catch (e: Exception) {
            connectionRequestPending = false
            logEvent("ERROR", "Connect exception: ${e.message ?: e.javaClass.simpleName}")
            status.text = "Connect error: " + (e.message ?: e.javaClass.simpleName)
        }
    }

    private fun startSocketServer() {
        io.execute {
            try {
                logEvent("INFO", "Starting TCP server on port 8988")
                val server = ServerSocket(8988)
                serverSocket = server
                runOnUiThread { status.text = "Wi-Fi connected · waiting for message link…" }
                logEvent("INFO", "TCP server waiting for client")
                val socket = server.accept()
                logEvent("INFO", "TCP client accepted")
                if (isClosing) { socket.close(); return@execute }
                attachSocket(socket)
            } catch (e: Exception) {
                synchronized(this@MainActivity) { socketSetupInProgress = false; socketSetupKey = null }
                logEvent("ERROR", "TCP server failed: ${e.message ?: e.javaClass.simpleName}")
                if (!isClosing) runOnUiThread { status.text = "Message link server failed: " + (e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    private fun connectSocketClient(host: String?) {
        if (host.isNullOrBlank()) {
            status.text = "Wi-Fi connected, but peer address is unavailable."
            return
        }
        logEvent("INFO", "TCP client connecting to group owner")
        io.execute {
            var lastError: Exception? = null
            repeat(8) {
                try {
                    val socket = Socket()
                    socket.connect(InetSocketAddress(host, 8988), 3500)
                    logEvent("INFO", "TCP client connected")
                    attachSocket(socket)
                    return@execute
                } catch (e: Exception) {
                    lastError = e
                    try { Thread.sleep(700) } catch (_: InterruptedException) { return@execute }
                }
            }
            synchronized(this@MainActivity) { socketSetupInProgress = false; socketSetupKey = null }
            logEvent("ERROR", "TCP client retries exhausted: ${lastError?.message ?: "connection timeout"}")
            runOnUiThread { status.text = "Wi-Fi connected, message link failed: " + (lastError?.message ?: "connection timeout") }
        }
    }

    private fun attachSocket(socket: Socket) {
        logEvent("INFO", "Attaching socket; connected=${socket.isConnected}")
        activeSocket?.close()
        synchronized(this) { socketSetupInProgress = false }
        activeSocket = socket
        val writer = PrintWriter(socket.getOutputStream(), true)
        socketWriter = writer
        activePeerNodeId = null
        io.execute {
            repeat(40) {
                val manager = crypto
                if (manager != null) {
                    try {
                        synchronized(writer) {
                            writer.println(JSONObject().apply {
                                put("type", "hello")
                                put("nodeId", nodeId)
                                put("publicKey", manager.publicKeyBase64())
                            }.toString())
                        }
                    } catch (_: Exception) { }
                    return@execute
                }
                try { Thread.sleep(250) } catch (_: InterruptedException) { return@execute }
            }
            runOnUiThread { status.text = "Secure identity is still starting. Reconnect shortly." }
        }
        runOnUiThread { status.text = "Connected · exchanging secure identities…" }
        io.execute {
            try {
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                while (!isClosing && socket.isConnected && !socket.isClosed) {
                    val line = reader.readLine() ?: break
                    val packet = JSONObject(line)
                    when (packet.optString("type")) {
                        "hello" -> {
                            val remoteId = packet.optString("nodeId")
                            val remoteKey = packet.optString("publicKey")
                            if (remoteId.isNotBlank() && remoteKey.isNotBlank()) {
                                logEvent("INFO", "Peer hello received: node=${remoteId.take(8)}")
                                peerPublicKeys[remoteId] = remoteKey
                                activePeerNodeId = remoteId
                                val fingerprint = crypto?.fingerprint(remoteKey) ?: "unavailable"
                                runOnUiThread {
                                    status.text = "Encrypted link ready · verify key: $fingerprint"
                                    selectedLabel.text = "Peer: $remoteId · key fingerprint $fingerprint"
                                }
                                flushQueuedPackets()
                            }
                        }
                        "mesh_packet" -> {
                            logEvent("INFO", "Mesh packet received")
                            val mesh = MeshPacket.fromJson(packet.getJSONObject("packet").toString())
                            if (!mesh.isExpired()) {
                                if (mesh.destinationId == nodeId) {
                                    if (store.acceptOnce(mesh)) {
                                        store.updateStatus(mesh.id, "DELIVERED")
                                        val body = crypto?.decrypt(JSONObject(mesh.payload))
                                        if (body != null) {
                                            runOnUiThread { appendMessage(mesh.originId, body) }
                                        }
                                    }
                                } else {
                                    val forwarded = mesh.forwardedBy(nodeId)
                                    if (!forwarded.isExpired()) store.acceptOnce(forwarded)
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                if (!isClosing) runOnUiThread { status.text = "Message link disconnected." }
            } finally {
                try { socket.close() } catch (_: Exception) { }
                if (activeSocket === socket) {
                    activeSocket = null
                    socketWriter = null
                    synchronized(this@MainActivity) {
                        socketSetupInProgress = false
                        socketSetupKey = null
                    }
                    logEvent("WARN", "Active TCP socket closed; connection setup state reset")
                }
            }
        }
    }

    private fun appendMessage(from: String, body: String) {
        messageLog.addView(label("$from: $body", 14f, ink).apply {
            setPadding(dp(8), dp(8), dp(8), dp(8))
        })
    }

    private fun sendPacketOverSocket(packet: MeshPacket, writer: PrintWriter) {
        synchronized(writer) {
            writer.println(JSONObject().apply {
                put("type", "mesh_packet")
                put("packet", JSONObject(packet.toJson()))
            }.toString())
            if (writer.checkError()) throw IllegalStateException("Socket write failed")
        }
    }

    /** Carry queued encrypted packets when this phone meets another relay peer. */
    private fun flushQueuedPackets() {
        val writer = socketWriter ?: return
        val peerId = activePeerNodeId ?: return
        io.execute {
            try {
                store.queuedPackets().forEach { packet ->
                    if (!packet.isExpired() && packet.lastHopId != peerId) {
                        sendPacketOverSocket(packet, writer)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Relay transfer issue: " + (e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    private fun sendMessage() {
        val body = composer.text.toString().trim()
        if (body.isBlank()) return
        val writer = socketWriter
        val recipient = activePeerNodeId
        val manager = crypto
        val recipientKey = recipient?.let { peerPublicKeys[it] }
        if (writer == null || activeSocket?.isConnected != true || activeSocket?.isClosed != false) {
            Toast.makeText(this, "Pehle nearby phone se connection complete hone do.", Toast.LENGTH_LONG).show()
            return
        }
        if (manager == null || recipient == null || recipientKey == null) {
            Toast.makeText(this, "Secure key exchange abhi complete nahi hua. Thoda wait karo.", Toast.LENGTH_LONG).show()
            return
        }
        try {
            val encrypted = manager.encryptFor(recipientKey, body).toString()
            val mesh = MeshPacket(
                originId = nodeId,
                destinationId = recipient,
                payload = encrypted
            )
            store.acceptOnce(mesh)
            logEvent("INFO", "Sending encrypted packet to peer=${recipient.take(8)}")
            sendPacketOverSocket(mesh, writer)
            appendMessage("You", body)
            composer.text.clear()
        } catch (e: Exception) {
            status.text = "Secure send failed: " + (e.message ?: e.javaClass.simpleName)
        }
    }

    private fun closeSocket() {
        synchronized(this) {
            socketSetupKey = null
            socketSetupInProgress = false
        }
        try { activeSocket?.close() } catch (_: Exception) { }
        activeSocket = null
        socketWriter = null
        try { serverSocket?.close() } catch (_: Exception) { }
        serverSocket = null
    }

    private fun renderPeers() {
        deviceList.removeAllViews()
        if (peers.isEmpty()) {
            deviceList.addView(label("No nearby devices found yet", 14f, muted).apply { setPadding(0, dp(10), 0, dp(10)) })
            return
        }
        peers.values.forEach { device ->
            val id = device.deviceAddress
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, dp(12))
                setOnClickListener { connectTo(device); renderPeers() }
            }
            item.addView(label((device.deviceName?.takeIf { it.isNotBlank() } ?: "Nearby phone") + " · " + id.takeLast(5), 15f, ink, id == selectedPeer),
                LinearLayout.LayoutParams(0, -2, 1f))
            item.addView(label(if (id == selectedPeer) "SELECTED" else "NEARBY", 10f, muted, true))
            deviceList.addView(item)
            deviceList.addView(android.view.View(this).apply { setBackgroundColor(line) },
                LinearLayout.LayoutParams(-1, dp(1)))
        }
    }

    override fun onDestroy() {
        logEvent("INFO", "Activity destroying")
        isClosing = true
        try { receiver?.let { unregisterReceiver(it) } } catch (_: Exception) { }
        closeSocket()
        io.shutdownNow()
        store.close()
        super.onDestroy()
    }
}
