package com.example.jarvis

import android.content.Context
import java.io.File
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class JarvisVoiceProvider(private val context: Context) : VoiceProvider {

    private val fallbackTts = DefaultTtsVoiceProvider(
        context = context,
        voiceProfile = VoiceProfile.JARVIS
    )

    private val playbackLayer = AudioPlaybackLayer(context)
    private val httpClient = OkHttpClient()

    // Mode trigger for Coqui XTTS server path (can be flipped in the future)
    private val isCoquiEnabled = false
    private val coquiServerEndpoint = "http://10.0.2.2:5002/api/tts" // Standard localhost loopback inside Android Emulator

    override fun speak(text: String, onDone: () -> Unit) {
        if (isGreeting(text)) {
            android.util.Log.d("VOICE", "[VOICE]\nAssistant=Jarvis\nProvider=OriginalAsset")
            playGreetingAsset(onDone)
        } else if (isCoquiEnabled) {
            // Future Coqui XTTS Voice Cloning implementation
            android.util.Log.d("VOICE", "[VOICE]\nAssistant=Jarvis\nProvider=CoquiXTTS")
            speakWithCoquiXTTS(text, onDone)
        } else {
            // Fallback: Default Android TTS male profile
            android.util.Log.d("VOICE", "[VOICE]\nAssistant=Jarvis\nProvider=AndroidTTS")
            fallbackTts.speak(text, onDone)
        }
    }

    private fun isGreeting(text: String): Boolean {
        val lower = text.lowercase().trim()
        return lower.contains("good morning") ||
               lower.contains("good afternoon") ||
               lower.contains("good evening") ||
               lower.contains("systems online") ||
               lower.contains("standing by")
    }

    private fun playGreetingAsset(onDone: () -> Unit) {
        playbackLayer.playAsset(
            assetName = "jarvis.mp3",
            onDone = onDone,
            onError = { e ->
                e.printStackTrace()
                // Failover fallback to standard Android TTS
                fallbackTts.speak("Systems online, sir. Standing by.", onDone)
            }
        )
    }

    /**
     * Future Integration: Coqui XTTS Voice Cloning Pipeline
     * Connects to local or remote Coqui server via POST request,
     * writes raw response stream to temp file, and drives AudioPlaybackLayer.
     */
    private fun speakWithCoquiXTTS(text: String, onDone: () -> Unit) {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val jsonPayload = """
                    {
                        "text": "$text",
                        "speaker_id": "JarvisCustomClone",
                        "language": "en"
                    }
                """.trimIndent()
                
                val mediaType = "application/json; charset=utf-8".toMediaType()
                val requestBody = jsonPayload.toRequestBody(mediaType)
                
                val request = Request.Builder()
                    .url(coquiServerEndpoint)
                    .post(requestBody)
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val audioBytes = response.body?.bytes()
                        if (audioBytes != null) {
                            // Save audio file to app cache directory
                            val tempFile = File(context.cacheDir, "coqui_response.wav")
                            tempFile.writeBytes(audioBytes)

                            // Play generated audio file using modular Playback Layer
                            CoroutineScope(Dispatchers.Main).launch {
                                playbackLayer.playFile(
                                    file = tempFile,
                                    onDone = onDone,
                                    onError = { e ->
                                        e.printStackTrace()
                                        fallbackTts.speak(text, onDone)
                                    }
                                )
                            }
                            return@launch
                        }
                    }
                }
                
                // Fallback on HTTP error
                CoroutineScope(Dispatchers.Main).launch {
                    fallbackTts.speak(text, onDone)
                }
            } catch (e: Exception) {
                e.printStackTrace()
                // Connection/DNS Fallback to Android TTS
                CoroutineScope(Dispatchers.Main).launch {
                    fallbackTts.speak(text, onDone)
                }
            }
        }
    }

    override fun stopSpeaking() {
        playbackLayer.stopPlayback()
        fallbackTts.stopSpeaking()
    }

    override fun shutdown() {
        playbackLayer.stopPlayback()
        fallbackTts.shutdown()
    }
}
