package com.sri.explorerdex.io

import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech
import java.util.Locale

/** Offline speech through Android's TTS engine. Voices are the phone's "language packs":
 *  install or remove them in the system voice-data screen (needs internet once). */
class Speaker(private val context: Context) {
    private var ready = false
    private val tts = TextToSpeech(context) { ready = it == TextToSpeech.SUCCESS }
    private var counter = 0

    fun canSpeak(lang: String): Boolean = ready &&
        tts.isLanguageAvailable(Locale.forLanguageTag(lang)) >= TextToSpeech.LANG_AVAILABLE &&
        tts.voices.orEmpty().any { it.locale.language == Locale.forLanguageTag(lang).language &&
            !it.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) && !it.isNetworkConnectionRequired }

    fun installedLanguages(): List<String> = if (!ready) emptyList() else
        tts.voices.orEmpty().filter { !it.isNetworkConnectionRequired &&
            !it.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
            .map { it.locale.language }.distinct().sorted()

    fun say(text: String, lang: String) {
        if (!ready || text.isBlank()) return
        val loc = Locale.forLanguageTag(lang)
        if (tts.language?.language != loc.language) tts.language = loc
        tts.speak(text.trim(), TextToSpeech.QUEUE_ADD, null, "dex${counter++}")
    }

    val speaking get() = ready && tts.isSpeaking

    fun stop() { if (ready) tts.stop() }

    fun openVoiceSettings() {
        val i = Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(i) }.onFailure {
            context.startActivity(Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun stream(lang: String) = SentenceStream(this, lang)

    fun shutdown() = tts.shutdown()
}

/** Speaks each finished sentence while Gemma is still generating the next. */
class SentenceStream(private val sp: Speaker, private val lang: String) {
    private val buf = StringBuilder()
    private val end = Regex("(?<=[.!?。！？])\\s+|\\n+")

    fun feed(t: String) {
        buf.append(t)
        val parts = buf.split(end)
        for (s in parts.dropLast(1)) sp.say(s, lang)
        buf.setLength(0); buf.append(parts.last())
    }

    fun flush() { sp.say(buf.toString(), lang); buf.setLength(0) }
}
