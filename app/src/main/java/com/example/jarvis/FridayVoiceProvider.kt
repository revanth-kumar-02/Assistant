package com.example.jarvis

import android.content.Context

class FridayVoiceProvider(context: Context) : VoiceProvider {
    private val ttsProvider = DefaultTtsVoiceProvider(
        context = context,
        voiceProfile = VoiceProfile.FRIDAY
    )

    override fun speak(text: String, onDone: () -> Unit) {
        android.util.Log.d("VOICE", "[VOICE]\nAssistant=Friday\nProvider=AndroidTTS")
        ttsProvider.speak(text, onDone)
    }

    override fun stopSpeaking() {
        ttsProvider.stopSpeaking()
    }

    override fun shutdown() {
        ttsProvider.shutdown()
    }
}
