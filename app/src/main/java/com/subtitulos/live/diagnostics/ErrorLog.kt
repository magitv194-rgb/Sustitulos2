package com.subtitulos.live

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ErrorLog {
    private const val NAME = "subtitulos_errors.log"
    private const val MAX = 524288
    @Synchronized fun record(context: Context, event: String, error: Throwable? = null) {
        try {
            val file = File(context.applicationContext.filesDir, NAME)
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            val entry = buildString {
                append("\n[").append(stamp).append("] ").append(event)
                append(" | hilo=").append(Thread.currentThread().name).append("\n")
                if (error != null) {
                    append(error.javaClass.name).append(": ").append(error.message ?: "(sin mensaje)").append("\n")
                    error.stackTrace.take(100).forEach { append("  at ").append(it).append("\n") }
                    var cause = error.cause
                    var depth = 0
                    while (cause != null && depth++ < 5) {
                        append("Causa: ").append(cause.javaClass.name).append(": ").append(cause.message).append("\n")
                        cause = cause.cause
                    }
                }
            }
            file.parentFile?.mkdirs()
            if (file.exists() && file.length() > MAX) file.writeText(file.readText().takeLast(MAX / 2))
            file.appendText(entry)
        } catch (_: Throwable) { }
    }
    fun read(context: Context): String = try {
        val file = File(context.applicationContext.filesDir, NAME)
        if (file.exists()) file.readText() else "Todavía no hay errores registrados."
    } catch (e: Exception) { "No se pudo leer el registro: " + e.message }
    @Synchronized fun clear(context: Context) {
        try {
            File(context.applicationContext.filesDir, NAME).writeText("")
            record(context, "Registro borrado por el usuario")
        } catch (_: Throwable) { }
    }
}
