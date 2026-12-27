package com.subtitulos.live

import com.google.mlkit.nl.translate.TranslateLanguage

val LANGS = linkedMapOf(
    "Español" to Triple("es", "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8", TranslateLanguage.SPANISH),
    "Japonés" to Triple("ja", "sherpa-onnx-zipformer-ja-reazonspeech-2024-08-01", TranslateLanguage.JAPANESE),
    "Inglés" to Triple("en", "vosk-model-small-en-us-0.15", TranslateLanguage.ENGLISH),
)
