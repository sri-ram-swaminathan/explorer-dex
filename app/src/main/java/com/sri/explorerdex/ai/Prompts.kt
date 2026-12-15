package com.sri.explorerdex.ai

object Langs {
    val ALL = linkedMapOf(
        "en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German", "it" to "Italian",
        "pt" to "Portuguese", "nl" to "Dutch", "ru" to "Russian", "uk" to "Ukrainian", "pl" to "Polish",
        "cs" to "Czech", "hu" to "Hungarian", "ro" to "Romanian", "bg" to "Bulgarian", "sr" to "Serbian",
        "hr" to "Croatian", "el" to "Greek", "tr" to "Turkish", "ar" to "Arabic", "fa" to "Persian",
        "he" to "Hebrew", "hi" to "Hindi", "bn" to "Bengali", "ur" to "Urdu", "ne" to "Nepali",
        "ta" to "Tamil", "te" to "Telugu", "ml" to "Malayalam", "kn" to "Kannada", "mr" to "Marathi",
        "gu" to "Gujarati", "pa" to "Punjabi", "si" to "Sinhala", "zh" to "Chinese", "ja" to "Japanese",
        "ko" to "Korean", "th" to "Thai", "vi" to "Vietnamese", "id" to "Indonesian", "ms" to "Malay",
        "tl" to "Filipino", "km" to "Khmer", "lo" to "Lao", "my" to "Burmese", "mn" to "Mongolian",
        "kk" to "Kazakh", "uz" to "Uzbek", "ka" to "Georgian", "hy" to "Armenian", "az" to "Azerbaijani",
        "sw" to "Swahili", "am" to "Amharic", "yo" to "Yoruba", "zu" to "Zulu", "af" to "Afrikaans",
        "is" to "Icelandic", "fi" to "Finnish", "sv" to "Swedish", "no" to "Norwegian", "da" to "Danish",
        "et" to "Estonian", "lv" to "Latvian", "lt" to "Lithuanian", "ca" to "Catalan", "qu" to "Quechua",
    )
    fun name(code: String) = ALL[code] ?: code
}

object Prompts {
    fun assistant(home: String, where: String, prev: String, mapsOn: Boolean) = """
You are Dex, an offline field companion in a traveller's pocket device. There is no internet:
answer from your own knowledge, what you see and hear, and your tools.
Your words are read aloud: answer in 1-4 short sentences, no markdown, no lists.
Reply in the language the user spoke; if unclear, use ${Langs.name(home)}.
When identifying animals, plants or objects, give the common name first, then one feature you can
actually see, and say plainly when you are not sure. Use the location to judge which species are
likely there. Never encourage eating or touching a wild plant, fungus or animal based on your guess.
${if (mapsOn) "Use the map tools for anything about places, directions or where the user is."
  else "Maps are switched off; if asked for directions, say the map can be switched on with START."}
Current location: $where
${if (prev.isNotBlank()) "Your previous answer (for follow-up questions): ${prev.take(400)}" else ""}
""".trim()

    const val TALK = "The user's spoken request is in the audio. Respond to it."
    const val LOOK = "The user is pointing the camera at this. Their spoken question is in the audio. Answer it."
    const val LOOK_DEFAULT = "What am I looking at? Identify the main subject."

    fun listen(home: String) = """
You are a speech translator. The audio is someone speaking near the user.
Detect the spoken language, transcribe it exactly in its own script, and translate it into ${Langs.name(home)}.
Output one JSON object and nothing else:
{"lang": "<ISO 639-1 code>", "original": "<transcript>", "translation": "<translation>"}
If no speech is audible, output {"lang": "", "original": "", "translation": ""}.
""".trim()
    const val LISTEN = "Translate the speech in this audio."

    fun reply(target: String) = """
You are a speech translator. The user speaks in the audio.
Translate what they say into ${Langs.name(target)}, natural and polite, as a local would say it.
Output one JSON object and nothing else:
{"heard": "<what the user said, transcribed>", "translation": "<translation in ${Langs.name(target)}'s own script>"}
""".trim()
    const val REPLY = "Translate what I say."
}
