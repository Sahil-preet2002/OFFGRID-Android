package com.offgrid.messenger

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.UUID
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val serviceName = "OFFGRID"
    private val serviceUuid: UUID = UUID.fromString("a8f3b7d2-5c41-4d91-9e26-8f7c1a2b3c40")
    private val adapter: BluetoothAdapter? by lazy { BluetoothAdapter.getDefaultAdapter() }
    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var serverSocket: BluetoothServerSocket? = null
    private lateinit var logView: TextView
    private lateinit var deviceList: LinearLayout
    private lateinit var input: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 41)
        } else {
            refreshPairedDevices()
        }
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
        }
        val heading = TextView(this).apply {
            text = "OFFGRID"
            textSize = 28f
        }
        val subtitle = TextView(this).apply {
            text = "Bluetooth direct-message test • No internet required"
            textSize = 14f
        }
        val receiveButton = Button(this).apply {
            text = "Start receiving"
            setOnClickListener { startReceiving() }
        }
        val refreshButton = Button(this).apply {
            text = "Refresh paired phones"
            setOnClickListener { refreshPairedDevices() }
        }
        deviceList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { addView(deviceList) }
        logView = TextView(this).apply {
            text = "Pair both phones in Android Bluetooth settings first.\n"
            textSize = 15f
            setPadding(0, 12, 0, 12)
        }
        val logScroll = ScrollView(this).apply { addView(logView) }
        input = EditText(this).apply { hint = "Write a message" }
        val sendButton = Button(this).apply {
            text = "Send"
            setOnClickListener { sendMessage() }
        }
        root.addView(heading)
        root.addView(subtitle)
        root.addView(receiveButton)
        root.addView(refreshButton)
        root.addView(TextView(this).apply { text = "Paired phones:"; textSize = 18f })
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(TextView(this).apply { text = "Chat:"; textSize = 18f })
        root.addView(logScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 2f))
        root.addView(input)
        root.addView(sendButton)
        setContentView(root)
    }

    private fun hasConnectPermission(): Boolean =
        Build.VERSION.SDK_INT < 31 ||
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun refreshPairedDevices() {
        if (!hasConnectPermission()) return
        val bluetooth = adapter
        if (bluetooth == null) {
            note("This phone does not support Bluetooth.")
            return
        }
        if (!bluetooth.isEnabled) {
            note("Turn Bluetooth on in Android Settings, then refresh.")
            return
        }
        deviceList.removeAllViews()
        val devices = try { bluetooth.bondedDevices } catch (_: SecurityException) { emptySet() }
        if (devices.isEmpty()) {
            deviceList.addView(TextView(this).apply { text = "No paired phones yet. Pair another phone in Android Settings." })
        }
        devices.forEach { device ->
            val label = try { "${device.name ?: "Unknown device"}  •  ${device.address}" } catch (_: SecurityException) { "Paired device" }
            deviceList.addView(Button(this).apply {
                text = "Connect: $label"
                setOnClickListener { connectTo(device) }
            })
        }
    }

    private fun startReceiving() {
        if (!hasConnectPermission()) {
            note("Allow Nearby devices permission first.")
            return
        }
        val bluetooth = adapter
        if (bluetooth == null || !bluetooth.isEnabled) {
            note("Turn Bluetooth on first.")
            return
        }
        thread(name = "offgrid-bt-server") {
            try {
                serverSocket?.close()
                serverSocket = bluetooth.listenUsingRfcommWithServiceRecord(serviceName, serviceUuid)
                runOnUiThread { note("Waiting for a paired phone to connect…") }
                val accepted = serverSocket!!.accept()
                serverSocket?.close()
                socket = accepted
                runOnUiThread { note("Connected to ${accepted.remoteDevice.name ?: "phone"}") }
                readMessages(accepted)
            } catch (e: Exception) {
                runOnUiThread { note("Receiver stopped: ${e.message ?: "connection error"}") }
            }
        }
    }

    private fun connectTo(device: android.bluetooth.BluetoothDevice) {
        if (!hasConnectPermission()) return
        thread(name = "offgrid-bt-client") {
            try {
                adapter?.cancelDiscovery()
                val candidate = device.createRfcommSocketToServiceRecord(serviceUuid)
                candidate.connect()
                socket = candidate
                runOnUiThread { note("Connected to ${device.name ?: "phone"}") }
                readMessages(candidate)
            } catch (e: Exception) {
                runOnUiThread { note("Could not connect: ${e.message ?: "check pairing and receiver"}") }
            }
        }
    }

    private fun readMessages(activeSocket: BluetoothSocket) {
        try {
            val reader = BufferedReader(InputStreamReader(activeSocket.inputStream))
            while (true) {
                val line = reader.readLine() ?: break
                runOnUiThread { note("Other phone: $line") }
            }
        } catch (e: Exception) {
            runOnUiThread { note("Connection ended.") }
        } finally {
            if (socket === activeSocket) socket = null
            try { activeSocket.close() } catch (_: Exception) { }
        }
    }

    private fun sendMessage() {
        val message = input.text.toString().trim()
        if (message.isEmpty()) return
        val activeSocket = socket
        if (activeSocket == null || !activeSocket.isConnected) {
            note("Not connected. Start receiving or connect to a paired phone.")
            return
        }
        thread(name = "offgrid-bt-send") {
            try {
                activeSocket.outputStream.write((message.replace("\\n", " ") + "\n").toByteArray(Charsets.UTF_8))
                activeSocket.outputStream.flush()
                runOnUiThread {
                    note("You: $message")
                    input.text.clear()
                }
            } catch (e: Exception) {
                runOnUiThread { note("Send failed: ${e.message ?: "connection lost"}") }
            }
        }
    }

    private fun note(message: String) {
        logView.append("$message\n")
    }

    override fun onDestroy() {
        try { socket?.close() } catch (_: Exception) { }
        try { serverSocket?.close() } catch (_: Exception) { }
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 41 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            refreshPairedDevices()
        } else if (requestCode == 41) {
            note("Nearby devices permission is required for Bluetooth chat.")
        }
    }
}
