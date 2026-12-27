package com.subtitulos.live

import android.app.*
import android.app.ActivityManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.MotionEvent
import android.media.*
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.*
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.net.URL
import java.net.HttpURLConnection
import java.util.zip.ZipInputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class CaptureService : Service() {
    companion object {
        val ACTION_STOP = "com.subtitulos.live.action.STOP"
        private val startGuard = AtomicBoolean(false)
    }
    @Volatile private var run = false
    private val translationVersion = AtomicInteger(0)
    @Volatile private var captureThread: Thread? = null
    @Volatile private var rec: AudioRecord? = null
    private var mp: MediaProjection? = null
    private var tv: TextView? = null
    private var statusView: TextView? = null
    private var overlayRoot: LinearLayout? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private data class SubtitleLine(var text: String, val translated: Boolean, var live: Boolean)
    private val subtitleLines = ArrayList<SubtitleLine>()
    @Volatile private var currentStatus = "Iniciando…"
    @Volatile private var modelDownloadConnection: HttpURLConnection? = null
    @Volatile private var last = ""
    @Volatile private var ready = false
    private var partialJob: Runnable? = null
    private var translator: Translator? = null
    private val ui = Handler(Looper.getMainLooper())

    fun showDownloadNotification(title: String, progress: Int? = null, complete: Boolean = false) {
        try {
            val manager = getSystemService(NotificationManager::class.java)
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(NotificationChannel("language_downloads", "Descargas de idiomas", NotificationManager.IMPORTANCE_LOW))
            }
            val builder = if (android.os.Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "language_downloads")
                else @Suppress("DEPRECATION") Notification.Builder(this)
            builder.setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(if (complete) "Idioma instalado" else title)
                .setContentText(if (complete) "Ya está listo para usar." else "Descargando archivos del idioma…")
                .setOngoing(!complete).setAutoCancel(complete)
            if (progress == null) builder.setProgress(0, 0, !complete)
            else builder.setProgress(100, progress.coerceIn(0, 100), false)
            manager.notify(2, builder.build())
            if (complete) ui.postDelayed({ manager.cancel(2) }, 5000L)
        } catch (e: Exception) { ErrorLog.record(this, "No se pudo mostrar notificación de descarga", e) }
    }

    fun isCaptureRunning(): Boolean = run

    fun attachModelDownloadConnection(connection: HttpURLConnection) {
        modelDownloadConnection = connection
        if (!run) connection.disconnect()
    }

    fun clearModelDownloadConnection(connection: HttpURLConnection) {
        if (modelDownloadConnection === connection) modelDownloadConnection = null
    }

    fun cancelModelDownload() {
        try { modelDownloadConnection?.disconnect() } catch (_: Exception) {}
        modelDownloadConnection = null
        try { getSystemService(NotificationManager::class.java).cancel(2) } catch (_: Exception) {}
    }

    override fun onBind(i: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i == null) { stopSelf(); return START_NOT_STICKY }
        if (i.action == ACTION_STOP) {
            run = false
            cancelModelDownload()
            translationVersion.incrementAndGet()
            partialJob?.let { ui.removeCallbacks(it) }
            partialJob = null
            try { rec?.stop() } catch (_: Exception) {}
            try { mp?.stop() } catch (_: Exception) {}
            stopSelf()
            return START_NOT_STICKY
        }
        if (!startGuard.compareAndSet(false, true)) {
            ui.post {
                android.widget.Toast.makeText(this, "Ya hay una sesión activa o cerrándose", android.widget.Toast.LENGTH_SHORT).show()
                updateStatus("Ya hay una sesión activa o cerrándose")
            }
            return START_NOT_STICKY
        }
        val projectionData = i.getParcelableExtra<Intent>("data") ?: run {
            startGuard.set(false); stopSelf(); return START_NOT_STICKY
        }
        val proj: MediaProjection
        try {
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel("sub", "Subtítulos", NotificationManager.IMPORTANCE_LOW))
            startForeground(
                1,
                Notification.Builder(this, "sub").setContentTitle("Subtítulos en vivo activos")
                    .setSmallIcon(android.R.drawable.ic_btn_speak_now).build(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
            proj = getSystemService(MediaProjectionManager::class.java)
                .getMediaProjection(i.getIntExtra("rc", 0), projectionData)
        } catch (e: LinkageError) {
            ErrorLog.record(this, "Error nativo al iniciar MediaProjection/servicio", e)
            startGuard.set(false); stopSelf(); return START_NOT_STICKY
        } catch (e: Exception) {
            ErrorLog.record(this, "Error al iniciar MediaProjection/servicio", e)
            startGuard.set(false); stopSelf(); return START_NOT_STICKY
        }
        val sourceName = i.getStringExtra("source") ?: "Español"
        val targetName = i.getStringExtra("target") ?: "Español"
        val (lc, modelName, src) = LANGS[sourceName] ?: LANGS["Español"]!!
        val targetLang = LANGS[targetName]?.third ?: TranslateLanguage.SPANISH
        val targetCode = LANGS[targetName]?.first ?: "es"
        val sameLanguage = sourceName == targetName
        val online = i.getBooleanExtra("online", false) && !sameLanguage
        val offline = i.getBooleanExtra("offline", true) && !sameLanguage
        mp = proj
        try {
            proj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                run = false
                stopSelf()
            }
        }, ui)
        overlay()

        val tr = if (offline) Translation.getClient(
            TranslatorOptions.Builder().setSourceLanguage(src).setTargetLanguage(targetLang).build()
        ) else null
        translator = tr
        if (tr != null) {
            if (lc != "ja") updateStatus("Instalando idioma para traducción…")
            if (lc != "ja") showDownloadNotification("Instalando idioma de traducción")
            tr.downloadModelIfNeeded(DownloadConditions.Builder().build())
                .addOnSuccessListener {
                    ready = true
                    if (lc != "ja") showDownloadNotification("Idioma de traducción", complete = true)
                    if (lc != "ja") updateStatus("Escuchando…")
                }
                .addOnFailureListener {
                    ErrorLog.record(this@CaptureService, "Error al instalar idioma de traducción", it)
                    ready = false
                    if (lc != "ja") showDownloadNotification("Error al instalar idioma", complete = true)
                    if (lc != "ja") updateStatus("No se pudo preparar el modo sin Internet: ${it.message}")
                }
        } else {
            ready = false
            updateStatus(
                if (sameLanguage) "Prueba de velocidad: reconocimiento directo"
                else if (online) "Preparando traducción por Internet…"
                else "Modo de traducción no disponible"
            )
        }

        run = true
        val worker = thread(start = false) {
            var localRec: AudioRecord? = null
            var localStreaming: StreamingAsr? = null
            var localOffline: OfflineAsr? = null
            var localRecognizer: Recognizer? = null
            var localModel: Model? = null
            try {
                val memoryManager = getSystemService(ActivityManager::class.java)
                val memoryInfo = ActivityManager.MemoryInfo()
                memoryManager.getMemoryInfo(memoryInfo)
                val conservativeMemoryMode = memoryManager.isLowRamDevice || memoryInfo.lowMemory ||
                    memoryInfo.availMem < 512L * 1024L * 1024L
                val offlineAsr = if (lc == "es" || lc == "ja") {
                    OfflineAsr(this@CaptureService, lc)
                } else null
                localOffline = offlineAsr
                check(run) { "Inicio cancelado" }
                val streaming = if (lc == "en" && !conservativeMemoryMode) try {
                    StreamingAsr(this@CaptureService, lc)
                } catch (e: LinkageError) {
                    updateStatus("Motor Sherpa no disponible: " + e.message)
                    throw e
                } catch (e: Exception) {
                    updateStatus("No se pudo cargar el modelo inglés: " + e.message)
                    throw e
                } else null
                localStreaming = streaming
                check(run) { "Inicio cancelado" }
                if (conservativeMemoryMode && lc == "en") updateStatus("Modo de memoria reducida: usando reconocimiento ligero")
                val recog = if (offlineAsr == null && streaming == null) {
                    val model = loadModel(lc, modelName)
                    localModel = model
                    check(run) { "Inicio cancelado" }
                    Recognizer(model, 16000f)
                } else null
                localRecognizer = recog
                check(run) { "Inicio cancelado" }
                val cfg = AudioPlaybackCaptureConfiguration.Builder(proj)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build()
                val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(16000).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
                val minBuffer = AudioRecord.getMinBufferSize(
                    16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
                )
                check(minBuffer > 0) { "Android no admite captura de audio a 16 kHz" }
                check(run) { "Inicio cancelado" }
                val r = AudioRecord.Builder().setAudioPlaybackCaptureConfig(cfg)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(maxOf(minBuffer * 2, 32000)).build()
                check(r.state == AudioRecord.STATE_INITIALIZED) {
                    r.release()
                    "No se pudo iniciar la captura de audio interno"
                }
                localRec = r
                rec = r
                check(run) { "Inicio cancelado" }
                r.startRecording()
                check(r.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    "Android no inició la captura de audio"
                }
                updateStatus("Escuchando…")
                val buf = ByteArray(4096)
                while (run) {
                    val n = r.read(buf, 0, buf.size)
                    if (n < 0) throw IllegalStateException("La captura de audio se interrumpió (código $n)")
                    if (n == 0) continue
                    val asrStartedAt = System.nanoTime()
                    val result = when {
                        offlineAsr != null -> offlineAsr.accept(buf, n)
                        streaming != null -> streaming.accept(buf, n)
                        else -> {
                            val finalSegment = recog!!.acceptWaveForm(buf, n)
                            val value = JSONObject(if (finalSegment) recog.result else recog.partialResult)
                                .optString(if (finalSegment) "text" else "partial")
                            Pair(value, finalSegment)
                        }
                    }
                    val asrProcessingMs = (System.nanoTime() - asrStartedAt) / 1_000_000L
                    val t = result.first
                    val fin = result.second
                    if (fin && t.isBlank()) last = ""
                    if (t.isNotBlank() && (t != last || fin)) {
                        updateStatus(
                            if (sameLanguage) "Prueba de velocidad · reconocimiento ${asrProcessingMs} ms"
                            else "Escuchando · procesamiento ${asrProcessingMs} ms"
                        )
                        last = t
                        val version = translationVersion.incrementAndGet()
                        if (fin) {
                            partialJob?.let { ui.removeCallbacks(it) }
                            partialJob = null
                        }
                        if (sameLanguage) {
                            ui.post { if (run && version == translationVersion.get()) say(t, fin, true) }
                        } else {
                            ui.post { if (run && version == translationVersion.get()) say(t, fin, false) }
                            if (!fin) {
                            // Nunca mostrar el reconocimiento original como si fuera la traducción.
                            // Traducir también los parciales, con una pequeña espera para evitar
                            // enviar una petición por cada fragmento de audio.
                            schedulePartialTranslation(t, lc, targetCode, online, offline, tr)
                            } else if (online) {
                            thread {
                                try {
                                    val translated = translateOnline(t, lc, targetCode)
                                    ui.post { if (run && version == translationVersion.get()) say(translated, true, true) }
                                } catch (e: Exception) {
                                    if (offline && ready && tr != null) {
                                        ui.post {
                                            if (run && version == translationVersion.get()) {
                                                tr.translate(t)
                                                    .addOnSuccessListener { if (run && version == translationVersion.get()) say(it, true, true) }
                                                    .addOnFailureListener { if (run && version == translationVersion.get()) say("Falló la traducción: ${it.message}", true, true) }
                                            }
                                        }
                                    } else if (run && version == translationVersion.get()) {
                                        say("Error de traducción por Internet: ${e.message}", false, true)
                                    }
                                }
                            }
                        } else if (offline && ready && tr != null) {
                            ui.post {
                                if (run && version == translationVersion.get()) {
                                    tr.translate(t)
                                        .addOnSuccessListener { if (run && version == translationVersion.get()) say(it, true, true) }
                                        .addOnFailureListener { if (run && version == translationVersion.get()) say("Error sin Internet: ${it.message}", true, true) }
                                }
                            }
                        }
                        }
                        if (fin) last = ""
                    }
                }
            } catch (e: LinkageError) {
                ErrorLog.record(this@CaptureService, "Error nativo del motor de reconocimiento", e)
                run = false
                updateStatus("Error del motor de voz: ${e.message}")
                ui.post { stopSelf() }
            } catch (e: Exception) {
                ErrorLog.record(this@CaptureService, "Error durante captura/reconocimiento de audio", e)
                run = false
                updateStatus("Error de captura: ${e.message}")
                ui.post { stopSelf() }
            } finally {
                run = false
                rec = null
                try { localRec?.stop() } catch (_: Exception) {}
                try { localRec?.release() } catch (_: Exception) {}
                try { localStreaming?.close() } catch (_: Exception) {}
                try { localOffline?.close() } catch (_: Exception) {}
                try { localRecognizer?.close() } catch (_: Exception) {}
                try { localModel?.close() } catch (_: Exception) {}
                try { tr?.close() } catch (_: Exception) {}
                translator = null
                ready = false
                captureThread = null
            }
        }
        captureThread = worker
        worker.start()
    } catch (e: LinkageError) {
        ErrorLog.record(this, "Error nativo al preparar el servicio", e)
        run = false
        try { translator?.close() } catch (_: Exception) {}
        translator = null; ready = false
        try { proj.stop() } catch (_: Exception) {}
        mp = null; stopSelf(); return START_NOT_STICKY
    } catch (e: Exception) {
        ErrorLog.record(this, "Error al preparar el servicio de captura", e)
        run = false
        try { translator?.close() } catch (_: Exception) {}
        translator = null
        ready = false
        try { proj.stop() } catch (_: Exception) {}
        mp = null
        stopSelf()
        return START_NOT_STICKY
    }
    return START_NOT_STICKY
    }

    private fun loadModel(lc: String, name: String): Model {
        val dir = File(filesDir, "model-$lc")
        if (!dir.exists()) {
            updateStatus("Descargando idioma ${LANGS.entries.firstOrNull { it.value.first == lc }?.key ?: lc}…")
            showDownloadNotification("Descargando idioma ${LANGS.entries.firstOrNull { it.value.first == lc }?.key ?: lc}")
            val tempDir = File(filesDir, "model-$lc.tmp")
            val zip = File(cacheDir, "model-$lc.zip")
            tempDir.deleteRecursively(); zip.delete()
            try {
                val connection = URL("https://alphacephei.com/vosk/models/$name.zip").openConnection() as HttpURLConnection
                connection.connectTimeout = 20000
                connection.readTimeout = 120000
                try {
                    val code = connection.responseCode
                    if (code !in 200..299) throw IllegalStateException("Descarga Vosk fallida: HTTP $code")
                    val total = connection.contentLengthLong
                    connection.inputStream.use { input ->
                        zip.outputStream().buffered().use { output ->
                            val buffer = ByteArray(32768)
                            var copied = 0L
                            var lastProgress = -1
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                if (n == 0) continue
                                output.write(buffer, 0, n)
                                copied += n
                                if (total > 0) {
                                    val percent = ((copied * 100) / total).toInt().coerceIn(0, 100)
                                    if (percent != lastProgress) {
                                        lastProgress = percent
                                        showDownloadNotification("Descargando idioma ${LANGS.entries.firstOrNull { it.value.first == lc }?.key ?: lc}", percent)
                                    }
                                }
                            }
                        }
                    }
                } finally { connection.disconnect() }
                tempDir.mkdirs()
                ZipInputStream(zip.inputStream()).use { z ->
                    var e = z.nextEntry
                    while (e != null) {
                        val rel = e.name.substringAfter("/", "")
                        if (rel.isNotEmpty()) {
                            val f = File(tempDir, rel)
                            if (!f.canonicalPath.startsWith(tempDir.canonicalPath + File.separator)) throw SecurityException("zip inválido")
                            if (e.isDirectory) f.mkdirs() else { f.parentFile!!.mkdirs(); f.outputStream().use { z.copyTo(it) } }
                        }
                        e = z.nextEntry
                    }
                }
                check(tempDir.listFiles()?.isNotEmpty() == true) { "El idioma descargado está vacío" }
                if (dir.exists()) dir.deleteRecursively()
                check(tempDir.renameTo(dir)) { "No se pudo instalar el idioma" }
                showDownloadNotification("Idioma ${LANGS.entries.firstOrNull { it.value.first == lc }?.key ?: lc}", complete = true)
            } catch (e: Exception) {
                ErrorLog.record(this, "Error al descargar o instalar idioma ${lc}", e)
                showDownloadNotification("Error al instalar idioma", complete = true)
                tempDir.deleteRecursively()
                throw e
            } finally { zip.delete() }
        }
        return Model(dir.path)
    }

    private fun translateOnline(text: String, source: String, target: String): String {
        val connection = URL("https://translate.argosopentech.com/translate").openConnection() as java.net.HttpURLConnection
        connection.requestMethod = "POST"
        connection.connectTimeout = 5000
        connection.readTimeout = 8000
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        val body = JSONObject().put("q", text).put("source", source).put("target", target).toString()
        try {
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (code !in 200..299) throw IllegalStateException("Servidor HTTP $code: $response")
            val translated = JSONObject(response).optString("translatedText")
            if (translated.isBlank()) throw IllegalStateException("El servidor no devolvió texto traducido")
            return translated
        } finally {
            connection.disconnect()
        }
    }

    private fun schedulePartialTranslation(
        text: String, source: String, target: String,
        online: Boolean, offline: Boolean, translator: Translator?
    ) {
        partialJob?.let { ui.removeCallbacks(it) }
        val version = translationVersion.get()
        val job = Runnable {
            if (!run || text != last || version != translationVersion.get()) return@Runnable
            if (online) {
                thread {
                    try {
                        val translated = translateOnline(text, source, target)
                        ui.post { if (run && text == last && version == translationVersion.get()) say(translated, false, true) }
                    } catch (_: Exception) {
                        if (offline && ready && translator != null) {
                            ui.post {
                                if (run && text == last && version == translationVersion.get()) {
                                    translator.translate(text)
                                        .addOnSuccessListener { if (run && text == last && version == translationVersion.get()) say(it, false, true) }
                                        .addOnFailureListener { if (run && text == last && version == translationVersion.get()) say("Error en traducción sin Internet: ${it.message}", false, true) }
                                }
                            }
                        }
                    }
                }
            } else if (offline && ready && translator != null) {
                translator.translate(text)
                    .addOnSuccessListener { if (run && text == last && version == translationVersion.get()) say(it, false, true) }
                    .addOnFailureListener { if (run && text == last && version == translationVersion.get()) say("Error en traducción sin Internet: ${it.message}", false, true) }
            }
        }
        partialJob = job
        ui.postDelayed(job, if (source == "ja") 160L else 250L)
    }

    private fun overlay() {
        val status = TextView(this).apply {
            setTextColor(0xCCFFFFFF.toInt())
            textSize = 12f
            gravity = Gravity.CENTER
        }
        val subtitles = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 20f
            gravity = Gravity.CENTER
            setPadding(18, 8, 18, 8)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(18, 12, 18, 12)
            setBackgroundColor(0xB3000000.toInt())
            addView(status, LinearLayout.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT
            ))
            addView(subtitles, LinearLayout.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT
            ))
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        lp.y = 180
        root.setOnTouchListener(object : android.view.View.OnTouchListener {
            private var startX = 0
            private var startY = 0
            private var touchX = 0f
            private var touchY = 0f
            override fun onTouch(view: android.view.View, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = lp.x
                        startY = lp.y
                        touchX = event.rawX
                        touchY = event.rawY
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        lp.x = startX + (event.rawX - touchX).toInt()
                        lp.y = startY + (event.rawY - touchY).toInt()
                        val metrics = resources.displayMetrics
                        lp.x = lp.x.coerceIn(-metrics.widthPixels / 2, metrics.widthPixels / 2)
                        lp.y = lp.y.coerceIn(0, metrics.heightPixels - 80)
                        try { getSystemService(WindowManager::class.java).updateViewLayout(root, lp) }
                        catch (_: Exception) {}
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> return true
                }
                return false
            }
        })
        getSystemService(WindowManager::class.java).addView(root, lp)
        tv = subtitles
        statusView = status
        overlayRoot = root
        overlayParams = lp
        renderOverlay()
    }

    private fun renderOverlay() {
        statusView?.text = currentStatus
        val visible = subtitleLines.takeLast(2)
        val builder = SpannableStringBuilder()
        val alphaByAge = intArrayOf(255, 220, 180, 145)
        visible.forEachIndexed { index, line ->
            if (index > 0) builder.append("\n")
            val start = builder.length
            builder.append(line.text)
            val age = visible.lastIndex - index
            val alpha = alphaByAge[age.coerceIn(0, 3)]
            val base = if (line.translated) 0xFF55A7FF.toInt() else Color.WHITE
            val color = (alpha shl 24) or (base and 0x00FFFFFF)
            builder.setSpan(ForegroundColorSpan(color), start, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        tv?.text = builder
    }
    fun updateStatus(s: String) {
        currentStatus = s
        ui.post { renderOverlay() }
    }
    private fun say(s: String, completed: Boolean = false, translated: Boolean = false) {
        if (s.isBlank()) return
        ui.post {
            val activeLine = subtitleLines.lastOrNull { it.translated == translated && it.live }
            if (activeLine != null) {
                activeLine.text = s
                if (completed) activeLine.live = false
            } else {
                subtitleLines.add(SubtitleLine(s, translated, !completed))
            }
            while (subtitleLines.size > 2) subtitleLines.removeAt(0)
            renderOverlay()
        }
    }

    override fun onDestroy() {
        run = false
        cancelModelDownload()
        translationVersion.incrementAndGet()
        partialJob?.let { ui.removeCallbacks(it) }
        partialJob = null
        val r = rec
        try { r?.stop() } catch (_: Exception) {}
        val worker = captureThread
        val projection = mp
        mp = null
        thread(name = "capture-cleanup") {
            try {
                if (worker != null && worker !== Thread.currentThread()) worker.join()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } finally {
                try { projection?.stop() } catch (_: Exception) {}
                startGuard.set(false)
            }
        }
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        val root = overlayRoot
        if (root != null) {
            try { getSystemService(WindowManager::class.java).removeViewImmediate(root) } catch (_: Exception) {}
        }
        tv = null
        statusView = null
        overlayRoot = null
        overlayParams = null
        subtitleLines.clear()
        ready = false
        super.onDestroy()
    }
}
