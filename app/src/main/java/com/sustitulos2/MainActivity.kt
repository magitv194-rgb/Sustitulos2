package com.sustitulos2

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.flyfishxu.kadb.usb.KadbUsb
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : Activity() {
    companion object {
        private const val ACTION_USB_PERMISSION = "com.sustitulos2.USB_PERMISSION"
    }

    private lateinit var usbManager: UsbManager
    private lateinit var status: TextView
    private lateinit var connectButton: Button
    private lateinit var controlHint: TextView
    private val io: ExecutorService = Executors.newSingleThreadExecutor()
    @Volatile private var shellCommand: ((String) -> Unit)? = null
    @Volatile private var closeAdb: (() -> Unit)? = null
    @Volatile private var connected = false
    @Volatile private var controlling = false
    @Volatile private var targetWidth = 1080
    @Volatile private var targetHeight = 1920
    private var selectedDevice: UsbDevice? = null

    private val permissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION_USB_PERMISSION) return
            val device = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
            }
            val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
            if (granted && device != null) connectTo(device) else setStatus("Permiso USB no concedido.")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        usbManager = getSystemService(USB_SERVICE) as UsbManager

        val title = TextView(this).apply {
            text = "Sustitulos2"
            textSize = 28f
        }
        status = TextView(this).apply { textSize = 16f }
        connectButton = Button(this).apply {
            text = "Buscar celular por USB"
            setOnClickListener { findPhone() }
        }
        val controlButton = Button(this).apply {
            text = "Activar teclado y mouse"
            setOnClickListener {
                if (!connected) {
                    setStatus("Primero conectá y autorizá el celular.")
                } else {
                    controlling = !controlling
                    text = if (controlling) "Desactivar control" else "Activar teclado y mouse"
                    controlHint.text = if (controlling) {
                        "Control activo. Esta pantalla debe permanecer abierta y enfocada. Teclado: teclas directas. Mouse: clic y rueda."
                    } else "Control pausado."
                }
            }
        }
        controlHint = TextView(this).apply {
            textSize = 14f
            text = "Conectá el celular al TV Box por USB y activá Depuración USB en el celular."
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
            addView(title)
            addView(status)
            addView(connectButton)
            addView(controlButton)
            addView(controlHint)
        }
        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
        status.text = usbReport()
        val filter = IntentFilter(ACTION_USB_PERMISSION)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(permissionReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("DEPRECATION") registerReceiver(permissionReceiver, filter)
    }

    override fun onResume() {
        super.onResume()
        status.text = usbReport()
    }

    override fun onDestroy() {
        try { unregisterReceiver(permissionReceiver) } catch (_: Exception) { }
        controlling = false
        io.execute {
            try {
                closeAdb?.invoke()
            } catch (_: Exception) { }
        }
        io.shutdown()
        super.onDestroy()
    }

    private fun usbReport(): String {
        val devices = usbManager.deviceList.values
        return if (devices.isEmpty()) {
            "No se ven dispositivos USB conectados."
        } else {
            "Dispositivos USB conectados: ${devices.size}\n" +
                devices.joinToString("\n") { "${it.deviceName}  VID:${it.vendorId} PID:${it.productId}" }
        }
    }

    private fun findPhone() {
        setStatus("Buscando dispositivos con interfaz ADB...")
        io.execute {
            try {
                val devices = KadbUsb.devices(usbManager)
                runOnUiThread {
                    if (devices.isEmpty()) {
                        setStatus("No se encontró una interfaz ADB. Activá Depuración USB y usá un cable de datos.")
                    } else {
                        selectedDevice = devices.first()
                        val device = devices.first()
                        if (usbManager.hasPermission(device)) connectTo(device)
                        else {
                            val intent = Intent(ACTION_USB_PERMISSION).setPackage(packageName)
                            val pending = PendingIntent.getBroadcast(
                                this, 0, intent,
                                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                            )
                            usbManager.requestPermission(device, pending)
                            setStatus("Esperando permiso USB del TV Box...")
                        }
                    }
                }
            } catch (e: Exception) {
                setStatus("Error al buscar ADB: ${e.message}")
            }
        }
    }

    private fun connectTo(device: UsbDevice) {
        setStatus("Conectando por ADB. Aceptá también el aviso «Permitir depuración USB» en el celular.")
        io.execute {
            try {
                val client = KadbUsb.create(this, device)
                val response = client.shell("wm size")
                val match = Regex("(\\d+)x(\\d+)").find(response.output)
                if (match != null) {
                    targetWidth = match.groupValues[1].toInt()
                    targetHeight = match.groupValues[2].toInt()
                }
                shellCommand = { command -> client.shell(command) }
                closeAdb = { client.close() }
                connected = true
                setStatus("Celular conectado y autorizado por ADB. Resolución detectada: ${targetWidth}x${targetHeight}.")
            } catch (e: Exception) {
                connected = false
                setStatus("No se pudo conectar: ${e.message}")
            }
        }
    }

    private fun sendShell(command: String) {
        if (!connected || !controlling) return
        io.execute {
            try {
                val send = shellCommand ?: return@execute
                send(command)
            } catch (e: Exception) {
                connected = false
                controlling = false
                setStatus("Se perdió ADB: ${e.cause?.message ?: e.message}")
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (controlling && connected && event.action == KeyEvent.ACTION_DOWN && event.keyCode != KeyEvent.KEYCODE_BACK) {
            sendShell("input keyevent ${event.keyCode}")
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (!controlling || !connected || event.source and InputDevice.SOURCE_MOUSE != InputDevice.SOURCE_MOUSE) {
            return super.dispatchGenericMotionEvent(event)
        }
        val x = (event.x / resources.displayMetrics.widthPixels * targetWidth).toInt().coerceIn(0, targetWidth - 1)
        val y = (event.y / resources.displayMetrics.heightPixels * targetHeight).toInt().coerceIn(0, targetHeight - 1)
        when (event.actionMasked) {
            MotionEvent.ACTION_BUTTON_PRESS -> {
                if (event.buttonState and MotionEvent.BUTTON_PRIMARY != 0) sendShell("input tap $x $y")
                return true
            }
            MotionEvent.ACTION_SCROLL -> {
                val amount = if (event.getAxisValue(MotionEvent.AXIS_VSCROLL) < 0) 180 else -180
                sendShell("input swipe $x $y $x ${(y + amount).coerceIn(0, targetHeight - 1)} 180")
                return true
            }
            MotionEvent.ACTION_HOVER_MOVE -> return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    private fun setStatus(message: String) {
        runOnUiThread { status.text = message }
    }
}
