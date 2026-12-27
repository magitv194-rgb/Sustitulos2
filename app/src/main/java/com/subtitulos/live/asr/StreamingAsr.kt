package com.subtitulos.live

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder

private data class StreamingModelSpec(
    val folder: String,
    val archive: String,
    val encoder: String,
    val decoder: String,
    val joiner: String
)

class StreamingAsr(private val service: CaptureService, private val language: String) {
    private val specs = mapOf(
        "en" to StreamingModelSpec(
            "sherpa-onnx-streaming-zipformer-en-kroko-2025-08-06",
            "sherpa-onnx-streaming-zipformer-en-kroko-2025-08-06.tar.bz2",
            "encoder.onnx", "decoder.onnx", "joiner.onnx"
        ),
        "es" to StreamingModelSpec(
            "sherpa-onnx-streaming-zipformer-es-kroko-2025-08-06",
            "sherpa-onnx-streaming-zipformer-es-kroko-2025-08-06.tar.bz2",
            "encoder.onnx", "decoder.onnx", "joiner.onnx"
        ),
        "de" to StreamingModelSpec(
            "sherpa-onnx-streaming-zipformer-de-kroko-2025-08-06",
            "sherpa-onnx-streaming-zipformer-de-kroko-2025-08-06.tar.bz2",
            "encoder.onnx", "decoder.onnx", "joiner.onnx"
        ),
        "zh" to StreamingModelSpec(
            "sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30",
            "sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30.tar.bz2",
            "encoder.int8.onnx", "decoder.onnx", "joiner.int8.onnx"
        )
    )

    private val spec = specs[language] ?: error("No hay modelo streaming para " + language)
    private val folder = File(service.filesDir, spec.folder)
    private val recognizer: OnlineRecognizer
    private val stream: OnlineStream

    init {
        installModel()
        val transducer = OnlineTransducerModelConfig.builder()
            .setEncoder(File(folder, spec.encoder).absolutePath)
            .setDecoder(File(folder, spec.decoder).absolutePath)
            .setJoiner(File(folder, spec.joiner).absolutePath)
            .build()
        val model = OnlineModelConfig.builder()
            .setTransducer(transducer)
            .setTokens(File(folder, "tokens.txt").absolutePath)
            .setNumThreads(2)
            .setProvider("cpu")
            .setModelType("zipformer2")
            .build()
        val featureConfig = FeatureConfig.builder()
            .setSampleRate(16000)
            .setFeatureDim(80)
            .build()
        val config = OnlineRecognizerConfig.builder()
            .setFeatureConfig(featureConfig)
            .setOnlineModelConfig(model)
            .setEnableEndpoint(true)
            .build()
        recognizer = OnlineRecognizer(config)
        try {
            stream = recognizer.createStream()
        } catch (e: Exception) {
            recognizer.release()
            throw e
        }
    }

    private fun installModel() {
        val required = listOf(spec.encoder, spec.decoder, spec.joiner, "tokens.txt")
        if (required.all { File(folder, it).isFile && File(folder, it).length() > 0 }) return

        service.updateStatus("Descargando modelo de voz " + spec.folder + "…")
        folder.deleteRecursively()
        folder.mkdirs()
        if (language == "es") {
            val repo = "csukuangfj/sherpa-onnx-streaming-zipformer-es-kroko-2025-08-06"
            try {
                for (fileName in required) {
                    service.updateStatus("Descargando modelo español: " + fileName)
                    val destination = File(folder, fileName)
                    val temporary = File(folder, fileName + ".part")
                    val connection = URL(
                        "https://huggingface.co/" + repo + "/resolve/main/" + fileName + "?download=true"
                    ).openConnection() as HttpURLConnection
                    connection.connectTimeout = 30000
                    connection.readTimeout = 180000
                    connection.instanceFollowRedirects = true
                    try {
                        val code = connection.responseCode
                        if (code !in 200..299) throw IllegalStateException(
                            "Descarga del modelo español fallida: HTTP " + code
                        )
                        connection.inputStream.use { input ->
                            temporary.outputStream().buffered().use { output -> input.copyTo(output) }
                        }
                        check(temporary.isFile && temporary.length() > 0) {
                            "Archivo vacío del modelo español: " + fileName
                        }
                        if (destination.exists()) destination.delete()
                        check(temporary.renameTo(destination)) {
                            "No se pudo guardar " + fileName
                        }
                    } finally {
                        connection.disconnect()
                        temporary.delete()
                    }
                }
                check(required.all { File(folder, it).isFile && File(folder, it).length() > 0 }) {
                    "El modelo español quedó incompleto"
                }
            } catch (e: Exception) {
                folder.deleteRecursively()
                throw e
            }
        } else {
            val archive = File(service.cacheDir, spec.archive)
            val url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/" + spec.archive
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = 20000
            connection.readTimeout = 120000
            connection.instanceFollowRedirects = true
            try {
                val code = connection.responseCode
                if (code !in 200..299) throw IllegalStateException("Descarga Sherpa fallida: HTTP " + code)
                connection.inputStream.use { input ->
                    archive.outputStream().buffered().use { output -> input.copyTo(output) }
                }
            } finally {
                connection.disconnect()
            }

            try {
                TarArchiveInputStream(
                    BufferedInputStream(BZip2CompressorInputStream(BufferedInputStream(archive.inputStream())))
                ).use { tar ->
                    var entry = tar.nextTarEntry
                    while (entry != null) {
                        val relative = entry.name.substringAfter('/', "")
                        if (relative.isNotBlank()) {
                            val destination = File(folder, relative)
                            if (!destination.canonicalPath.startsWith(folder.canonicalPath + File.separator)) {
                                throw SecurityException("Ruta inválida dentro del modelo")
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
            } catch (e: Exception) {
                folder.deleteRecursively()
                throw e
            } finally {
                archive.delete()
            }
        }
    }

    fun accept(bytes: ByteArray, length: Int): Pair<String, Boolean> {
        val count = length / 2
        if (count <= 0) return Pair("", false)
        val shorts = ShortArray(count)
        ByteBuffer.wrap(bytes, 0, count * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shorts)
        val samples = FloatArray(count) { shorts[it] / 32768.0f }
        stream.acceptWaveform(samples, 16000)
        while (recognizer.isReady(stream)) recognizer.decode(stream)
        val text = recognizer.getResult(stream).text
        val endpoint = recognizer.isEndpoint(stream)
        if (endpoint) recognizer.reset(stream)
        return Pair(text, endpoint)
    }

    fun close() {
        stream.release()
        recognizer.release()
    }
}
