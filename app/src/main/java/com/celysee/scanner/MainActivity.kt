package com.celysee.scanner

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.*
import android.graphics.Color
import android.view.Gravity
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private val adapter: BluetoothAdapter? =
        BluetoothAdapter.getDefaultAdapter()

    private var socket: BluetoothSocket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null

    private lateinit var status: TextView
    private lateinit var rpm: TextView
    private lateinit var speed: TextView
    private lateinit var temp: TextView
    private lateinit var voltage: TextView

    private val sppUUID = UUID.fromString(
        "00001101-0000-1000-8000-00805F9B34FB"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(25, 35, 25, 25)
            setBackgroundColor(Color.rgb(15, 20, 30))
        }

        fun label(text: String, size: Float): TextView {
            return TextView(this).apply {
                this.text = text
                textSize = size
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(8, 18, 8, 18)
            }
        }

        layout.addView(label("CElysee V46 Scanner", 25f))

        status = label("غير متصل بجهاز OBD2", 16f)
        layout.addView(status)

        val connect = Button(this).apply {
            text = "CONNECT BLUETOOTH"
            setOnClickListener { checkPermissionAndConnect() }
        }
        layout.addView(connect)

        rpm = label("RPM: ---", 23f)
        speed = label("SPEED: --- KM/H", 23f)
        temp = label("ENGINE TEMP: --- °C", 20f)
        voltage = label("BATTERY: --- V", 20f)

        layout.addView(rpm)
        layout.addView(speed)
        layout.addView(temp)
        layout.addView(voltage)

        val disconnect = Button(this).apply {
            text = "DISCONNECT"
            setOnClickListener { disconnectOBD() }
        }
        layout.addView(disconnect)

        setContentView(layout)
    }

    private fun checkPermissionAndConnect() {
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
            != PackageManager.PERMISSION_GRANTED) {

            requestPermissions(
                arrayOf(Manifest.permission.BLUETOOTH_CONNECT),
                100
            )
            return
        }

        showPairedDevices()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(
            requestCode, permissions, grantResults
        )

        if (requestCode == 100 &&
            grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            showPairedDevices()
        } else {
            status.text = "Bluetooth permission denied"
        }
    }

    private fun showPairedDevices() {
        val bt = adapter

        if (bt == null) {
            status.text = "Bluetooth غير مدعوم"
            return
        }

        if (!bt.isEnabled) {
            status.text = "يرجى تشغيل Bluetooth"
            return
        }

        val devices = try {
            bt.bondedDevices.toList()
        } catch (e: SecurityException) {
            emptyList()
        }

        if (devices.isEmpty()) {
            status.text = "قم بإقران ELM327 من إعدادات الهاتف أولاً"
            return
        }

        val names = devices.map {
            "${it.name ?: "Unknown"} - ${it.address}"
        }

        AlertDialog.Builder(this)
            .setTitle("اختر جهاز ELM327")
            .setItems(names.toTypedArray()) { _, which ->
                connectDevice(devices[which])
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun connectDevice(device: BluetoothDevice) {
        status.text = "جاري الاتصال..."

        thread {
            try {
                socket = device.createRfcommSocketToServiceRecord(sppUUID)
                socket!!.connect()

                input = socket!!.inputStream
                output = socket!!.outputStream

                runOnUiThread {
                    status.text = "تم الاتصال بنجاح"
                }

                sendCommand("ATZ")
                sendCommand("ATE0")
                sendCommand("ATL0")
                sendCommand("ATS0")
                sendCommand("ATSP0")

                while (socket?.isConnected == true) {
                    readData()
                    Thread.sleep(1500)
                }

            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "فشل الاتصال: ${e.message}"
                }
                disconnectOBD()
            }
        }
    }

    private fun sendCommand(command: String) {
        try {
            output?.write((command + "\r").toByteArray())
            output?.flush()
            Thread.sleep(300)
        } catch (_: Exception) {
        }
    }

    private fun readData() {
        try {
            updateValue("010C", rpm)
            updateValue("010D", speed)
            updateValue("0105", temp)
            updateValue("0142", voltage)
        } catch (_: Exception) {
        }
    }

    private fun updateValue(command: String, view: TextView) {
        sendCommand(command)

        val buffer = ByteArray(1024)
        val count = input?.read(buffer) ?: return
        val response = String(buffer, 0, count)
            .replace(" ", "")
            .replace("\r", "")
            .replace("\n", "")
            .uppercase()

        val marker = when (command) {
            "010C" -> "410C"
            "010D" -> "410D"
            "0105" -> "4105"
            "0142" -> "4142"
            else -> return
        }

        val index = response.indexOf(marker)
        if (index < 0 || response.length < index + marker.length + 4) {
            return
        }

        val a = response.substring(index + marker.length, index + marker.length + 2).toInt(16)
        val b = response.substring(index + marker.length + 2, index + marker.length + 4).toInt(16)

        val value = when (command) {
            "010C" -> "RPM: ${(a * 256 + b) / 4}"
            "010D" -> "SPEED: $a KM/H"
            "0105" -> "ENGINE TEMP: ${a - 40} °C"
            "0142" -> "BATTERY: ${"%.2f".format((a * 256 + b) / 1000.0)} V"
            else -> return
        }

        runOnUiThread {
            view.text = value
        }
    }

    private fun disconnectOBD() {
        try {
            socket?.close()
        } catch (_: Exception) {
        }

        socket = null
        input = null
        output = null

        runOnUiThread {
            status.text = "غير متصل"
        }
    }

    override fun onDestroy() {
        disconnectOBD()
        super.onDestroy()
    }
}
