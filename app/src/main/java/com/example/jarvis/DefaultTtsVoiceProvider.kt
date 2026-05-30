package com.example.jarvis

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

class DefaultTtsVoiceProvider(
    private val context: Context,
    private val voiceProfile: VoiceProfile
) : VoiceProvider, TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    private var isInitialized = false
    private var pendingSpeakText: String? = null
    private var pendingOnDone: (() -> Unit)? = null

    init {
        tts = TextToSpeech(context, this)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.let {
                val result = it.setLanguage(voiceProfile.locale)
                if (result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED) {
                    isInitialized = true
                    applyVoiceProfile()
                    
                    it.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) {
                            pendingOnDone?.invoke()
                        }
                        @Deprecated("Deprecated")
                        override fun onError(utteranceId: String?) {
                            pendingOnDone?.invoke()
                        }
                    })

                    pendingSpeakText?.let { text ->
                        speak(text, pendingOnDone ?: {})
                        pendingSpeakText = null
                        pendingOnDone = null
                    }
                }
            }
        }
    }

    private fun applyVoiceProfile() {
        if (!isInitialized || tts == null) return
        try {
            tts?.setPitch(voiceProfile.pitch)
            tts?.setSpeechRate(voiceProfile.speechRate)

            val voices = tts?.voices
            val genderPref = voiceProfile.gender
            val targetLang = voiceProfile.locale.language
            val targetCountry = voiceProfile.locale.country

            if (!voices.isNullOrEmpty()) {
                val localeVoices = voices.filter { voice ->
                    voice.locale != null &&
                    voice.locale.language.equals(targetLang, ignoreCase = true) &&
                    (targetCountry.isEmpty() || voice.locale.country.equals(targetCountry, ignoreCase = true))
                }

                android.util.Log.d("VOICE", "Available voices for ${voiceProfile.locale}: ${localeVoices.map { it.name }}")

                var matchedVoice = localeVoices.firstOrNull { voice ->
                    val nameLower = voice.name.lowercase()
                    nameLower.contains(genderPref.lowercase())
                }

                if (matchedVoice == null) {
                    matchedVoice = if (genderPref.equals("male", ignoreCase = true)) {
                        localeVoices.firstOrNull { voice ->
                            val nameLower = voice.name.lowercase()
                            nameLower.contains("iol") || 
                            nameLower.contains("iom") || 
                            nameLower.contains("rgf") || 
                            nameLower.contains("mdf") || 
                            nameLower.contains("lpf") || 
                            nameLower.contains("yma") ||
                            nameLower.contains("rjs") || 
                            nameLower.contains("gdb") || 
                            nameLower.contains("gbd") ||
                            nameLower.contains("male")
                        }
                    } else {
                        localeVoices.firstOrNull { voice ->
                            val nameLower = voice.name.lowercase()
                            nameLower.contains("sfg") || 
                            nameLower.contains("tpf") || 
                            nameLower.contains("iod") || 
                            nameLower.contains("iog") || 
                            nameLower.contains("jcd") ||
                            nameLower.contains("kpt") || 
                            nameLower.contains("aud") ||
                            nameLower.contains("female")
                        }
                    }
                }

                if (matchedVoice == null) {
                    matchedVoice = localeVoices.firstOrNull { !it.isNetworkConnectionRequired }
                        ?: localeVoices.firstOrNull()
                }

                if (matchedVoice != null) {
                    android.util.Log.d("VOICE", "Selected voice for ${voiceProfile.name}: ${matchedVoice.name}")
                    tts?.voice = matchedVoice
                } else {
                    android.util.Log.d("VOICE", "No matching voice found for ${voiceProfile.name}, using system default.")
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun speak(text: String, onDone: () -> Unit) {
        if (!isInitialized || tts == null) {
            pendingSpeakText = text
            pendingOnDone = onDone
            return
        }
        pendingOnDone = onDone
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "TTS_PROVIDER_RESPONSE")
    }

    override fun stopSpeaking() {
        if (isInitialized) {
            tts?.stop()
        }
    }

    override fun shutdown() {
        tts?.shutdown()
        tts = null
    }
}
