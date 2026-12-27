package com.subtitulos.live

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.widget.*

class SettingsActivity : Activity() {
    private lateinit var logView: TextView
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            logView = TextView(this).apply { textSize = 12f; setTextIsSelectable(true); setPadding(12, 12, 12, 12) }
            val refresh = Button(this).apply { text = "Actualizar registro"; setOnClickListener { refreshLog() } }
            val copy = Button(this).apply {
                text = "Copiar registro"
                setOnClickListener {
                    val cb = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cb.setPrimaryClip(ClipData.newPlainText("Registro de errores", ErrorLog.read(this@SettingsActivity)))
                    Toast.makeText(this@SettingsActivity, "Registro copiado", Toast.LENGTH_SHORT).show()
                }
            }
            val clear = Button(this).apply { text = "Borrar registro"; setOnClickListener { ErrorLog.clear(this@SettingsActivity); refreshLog() } }
            setContentView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(20, 20, 20, 20)
                addView(TextView(this@SettingsActivity).apply { text = "Configuración"; textSize = 22f })
                addView(TextView(this@SettingsActivity).apply { text = "Registro de errores y eventos"; textSize = 16f })
                addView(refresh); addView(copy); addView(clear)
                addView(ScrollView(this@SettingsActivity).apply { addView(logView) }, LinearLayout.LayoutParams(-1, 0, 1f))
            })
            refreshLog()
            ErrorLog.record(this, "Se abrió Configuración")
        } catch (e: Throwable) {
            ErrorLog.record(this, "Error al abrir Configuración", e); throw e
        }
    }
    private fun refreshLog() { logView.text = ErrorLog.read(this) }
    override fun onResume() { super.onResume(); if (::logView.isInitialized) refreshLog() }
}
