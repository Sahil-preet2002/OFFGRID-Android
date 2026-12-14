package com.offgrid.messenger

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.*
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.ParcelUuid
import android.view.Gravity
import android.widget.*
import java.util.UUID

class MainActivity : Activity() {
    private val ink = Color.rgb(18, 18, 18)
    private val muted = Color.rgb(115, 115, 115)
    private val line = Color.rgb(232, 232, 232)
    private val serviceId = ParcelUuid(UUID.fromString("8f3a1000-7d2b-4c9a-9a10-0ff61d000001"))
    private lateinit var store: RelayStore
    private lateinit var router: MeshRouter
    private lateinit var nodeId: String
    private lateinit var deviceList: LinearLayout
    private lateinit var selectedLabel: TextView
    private lateinit var composer: EditText
    private lateinit var status: TextView
    private var scanner: BluetoothLeScanner? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var advertiseCallback: AdvertiseCallback? = null
    private var scanning = false
    private val peers = linkedMapOf<String, String>()
    private var selectedPeer: String? = null

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            // Discovery uses the OFFGRID service UUID only. Use the BLE address as
            // a temporary nearby identifier; do not require service-data payload.
            val advertised = result.scanRecord?.serviceUuids?.contains(serviceId) == true
            if (!advertised) return
            val peerId = result.device.address
            if (peerId.isBlank()) return
            runOnUiThread {
                peers[peerId] = result.device.address
                renderPeers()
            }
        }
        override fun onScanFailed(errorCode: Int) {
            runOnUiThread { status.text = "Nearby scan unavailable ($errorCode)" }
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
        root.addView(label("This build discovers nearby OFFGRID phones. Message radio transfer and background relay are still being built.", 11f, muted).apply {
            setPadding(0, dp(20), 0, 0)
        })
        setContentView(root)
    }

    private fun requiredPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 31) arrayOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_ADVERTISE
        ) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun startDiscoveryWhenAllowed() {
        val missing = requiredPermissions().filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), 41)
        } else startDiscovery()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 41 && grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            startDiscovery()
        } else status.text = "Bluetooth permission is needed for nearby discovery."
    }

    @Suppress("MissingPermission")
    private fun startDiscovery() {
        val manager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val adapter = manager.adapter
        if (adapter == null || !adapter.isEnabled) {
            status.text = "Turn on Bluetooth to find nearby devices."
            return
        }
        scanner = adapter.bluetoothLeScanner
        advertiser = adapter.bluetoothLeAdvertiser
        if (scanner == null || advertiser == null) {
            status.text = "BLE scanning/advertising is not supported on this phone."
            return
        }
        // Minimal legacy advertisement: only the OFFGRID service UUID.
        // Avoid service data / scan response because some phone chipsets reject
        // the combined payload with ADVERTISE_FAILED_DATA_TOO_LARGE (error 1).
        val advertiseData = AdvertiseData.Builder()
            .addServiceUuid(serviceId)
            .setIncludeDeviceName(false)
            .build()
        val scanResponse = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .build()
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(true)
            .build()
        advertiseCallback = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
                runOnUiThread { status.text = "Searching nearby OFFGRID phones…" }
            }
            override fun onStartFailure(errorCode: Int) {
                runOnUiThread {
                    status.text = when (errorCode) {
                        ADVERTISE_FAILED_DATA_TOO_LARGE -> "Nearby announcement too large. Please update OFFGRID."
                        ADVERTISE_FAILED_TOO_MANY_ADVERTISERS -> "Bluetooth is busy. Try again in a moment."
                        ADVERTISE_FAILED_ALREADY_STARTED -> "Nearby announcement is already active."
                        ADVERTISE_FAILED_FEATURE_UNSUPPORTED -> "BLE advertising is not supported on this phone."
                        else -> "Could not announce this device ($errorCode)."
                    }
                }
            }
        }
        advertiser?.startAdvertising(settings, advertiseData, scanResponse, advertiseCallback)
        val filter = ScanFilter.Builder().setServiceUuid(serviceId).build()
        scanner?.startScan(listOf(filter), ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scanCallback)
        scanning = true
        status.text = "Searching nearby OFFGRID phones…"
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
        if (scanning) scanner?.stopScan(scanCallback)
        advertiseCallback?.let { advertiser?.stopAdvertising(it) }
        store.close()
        super.onDestroy()
    }
}
