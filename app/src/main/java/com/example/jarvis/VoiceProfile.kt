package com.example.jarvis

import java.util.Locale

data class VoiceProfile(
    val name: String,
    val gender: String, // "male", "female", "neutral"
    val locale: Locale,
    val pitch: Float,
    val speechRate: Float,
    val characteristics: List<String>
) {
    companion object {
        val JARVIS = VoiceProfile(
            name = "J.A.R.V.I.S.",
            gender = "male",
            locale = Locale.UK, // J.A.R.V.I.S. is famously British!
            pitch = 0.82f,      // Calm, deeper voice
            speechRate = 0.92f, // Slightly slower speech rate
            characteristics = listOf("Male", "Calm", "Professional", "Intelligent")
        )

        val FRIDAY = VoiceProfile(
            name = "F.R.I.D.A.Y.",
            gender = "female",
            locale = Locale.US,
            pitch = 1.15f,      // Warm tone
            speechRate = 1.05f, // Conversational, friendly
            characteristics = listOf("Female", "Warm", "Friendly", "Conversational")
        )
    }
}
