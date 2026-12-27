package com.subtitulos.live

import com.google.mlkit.nl.translate.TranslateLanguage

val LANGS = linkedMapOf(
    "Español" to Triple("es", "vosk-model-small-es-0.42", TranslateLanguage.SPANISH),
    "Japonés" to Triple("ja", "vosk-model-small-ja-0.22", TranslateLanguage.JAPANESE),
    "Inglés" to Triple("en", "vosk-model-small-en-us-0.15", TranslateLanguage.ENGLISH),
)
