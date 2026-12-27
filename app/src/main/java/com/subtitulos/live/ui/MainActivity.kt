package com.subtitulos.live

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.*

class MainActivity : Activity() {
    private lateinit var source: Spinner
    private lateinit var target: Spinner
    private lateinit var online: Switch
    private lateinit var offline: Switch

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        try {
            val languages = LANGS.keys.toList()
            source = Spinner(this).apply {
                adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, languages)
                setSelection(languages.indexOf("Español").coerceAtLeast(0))
            }
            target = Spinner(this).apply {
                adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, languages)
                setSelection(languages.indexOf("Español").coerceAtLeast(0))
            }
            online = Switch(this).apply { text = "Traducción con Internet"; isChecked = false }
            offline = Switch(this).apply { text = "Traducción sin Internet"; isChecked = true }
            val go = Button(this).apply { text = "Iniciar subtítulos"; setOnClickListener { start() } }
            val stop = Button(this).apply {
                text = "Detener"
                setOnClickListener {
                    try { startService(Intent(this@MainActivity, CaptureService::class.java).setAction(CaptureService.ACTION_STOP)) }
                    catch (e: Throwable) { ErrorLog.record(this@MainActivity, "Detener captura", e) }
                }
            }
            val settings = Button(this).apply {
                text = "Configuración"
                setOnClickListener { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }
            }
            setContentView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(36, 36, 36, 36)
                addView(TextView(this@MainActivity).apply { text = "Idioma que habla la persona:" })
                addView(source)
                addView(TextView(this@MainActivity).apply { text = "Traducir al idioma:" })
                addView(target); addView(online); addView(offline); addView(go); addView(stop); addView(settings)
            })
            ErrorLog.record(this, "Pantalla principal abierta")
        } catch (e: Throwable) {
            ErrorLog.record(this, "Error al abrir pantalla principal", e); throw e
        }
    }

    private fun start() {
        try {
            ErrorLog.record(this, "Solicitud de inicio: " + source.selectedItem + " -> " + target.selectedItem)
            val sameLanguage = source.selectedItem == target.selectedItem
            if (!sameLanguage && !online.isChecked && !offline.isChecked) {
                Toast.makeText(this, "Activa Internet, modo sin Internet o ambos.", Toast.LENGTH_LONG).show(); return
            }
            if (!Settings.canDrawOverlays(this)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))); return
            }
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS), 0); return
            }
            startActivityForResult(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent(), 1)
        } catch (e: Throwable) {
            ErrorLog.record(this, "Error al preparar inicio de captura", e)
            Toast.makeText(this, "No se pudo iniciar: " + e.message, Toast.LENGTH_LONG).show()
        }
    }

    override fun onRequestPermissionsResult(rq: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(rq, p, r)
        try {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) start()
            else ErrorLog.record(this, "Permiso de audio denegado")
        } catch (e: Throwable) { ErrorLog.record(this, "Error al procesar permisos", e) }
    }

    override fun onActivityResult(rq: Int, rc: Int, d: Intent?) {
        super.onActivityResult(rq, rc, d)
        try {
            if (rq == 1 && rc == RESULT_OK && d != null) {
                ErrorLog.record(this, "Permiso de captura concedido")
                startForegroundService(Intent(this, CaptureService::class.java)
                    .putExtra("rc", rc).putExtra("data", d)
                    .putExtra("source", source.selectedItem as String)
                    .putExtra("target", target.selectedItem as String)
                    .putExtra("online", online.isChecked).putExtra("offline", offline.isChecked))
                moveTaskToBack(true)
            } else if (rq == 1) ErrorLog.record(this, "Permiso de captura cancelado")
        } catch (e: Throwable) {
            ErrorLog.record(this, "Error al iniciar servicio de captura", e)
            Toast.makeText(this, "Error al iniciar: " + e.message, Toast.LENGTH_LONG).show()
        }
    }
}
