package com.example.jarvis

interface VoiceProvider {
    fun speak(text: String, onDone: () -> Unit)
    fun stopSpeaking()
    fun shutdown()
}
