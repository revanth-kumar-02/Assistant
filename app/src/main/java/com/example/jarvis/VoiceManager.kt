package com.example.jarvis

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

class VoiceManager(
    private val context: Context,
    private val onStateChanged: (VoiceState) -> Unit,
    private val onTranscriptionReceived: (String) -> Unit,
    private val onVoiceInputRmsChanged: (Float) -> Unit = {},
    private val onActiveAssistantChanged: (JarvisAgent.AssistantMode) -> Unit = {},
    private val onSpeakTriggered: (String) -> Unit = {}
) {

    enum class ListeningMode {
        STANDBY, // Continuous silent wake-word listening
        ACTIVE   // Normal active command listening
    }

    enum class AssistantState {
        ACTIVE,
        SLEEPING
    }

    private var currentVoiceState: VoiceState = VoiceState.IDLE
    private var isSpeaking = false

    private var speechRecognizer: SpeechRecognizer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeAssistantMode: JarvisAgent.AssistantMode = JarvisAgent.AssistantMode.JARVIS

    // Listening Loop Properties
    var isListeningLoopRunning = true // Defaults to true for hands-free operation
    var currentListeningMode = ListeningMode.STANDBY
    var isContinuousWakeWordEnabled = true

    // Assistant Sleep Mode State
    var assistantState: AssistantState = AssistantState.ACTIVE
        private set

    private val jarvisVoiceProvider = JarvisVoiceProvider(context)
    private val fridayVoiceProvider = FridayVoiceProvider(context)

    private val restartRunnable = Runnable {
        if (isListeningLoopRunning && !isSpeaking) {
            startListening()
        }
    }

    init {
        mainHandler.post {
            initializeSpeechRecognizer()
        }
    }

    private fun getActiveProvider(): VoiceProvider {
        return if (activeAssistantMode == JarvisAgent.AssistantMode.FRIDAY) {
            fridayVoiceProvider
        } else {
            jarvisVoiceProvider
        }
    }

    fun setAssistantMode(mode: JarvisAgent.AssistantMode) {
        activeAssistantMode = mode
    }

    private fun changeState(state: VoiceState) {
        currentVoiceState = state
        onStateChanged(state)
    }

    private fun initializeSpeechRecognizer() {
        if (SpeechRecognizer.isRecognitionAvailable(context)) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        if (currentListeningMode == ListeningMode.ACTIVE) {
                            changeState(VoiceState.LISTENING)
                        }
                    }

                    override fun onBeginningOfSpeech() {}

                    override fun onRmsChanged(rmsdB: Float) {
                        if (currentListeningMode == ListeningMode.ACTIVE) {
                            onVoiceInputRmsChanged(rmsdB)
                        }
                    }

                    override fun onBufferReceived(buffer: ByteArray?) {}

                    override fun onEndOfSpeech() {}

                    override fun onError(error: Int) {
                        android.util.Log.d("VOICE", "SpeechRecognizer error in mode $currentListeningMode, state $assistantState: $error")
                        
                        // Automatically recover on errors or timeouts to keep listening loops active
                        if (currentListeningMode == ListeningMode.STANDBY) {
                            restartListeningQuietly()
                        } else {
                            // Active command mode timed out or failed -> drop back to standby
                            mainHandler.post {
                                changeState(VoiceState.IDLE)
                                currentListeningMode = ListeningMode.STANDBY
                                restartListeningQuietly()
                            }
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val text = matches?.firstOrNull()
                        
                        android.util.Log.d("VOICE", "Speech results in mode $currentListeningMode, state $assistantState: '$text'")
                        
                        if (currentListeningMode == ListeningMode.STANDBY) {
                            if (!text.isNullOrEmpty()) {
                                handleStandbyResult(text)
                            } else {
                                restartListeningQuietly()
                            }
                        } else {
                            // Active command mode results
                            if (assistantState == AssistantState.SLEEPING) {
                                // Double safety constraint: if somehow here while sleeping, return to standby
                                currentListeningMode = ListeningMode.STANDBY
                                restartListeningQuietly()
                                return
                            }

                            if (!text.isNullOrEmpty()) {
                                changeState(VoiceState.THINKING)
                                onTranscriptionReceived(text)
                            } else {
                                changeState(VoiceState.IDLE)
                                currentListeningMode = ListeningMode.STANDBY
                                restartListeningQuietly()
                            }
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {}

                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }
        } else {
            changeState(VoiceState.ERROR)
        }
    }

    private fun handleStandbyResult(text: String) {
        val lower = text.lowercase().trim()
        
        val isJarvis = lower.contains("jarvis")
        val isFriday = lower.contains("friday")
        
        if (assistantState == AssistantState.SLEEPING) {
            // Under SLEEPING state, we strictly filter for allowed wake-words only and ignore everything else
            val allowedWakeWords = listOf("jarvis", "hey jarvis", "friday", "hey friday", "wake up jarvis", "wake up friday")
            val containsWakeWord = allowedWakeWords.any { lower.contains(it) }
            
            if (containsWakeWord) {
                // Wake up from sleep!
                assistantState = AssistantState.ACTIVE
                if (isFriday) {
                    setAssistantMode(JarvisAgent.AssistantMode.FRIDAY)
                    onActiveAssistantChanged(JarvisAgent.AssistantMode.FRIDAY)
                    wakeUp("Ready, boss.")
                } else {
                    setAssistantMode(JarvisAgent.AssistantMode.JARVIS)
                    onActiveAssistantChanged(JarvisAgent.AssistantMode.JARVIS)
                    wakeUp("At your service, sir.")
                }
            } else {
                // Ignore any other command and quietly restart wake word standby listening
                restartListeningQuietly()
            }
        } else {
            // ACTIVE State: standard wake word and single turn parsing
            if (isJarvis) {
                setAssistantMode(JarvisAgent.AssistantMode.JARVIS)
                onActiveAssistantChanged(JarvisAgent.AssistantMode.JARVIS)
                
                // Extract query suffix if they spoke wake word + command together
                val index = lower.indexOf("jarvis")
                val rawCommand = text.substring(index + 6).trim().trimStart(',', '.', ' ', '?').trim()
                processWakeWordTrigger(rawCommand, "At your service, sir. Standing by.")
            } else if (isFriday) {
                setAssistantMode(JarvisAgent.AssistantMode.FRIDAY)
                onActiveAssistantChanged(JarvisAgent.AssistantMode.FRIDAY)
                
                // Extract query suffix if they spoke wake word + command together
                val index = lower.indexOf("friday")
                val rawCommand = text.substring(index + 6).trim().trimStart(',', '.', ' ', '?').trim()
                processWakeWordTrigger(rawCommand, "Ready, boss. What's the play?")
            } else {
                // Ignore speech not matching wake words, silently loop
                restartListeningQuietly()
            }
        }
    }

    private fun processWakeWordTrigger(command: String, greetingText: String) {
        if (command.isNotBlank()) {
            android.util.Log.d("VOICE", "Single-Turn command detected after wake word: '$command'")
            currentListeningMode = ListeningMode.STANDBY
            changeState(VoiceState.THINKING)
            onTranscriptionReceived(command)
        } else {
            android.util.Log.d("VOICE", "Wake word only detected, playing greeting and opening command mic.")
            speak(greetingText) {
                // Post speech: open command microphone in ACTIVE mode
                currentListeningMode = ListeningMode.ACTIVE
                startListening()
            }
        }
    }

    fun goToSleep(greetingText: String) {
        mainHandler.post {
            assistantState = AssistantState.SLEEPING
            currentListeningMode = ListeningMode.STANDBY
            speak(greetingText) {
                // After speaking sleep greeting, return strictly to standby wake-word listening
                if (isListeningLoopRunning) {
                    currentListeningMode = ListeningMode.STANDBY
                    startListening()
                }
            }
        }
    }

    fun wakeUp(greetingText: String) {
        mainHandler.post {
            assistantState = AssistantState.ACTIVE
            currentListeningMode = ListeningMode.ACTIVE
            speak(greetingText) {
                // Open active microphone for command
                currentListeningMode = ListeningMode.ACTIVE
                startListening()
            }
        }
    }

    fun startListening() {
        if (isSpeaking || currentVoiceState == VoiceState.SPEAKING) return
        mainHandler.post {
            try {
                if (speechRecognizer == null) {
                    initializeSpeechRecognizer()
                }
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toString())
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                }
                
                if (currentListeningMode == ListeningMode.ACTIVE && assistantState == AssistantState.ACTIVE) {
                    changeState(VoiceState.LISTENING)
                } else {
                    changeState(VoiceState.IDLE)
                }
                speechRecognizer?.startListening(intent)
            } catch (e: Exception) {
                android.util.Log.e("VOICE", "Error starting listening: ${e.message}")
                if (currentListeningMode == ListeningMode.ACTIVE) {
                    changeState(VoiceState.ERROR)
                }
                restartListeningQuietly()
            }
        }
    }

    fun stopListening() {
        mainHandler.post {
            try {
                speechRecognizer?.stopListening()
            } catch (e: Exception) {
                // Ignore
            }
        }
    }

    fun startListeningLoop() {
        isListeningLoopRunning = true
        currentListeningMode = ListeningMode.STANDBY
        startListening()
    }

    fun stopListeningLoop() {
        isListeningLoopRunning = false
        stopListening()
    }

    fun startActiveListening() {
        if (assistantState == AssistantState.SLEEPING) return // Prevent manual override while sleeping
        currentListeningMode = ListeningMode.ACTIVE
        startListening()
    }

    private fun restartListeningQuietly() {
        if (!isListeningLoopRunning || isSpeaking) return
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.postDelayed(restartRunnable, 300)
    }

    fun speak(text: String, onSpeakDone: (() -> Unit)? = null) {
        onSpeakTriggered(text)
        stopListening()
        mainHandler.post {
            isSpeaking = true
            changeState(VoiceState.SPEAKING)
            getActiveProvider().speak(text) {
                mainHandler.post {
                    isSpeaking = false
                    changeState(VoiceState.IDLE)
                    onSpeakDone?.invoke()
                    
                    // Resume standby listening loop automatically if enabled
                    if (isListeningLoopRunning) {
                        currentListeningMode = ListeningMode.STANDBY
                        startListening()
                    }
                }
            }
        }
    }

    fun stopSpeaking() {
        mainHandler.post {
            getActiveProvider().stopSpeaking()
            isSpeaking = false
            changeState(VoiceState.IDLE)
            if (isListeningLoopRunning) {
                currentListeningMode = ListeningMode.STANDBY
                startListening()
            }
        }
    }

    fun destroy() {
        isListeningLoopRunning = false
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.post {
            try {
                speechRecognizer?.destroy()
            } catch (e: Exception) {}
            speechRecognizer = null
        }
        jarvisVoiceProvider.shutdown()
        fridayVoiceProvider.shutdown()
    }
}
