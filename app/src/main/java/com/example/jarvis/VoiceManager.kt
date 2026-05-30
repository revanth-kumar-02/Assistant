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
    private var isRecognizerListening = false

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
        if (isListeningLoopRunning && currentVoiceState != VoiceState.SLEEPING && currentVoiceState != VoiceState.SPEAKING && currentVoiceState != VoiceState.THINKING) {
            startListeningInternal()
        }
    }

    private val conversationTimeoutRunnable = Runnable {
        mainHandler.post {
            android.util.Log.d("VoiceStateMachine", "15-second conversation silence elapsed. Returning to STANDBY.")
            transitionTo(VoiceState.STANDBY)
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

    fun transitionTo(newState: VoiceState) {
        val oldState = currentVoiceState
        if (oldState == newState) return
        
        android.util.Log.d("VoiceStateMachine", "Transition: $oldState -> $newState")
        currentVoiceState = newState
        onStateChanged(newState)
        
        // Sync legacy currentListeningMode for backwards compatibility with service checks
        currentListeningMode = if (newState == VoiceState.LISTENING || newState == VoiceState.CONVERSATION_MODE) {
            ListeningMode.ACTIVE
        } else {
            ListeningMode.STANDBY
        }

        // Cancel conversation timeout if we leave conversation mode
        if (oldState == VoiceState.CONVERSATION_MODE) {
            mainHandler.removeCallbacks(conversationTimeoutRunnable)
        }

        when (newState) {
            VoiceState.IDLE, VoiceState.THINKING, VoiceState.SPEAKING, VoiceState.ERROR -> {
                stopListeningInternal()
            }
            VoiceState.SLEEPING -> {
                stopListeningInternal()
                mainHandler.removeCallbacks(restartRunnable)
            }
            VoiceState.STANDBY -> {
                startListeningInternal()
            }
            VoiceState.LISTENING -> {
                startListeningInternal()
            }
            VoiceState.CONVERSATION_MODE -> {
                startListeningInternal()
                resetConversationTimeoutTimer()
            }
        }
    }

    private fun resetConversationTimeoutTimer() {
        mainHandler.removeCallbacks(conversationTimeoutRunnable)
        mainHandler.postDelayed(conversationTimeoutRunnable, 15000)
    }

    fun toggleMicrophone() {
        mainHandler.post {
            android.util.Log.d("VoiceStateMachine", "toggleMicrophone pressed in state $currentVoiceState")
            when (currentVoiceState) {
                VoiceState.LISTENING, VoiceState.CONVERSATION_MODE -> {
                    transitionTo(VoiceState.STANDBY)
                }
                VoiceState.SPEAKING -> {
                    stopSpeaking()
                    transitionTo(VoiceState.STANDBY)
                }
                VoiceState.SLEEPING -> {
                    wakeUp(if (activeAssistantMode == JarvisAgent.AssistantMode.FRIDAY) "Ready, boss." else "At your service, sir.")
                }
                else -> {
                    transitionTo(VoiceState.LISTENING)
                }
            }
        }
    }

    private fun initializeSpeechRecognizer() {
        if (SpeechRecognizer.isRecognitionAvailable(context)) {
            // Guarantee only one instance ever exists
            try {
                speechRecognizer?.destroy()
            } catch (e: Exception) {}
            
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        isRecognizerListening = true
                    }

                    override fun onBeginningOfSpeech() {
                        isRecognizerListening = true
                        // Reset timeout if user starts talking
                        if (currentVoiceState == VoiceState.CONVERSATION_MODE) {
                            mainHandler.removeCallbacks(conversationTimeoutRunnable)
                        }
                    }

                    override fun onRmsChanged(rmsdB: Float) {
                        if (currentVoiceState == VoiceState.LISTENING || currentVoiceState == VoiceState.CONVERSATION_MODE || currentVoiceState == VoiceState.STANDBY) {
                            onVoiceInputRmsChanged(rmsdB)
                        }
                    }

                    override fun onBufferReceived(buffer: ByteArray?) {}

                    override fun onEndOfSpeech() {
                        isRecognizerListening = false
                    }

                    override fun onError(error: Int) {
                        isRecognizerListening = false
                        android.util.Log.d("VoiceStateMachine", "SpeechRecognizer error in state $currentVoiceState: $error")
                        
                        if (currentVoiceState == VoiceState.STANDBY || currentVoiceState == VoiceState.CONVERSATION_MODE) {
                            restartListeningQuietly()
                        } else if (currentVoiceState == VoiceState.LISTENING) {
                            // If a manual command timed out, drop back to standby
                            mainHandler.post {
                                transitionTo(VoiceState.STANDBY)
                            }
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        isRecognizerListening = false
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val text = matches?.firstOrNull()
                        
                        android.util.Log.d("VoiceStateMachine", "Speech results in state $currentVoiceState: '$text'")
                        
                        if (currentVoiceState == VoiceState.STANDBY || currentVoiceState == VoiceState.SLEEPING) {
                            if (!text.isNullOrEmpty()) {
                                handleStandbyResult(text)
                            } else {
                                restartListeningQuietly()
                            }
                        } else if (currentVoiceState == VoiceState.LISTENING || currentVoiceState == VoiceState.CONVERSATION_MODE) {
                            if (!text.isNullOrEmpty()) {
                                transitionTo(VoiceState.THINKING)
                                onTranscriptionReceived(text)
                            } else {
                                transitionTo(VoiceState.STANDBY)
                            }
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {}

                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }
        } else {
            transitionTo(VoiceState.ERROR)
        }
    }

    private fun handleStandbyResult(text: String) {
        val lower = text.lowercase().trim()
        val isJarvis = lower.contains("jarvis")
        val isFriday = lower.contains("friday")
        
        if (currentVoiceState == VoiceState.SLEEPING || assistantState == AssistantState.SLEEPING) {
            val allowedWakeWords = listOf("jarvis", "hey jarvis", "friday", "hey friday", "wake up jarvis", "wake up friday")
            val containsWakeWord = allowedWakeWords.any { lower.contains(it) }
            
            if (containsWakeWord) {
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
                restartListeningQuietly()
            }
        } else {
            // STANDBY State: standard wake word and single turn parsing
            if (isJarvis) {
                setAssistantMode(JarvisAgent.AssistantMode.JARVIS)
                onActiveAssistantChanged(JarvisAgent.AssistantMode.JARVIS)
                val index = lower.indexOf("jarvis")
                val rawCommand = text.substring(index + 6).trim().trimStart(',', '.', ' ', '?').trim()
                processWakeWordTrigger(rawCommand, "At your service, sir. Standing by.")
            } else if (isFriday) {
                setAssistantMode(JarvisAgent.AssistantMode.FRIDAY)
                onActiveAssistantChanged(JarvisAgent.AssistantMode.FRIDAY)
                val index = lower.indexOf("friday")
                val rawCommand = text.substring(index + 6).trim().trimStart(',', '.', ' ', '?').trim()
                processWakeWordTrigger(rawCommand, "Ready, boss. What's the play?")
            } else {
                restartListeningQuietly()
            }
        }
    }

    private fun processWakeWordTrigger(command: String, greetingText: String) {
        if (command.isNotBlank()) {
            android.util.Log.d("VoiceStateMachine", "Single-Turn command detected after wake word: '$command'")
            transitionTo(VoiceState.THINKING)
            onTranscriptionReceived(command)
        } else {
            android.util.Log.d("VoiceStateMachine", "Wake word only detected, playing greeting and entering CONVERSATION_MODE.")
            speak(greetingText) {
                transitionTo(VoiceState.CONVERSATION_MODE)
            }
        }
    }

    fun goToSleep(greetingText: String, onSleepReady: (() -> Unit)? = null) {
        mainHandler.post {
            assistantState = AssistantState.SLEEPING
            speak(greetingText) {
                transitionTo(VoiceState.SLEEPING)
                onSleepReady?.invoke()
            }
        }
    }

    fun wakeUp(greetingText: String) {
        mainHandler.post {
            assistantState = AssistantState.ACTIVE
            speak(greetingText) {
                transitionTo(VoiceState.CONVERSATION_MODE)
            }
        }
    }

    private fun startListeningInternal() {
        if (currentVoiceState == VoiceState.SPEAKING || currentVoiceState == VoiceState.THINKING) return
        if (isRecognizerListening) {
            android.util.Log.d("VoiceStateMachine", "Recognizer is already active, skipping startListening call.")
            return
        }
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
                if (context is JarvisService) {
                    context.promoteToMicrophoneFgs()
                }
                isRecognizerListening = true
                speechRecognizer?.startListening(intent)
            } catch (e: Exception) {
                isRecognizerListening = false
                android.util.Log.e("VoiceStateMachine", "Error starting listening: ${e.message}")
                transitionTo(VoiceState.ERROR)
                restartListeningQuietly()
            }
        }
    }

    private fun stopListeningInternal() {
        mainHandler.post {
            try {
                speechRecognizer?.stopListening()
            } catch (e: Exception) {}
            isRecognizerListening = false
        }
    }

    fun startListening() {
        // Expose public API for manual triggers, mapping directly to states
        if (assistantState == AssistantState.SLEEPING) return
        transitionTo(VoiceState.LISTENING)
    }

    fun stopListening() {
        // Expose public API for manual stop, mapping to standby
        transitionTo(VoiceState.STANDBY)
    }

    fun startListeningLoop() {
        isListeningLoopRunning = true
        assistantState = AssistantState.ACTIVE
        transitionTo(VoiceState.STANDBY)
    }

    fun stopListeningLoop() {
        isListeningLoopRunning = false
        transitionTo(VoiceState.IDLE)
    }

    fun startActiveListening() {
        if (assistantState == AssistantState.SLEEPING) return
        transitionTo(VoiceState.LISTENING)
    }

    private fun restartListeningQuietly() {
        if (!isListeningLoopRunning) return
        if (currentVoiceState == VoiceState.SLEEPING || currentVoiceState == VoiceState.SPEAKING || currentVoiceState == VoiceState.THINKING) {
            android.util.Log.d("VoiceStateMachine", "Skipping background restart: state is $currentVoiceState")
            return
        }
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.postDelayed(restartRunnable, 500) // 500ms safety back-off delay
    }

    fun speak(text: String, onSpeakDone: (() -> Unit)? = null) {
        onSpeakTriggered(text)
        transitionTo(VoiceState.SPEAKING)
        mainHandler.post {
            isSpeaking = true
            getActiveProvider().speak(text) {
                mainHandler.post {
                    isSpeaking = false
                    if (onSpeakDone != null) {
                        onSpeakDone()
                    } else {
                        // Fallback state mapping:
                        if (assistantState == AssistantState.SLEEPING) {
                            transitionTo(VoiceState.SLEEPING)
                        } else {
                            transitionTo(VoiceState.CONVERSATION_MODE)
                        }
                    }
                }
            }
        }
    }

    fun stopSpeaking() {
        mainHandler.post {
            getActiveProvider().stopSpeaking()
            isSpeaking = false
            transitionTo(VoiceState.STANDBY)
        }
    }

    fun destroy() {
        isListeningLoopRunning = false
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.removeCallbacks(conversationTimeoutRunnable)
        mainHandler.post {
            try {
                speechRecognizer?.destroy()
            } catch (e: Exception) {}
            speechRecognizer = null
            isRecognizerListening = false
        }
        jarvisVoiceProvider.shutdown()
        fridayVoiceProvider.shutdown()
    }
}
