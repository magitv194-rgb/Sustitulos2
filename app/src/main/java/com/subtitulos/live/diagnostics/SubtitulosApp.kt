package com.subtitulos.live

import android.app.Application

class SubtitulosApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            ErrorLog.record(this, "Excepción no controlada en hilo " + thread.name, error)
            previous?.uncaughtException(thread, error)
        }
        ErrorLog.record(this, "Proceso de Subtítulos Live iniciado")
    }
}
