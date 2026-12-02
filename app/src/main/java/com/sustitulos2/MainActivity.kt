package com.sustitulos2

import android.app.Activity
import android.hardware.usb.UsbManager
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

/**
 * First bring-up screen for the TV Box build.
 *
 * This deliberately only inventories USB devices. It does not claim to
 * implement ADB or remote input yet. The next milestone is an ADB host
 * transport over Android USB Host, followed by the scrcpy client protocol.
 */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val title = TextView(this).apply {
            text = "Sustitulos2"
            textSize = 26f
        }

        val status = TextView(this).apply {
            textSize = 16f
            text = buildUsbReport()
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(28, 28, 28, 28)
            addView(title)
            addView(status)
        }
        setContentView(layout)
    }

    private fun buildUsbReport(): String {
        val manager = getSystemService(USB_SERVICE) as UsbManager
        val devices = manager.deviceList.values

        if (devices.isEmpty()) {
            return "USB Host disponible: ${packageManager.hasSystemFeature("android.hardware.usb.host")}\n\nNo se detectan dispositivos USB conectados."
        }

        val lines = devices.map { device ->
            "• ${device.deviceName}\n  VID: ${device.vendorId}  PID: ${device.productId}\n  Interfaces: ${device.interfaceCount}"
        }

        return "Dispositivos USB detectados: ${devices.size}\n\n" + lines.joinToString("\n\n")
    }
}
