package com.subtitulos.live

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.sqrt

/**
 * Offline Sherpa models fed in silence-delimited chunks to provide simulated live captions.
 * Only the selected language model is loaded, never both at once.
 */
class OfflineAsr(private val service: CaptureService, private val language: String) {
    private data class Spec(
        val folder: String,
        val archive: String,
        val encoder: String,
        val decoder: String,
        val joiner: String,
        val modelType: String
    )

    private val spec = when (language) {
        "es" -> Spec(
            "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8",
            "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2",
            "encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "nemo_transducer"
        )
        "ja" -> Spec(
            "sherpa-onnx-zipformer-ja-reazonspeech-2024-08-01",
            "sherpa-onnx-zipformer-ja-reazonspeech-2024-08-01.tar.bz2",
            "encoder-epoch-99-avg-1.int8.onnx",
            "decoder-epoch-99-avg-1.int8.onnx",
            "joiner-epoch-99-avg-1.int8.onnx",
            "zipformer"
        )
        else -> error("No hay modelo offline grande para $language")
    }

    private val folder = File(service.filesDir, spec.folder)
    private val required = listOf(spec.encoder, spec.decoder, spec.joiner, "tokens.txt")
    private val recognizer: OfflineRecognizer
    private val pending = ArrayList<Short>(16000 * 8)
    private var silenceSamples = 0
    private val minChunkSamples = 16000
    private val silenceLimitSamples = 9600 // 600 ms
    private val maxChunkSamples = 16000 * 8

    init {
        installModel()
        val transducer = OfflineTransducerModelConfig.builder()
            .setEncoder(File(folder, spec.encoder).absolutePath)
            .setDecoder(File(folder, spec.decoder).absolutePath)
            .setJoiner(File(folder, spec.joiner).absolutePath)
            .build()
        val model = OfflineModelConfig.builder()
            .setTransducer(transducer)
            .setTokens(File(folder, "tokens.txt").absolutePath)
            .setNumThreads(2)
            .setProvider("cpu")
            .setModelType(spec.modelType)
            .build()
        val config = OfflineRecognizerConfig.builder()
            .setOfflineModelConfig(model)
            .setDecodingMethod("greedy_search")
            .build()
        recognizer = OfflineRecognizer(config)
    }

    private fun installModel() {
        if (required.all { File(folder, it).isFile && File(folder, it).length() > 0 }) return
        folder.deleteRecursively()
        folder.mkdirs()
        val archive = File(service.cacheDir, spec.archive)
        val connection = URL(
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/" + spec.archive
        ).openConnection() as HttpURLConnection
        connection.connectTimeout = 30000
        connection.readTimeout = 900000
        connection.instanceFollowRedirects = true
        service.attachModelDownloadConnection(connection)
        try {
            check(service.isCaptureRunning()) { "Descarga cancelada" }
            service.updateStatus("Descargando modelo grande ${if (language == "es") "español" else "japonés"}…")
            service.showDownloadNotification("Descargando modelo ${if (language == "es") "Español" else "Japonés"}")
            val code = connection.responseCode
            check(code in 200..299) { "Descarga del modelo fallida: HTTP $code" }
            val total = connection.contentLengthLong
            connection.inputStream.use { input ->
                archive.outputStream().buffered().use { output ->
                    val buffer = ByteArray(65536)
                    var copied = 0L
                    var lastProgress = -1
                    while (true) {
                        check(service.isCaptureRunning()) { "Descarga cancelada" }
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        output.write(buffer, 0, count)
                        copied += count
                        if (total > 0) {
                            val progress = ((copied * 100) / total).toInt().coerceIn(0, 100)
                            if (progress != lastProgress) {
                                lastProgress = progress
                                service.showDownloadNotification(
                                    "Descargando modelo ${if (language == "es") "Español" else "Japonés"}",
                                    progress
                                )
                            }
                        }
                    }
                }
            }
            check(archive.length() > 0) { "El archivo descargado está vacío" }
        } catch (e: Exception) {
            archive.delete()
            folder.deleteRecursively()
            if (service.isCaptureRunning()) service.showDownloadNotification("Error al descargar modelo", complete = true)
            throw e
        } finally {
            connection.disconnect()
            service.clearModelDownloadConnection(connection)
        }

        try {
            check(service.isCaptureRunning()) { "Instalación cancelada" }
            service.updateStatus("Instalando modelo ${if (language == "es") "español" else "japonés"}…")
            service.showDownloadNotification("Instalando modelo ${if (language == "es") "Español" else "Japonés"}")
            TarArchiveInputStream(
                BufferedInputStream(BZip2CompressorInputStream(BufferedInputStream(archive.inputStream())))
            ).use { tar ->
                var entry = tar.nextTarEntry
                while (entry != null) {
                    check(service.isCaptureRunning()) { "Instalación cancelada" }
                    val entryName = entry.name.trimStart('/')
                    val relative = if (entryName.startsWith(spec.folder + "/")) entryName.removePrefix(spec.folder + "/") else entryName
                    if (relative.isNotBlank()) {
                        val destination = File(folder, relative)
                        check(destination.canonicalPath.startsWith(folder.canonicalPath + File.separator)) {
                            "Ruta inválida dentro del paquete del modelo"
                        }
                        if (entry.isDirectory) destination.mkdirs()
                        else {
                            destination.parentFile?.mkdirs()
                            destination.outputStream().buffered().use { tar.copyTo(it) }
                        }
                    }
                    entry = tar.nextTarEntry
                }
            }
            check(required.all { File(folder, it).isFile && File(folder, it).length() > 0 }) {
                "El paquete del modelo está incompleto"
            }
            check(service.isCaptureRunning()) { "Instalación cancelada" }
            service.showDownloadNotification(
                "Modelo ${if (language == "es") "Español" else "Japonés"}",
                complete = true
            )
            service.updateStatus("Modelo instalado. Preparando reconocimiento…")
        } catch (e: Exception) {
            folder.deleteRecursively()
            if (service.isCaptureRunning()) service.showDownloadNotification("Error al instalar modelo", complete = true)
            throw e
        } finally {
            archive.delete()
        }
    }

    /** Returns a final result after a pause or an 8-second safety boundary. */
    fun accept(bytes: ByteArray, length: Int): Pair<String, Boolean> {
        val count = length / 2
        if (count <= 0) return Pair("", false)
        var energy = 0.0
        for (i in 0 until count) {
            val value = ((bytes[i * 2].toInt() and 0xff) or (bytes[i * 2 + 1].toInt() shl 8)).toShort()
            pending.add(value)
            val normalized = value.toDouble() / 32768.0
            energy += normalized * normalized
        }
        val rms = sqrt(energy / count)
        if (rms < 0.012) silenceSamples += count else silenceSamples = 0
        val shouldDecode = pending.size >= minChunkSamples &&
            (silenceSamples >= silenceLimitSamples || pending.size >= maxChunkSamples)
        if (!shouldDecode) return Pair("", false)

        val samples = FloatArray(pending.size) { pending[it] / 32768.0f }
        pending.clear()
        silenceSamples = 0
        val stream = recognizer.createStream()
        return try {
            stream.acceptWaveform(samples, 16000)
            recognizer.decode(stream)
            Pair(recognizer.getResult(stream).text.trim(), true)
        } finally {
            stream.release()
        }
    }

    fun close() {
        recognizer.release()
        pending.clear()
    }
}
