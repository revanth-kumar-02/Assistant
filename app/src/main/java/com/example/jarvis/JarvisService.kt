package com.example.jarvis

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.WindowManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.EaseInOutSine

class JarvisService : Service() {

    inner class LocalBinder : Binder() {
        fun getService(): JarvisService = this@JarvisService
    }

    private val binder = LocalBinder()

    // Core hosts owned by the persistent service lifecycle
    lateinit var deviceController: DeviceController
    lateinit var memoryManager: FirestoreMemoryManager
    lateinit var weatherProvider: WeatherProvider
    lateinit var jarvisAgent: JarvisAgent
    var voiceManager: VoiceManager? = null

    // Overlay State Variables & Custom Lifecycle Context
    private val serviceLifecycleOwner = ServiceLifecycleOwner()
    val isRedAlertActive = mutableStateOf(false)
    private var overlayView: ComposeView? = null
    val overlayState = mutableStateOf<VoiceState>(VoiceState.IDLE)
    val overlayRms = mutableStateOf(0f)
    val overlayText = mutableStateOf("")

    // Shared session logs
    val chatMessages = mutableListOf<JarvisAgent.ChatMessage>()
    var activeAssistant = JarvisAgent.AssistantMode.JARVIS
        private set

    // Activity client callback interface
    interface ServiceCallback {
        fun onVoiceStateChanged(state: VoiceState)
        fun onVoiceInputRmsChanged(rms: Float)
        fun onActiveAssistantChanged(mode: JarvisAgent.AssistantMode)
        fun onChatMessagesUpdated(messages: List<JarvisAgent.ChatMessage>)
        fun onShutdownRequested()
    }

    var callback: ServiceCallback? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    private val actionQueue = mutableListOf<JarvisAgent.Action>()
    private var isExecutingActions = false

    override fun onCreate() {
        super.onCreate()
        startForegroundServiceNotification()

        deviceController = DeviceController(this)
        memoryManager = FirestoreMemoryManager(this)
        memoryManager.loadMemory {
            // FireStore memories successfully fetched
        }
        weatherProvider = WeatherProvider()

        jarvisAgent = JarvisAgent(this, deviceController, memoryManager) { actions ->
            enqueueActions(actions)
        }
        chatMessages.addAll(jarvisAgent.getHistory())

        voiceManager = VoiceManager(
            context = this,
            onStateChanged = { state ->
                callback?.onVoiceStateChanged(state)
                overlayState.value = state
                if (state == VoiceState.LISTENING || state == VoiceState.THINKING) {
                    overlayText.value = "" // Clear old responses on new turns
                }
                if (state == VoiceState.LISTENING || state == VoiceState.SPEAKING || 
                    state == VoiceState.THINKING || state == VoiceState.CONVERSATION_MODE) {
                    showOverlay()
                }
            },
            onTranscriptionReceived = { query ->
                processQuery(query)
            },
            onVoiceInputRmsChanged = { rms ->
                callback?.onVoiceInputRmsChanged(rms)
                overlayRms.value = rms
            },
            onActiveAssistantChanged = { mode ->
                setAssistantMode(mode)
            },
            onSpeakTriggered = { text ->
                overlayText.value = text
            }
        )

        // Automatically start the hands-free listening loop
        voiceManager?.startListeningLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.let {
            when (it.action) {
                "ACTION_LISTEN" -> {
                    // Manually open command microphone via notification action
                    voiceManager?.startActiveListening()
                    val launchIntent = Intent(this, MainActivity::class.java).apply {
                        action = "ACTION_LISTEN"
                        setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    }
                    startActivity(launchIntent)
                }
                "ACTION_DISMISS" -> {
                    shutdownService()
                }
                "ACTION_SHOW_OVERLAY" -> {
                    showOverlay()
                }
            }
        }
        return START_STICKY
    }

    fun setAssistantMode(mode: JarvisAgent.AssistantMode) {
        activeAssistant = mode
        voiceManager?.setAssistantMode(mode)
        callback?.onActiveAssistantChanged(mode)
        updateNotificationText()
    }

    fun addChatMessage(message: JarvisAgent.ChatMessage) {
        chatMessages.add(message)
        callback?.onChatMessagesUpdated(chatMessages)
    }

    fun processQuery(rawQuery: String) {
        if (rawQuery.isBlank()) return
        var query = rawQuery.trim()

        val queryLower = query.lowercase()
        if (queryLower.startsWith("friday")) {
            setAssistantMode(JarvisAgent.AssistantMode.FRIDAY)
            query = query.substring(6).trim().removePrefix(",").trim()
        } else if (queryLower.startsWith("jarvis")) {
            setAssistantMode(JarvisAgent.AssistantMode.JARVIS)
            query = query.substring(6).trim().removePrefix(",").trim()
        } else if (queryLower.contains("switch to friday") || queryLower.contains("activate friday")) {
            setAssistantMode(JarvisAgent.AssistantMode.FRIDAY)
        } else if (queryLower.contains("switch to jarvis") || queryLower.contains("activate jarvis")) {
            setAssistantMode(JarvisAgent.AssistantMode.JARVIS)
        }

        if (query.isBlank()) {
            val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            val timeGreeting = when (hour) {
                in 5..11 -> "Good morning"
                in 12..16 -> "Good afternoon"
                in 17..21 -> "Good evening"
                else -> "Systems online"
            }
            val greeting = if (activeAssistant == JarvisAgent.AssistantMode.FRIDAY) {
                "$timeGreeting, boss. Ready."
            } else {
                "$timeGreeting, sir. Standing by."
            }
            addChatMessage(JarvisAgent.ChatMessage("user", rawQuery))
            addChatMessage(JarvisAgent.ChatMessage("model", greeting))
            voiceManager?.speak(greeting)
        } else {
            addChatMessage(JarvisAgent.ChatMessage("user", rawQuery))
            serviceScope.launch {
                try {
                    callback?.onVoiceStateChanged(VoiceState.THINKING)
                    val response = jarvisAgent.sendMessage(query, activeAssistant)
                    
                    // Sync loaded SharedPreferences transcripts
                    chatMessages.clear()
                    chatMessages.addAll(jarvisAgent.getHistory())
                    callback?.onChatMessagesUpdated(chatMessages)

                    voiceManager?.speak(response)
                } catch (e: Exception) {
                    val errorAck = if (activeAssistant == JarvisAgent.AssistantMode.FRIDAY) {
                        "I encountered a connection disruption, boss."
                    } else {
                        "I encountered a connection disruption, sir."
                    }
                    voiceManager?.speak(errorAck)
                }
            }
        }
    }

    private fun enqueueActions(actions: List<JarvisAgent.Action>) {
        serviceScope.launch {
            actionQueue.addAll(actions)
            executeNextAction()
        }
    }

    private suspend fun executeNextAction() {
        if (isExecutingActions || actionQueue.isEmpty()) return
        isExecutingActions = true
        while (actionQueue.isNotEmpty()) {
            val action = actionQueue.removeAt(0)
            executeSingleAction(action)
            val delayMs = when (action) {
                is JarvisAgent.Action.OpenApp -> 1500L
                is JarvisAgent.Action.YoutubeSearch -> 1000L
                is JarvisAgent.Action.SetAlarm -> 800L
                is JarvisAgent.Action.DialContact -> 1000L
                is JarvisAgent.Action.PlotCourse -> 1000L
                is JarvisAgent.Action.ToggleFlashlight -> 500L
                is JarvisAgent.Action.StealthMode -> 500L
                is JarvisAgent.Action.MediaControl -> 500L
                is JarvisAgent.Action.PurgeRam -> 1000L
                is JarvisAgent.Action.SetVolume -> 500L
                is JarvisAgent.Action.SetBrightness -> 500L
                is JarvisAgent.Action.ToggleWifi -> 500L
                is JarvisAgent.Action.ToggleBluetooth -> 500L
                is JarvisAgent.Action.ToggleDnd -> 500L
                is JarvisAgent.Action.SetTimer -> 800L
                is JarvisAgent.Action.DialContactByName -> 1200L
                is JarvisAgent.Action.WeatherCheck -> 500L
                else -> 500L
            }
            delay(delayMs)
        }
        isExecutingActions = false
    }

    private suspend fun executeSingleAction(action: JarvisAgent.Action) {
        when (action) {
            is JarvisAgent.Action.ToggleFlashlight -> {
                deviceController.toggleFlashlight(action.enabled)
            }
            is JarvisAgent.Action.OpenApp -> {
                when (val result = deviceController.openApplication(action.packageName)) {
                    is OpenAppResult.Success -> {}
                    is OpenAppResult.NotFound -> {
                        voiceManager?.speak("I was unable to open the application, sir. It might not be installed.")
                    }
                    is OpenAppResult.Ambiguous -> {
                        voiceManager?.speak("Boss, I found multiple matches. Which one would you like me to open?")
                        addChatMessage(JarvisAgent.ChatMessage("model", "[SYSTEM]: Candidates: ${result.candidates.joinToString(", ")}"))
                    }
                }
            }
            is JarvisAgent.Action.SystemShutdown -> {
                val sleepGreeting = if (activeAssistant == JarvisAgent.AssistantMode.FRIDAY) {
                    "Shutting down the system, boss. See you next time."
                } else {
                    "Shutting down the system, sir. See you next time."
                }
                addChatMessage(JarvisAgent.ChatMessage("model", sleepGreeting))
                voiceManager?.goToSleep(sleepGreeting) {
                    callback?.onShutdownRequested()
                    hideOverlay()
                }
            }
            is JarvisAgent.Action.SetAlarm -> {
                val success = deviceController.setAlarm(action.hour, action.minute)
                if (!success) {
                    voiceManager?.speak("I could not configure the alarm, sir.")
                }
            }
            is JarvisAgent.Action.DialContact -> {
                val success = deviceController.dialContact(action.number)
                if (!success) {
                    voiceManager?.speak("I was unable to dial the number, sir.")
                }
            }
            is JarvisAgent.Action.PlotCourse -> {
                val success = deviceController.plotCourse(action.query)
                if (!success) {
                    voiceManager?.speak("I could not open the navigation bridge, sir.")
                }
            }
            is JarvisAgent.Action.PurgeRam -> {
                addChatMessage(JarvisAgent.ChatMessage("model", "[SYSTEM]: Initiating RAM purge protocol..."))
                System.gc()
                delay(500)
                addChatMessage(JarvisAgent.ChatMessage("model", "[SYSTEM]: Garbage collection executed successfully. Local memory optimized."))
                voiceManager?.speak("Memory caches purged and optimized, sir.")
            }
            is JarvisAgent.Action.Speak -> {
                voiceManager?.speak(action.text)
            }
            is JarvisAgent.Action.StealthMode -> {
                val success = deviceController.toggleStealthMode(action.enabled)
                if (success) {
                    val modeStr = if (action.enabled) "enabled" else "disabled"
                    addChatMessage(JarvisAgent.ChatMessage("model", "[SYSTEM]: Stealth protocol $modeStr."))
                    val spokenAck = if (action.enabled) "Stealth mode active, boss." else "Stealth mode disabled."
                    voiceManager?.speak(spokenAck)
                    
                    // Sync service-level red alert state
                    isRedAlertActive.value = action.enabled
                } else {
                    voiceManager?.speak("Stealth protocol could not be initialized, sir.")
                }
            }
            is JarvisAgent.Action.MediaControl -> {
                val success = deviceController.controlMedia(action.command)
                if (success) {
                    addChatMessage(JarvisAgent.ChatMessage("model", "[SYSTEM]: Media action '${action.command}' executed."))
                    voiceManager?.speak("Actioning playback request, boss.")
                } else {
                    voiceManager?.speak("Unable to dispatch media streams.")
                }
            }
            is JarvisAgent.Action.YoutubeSearch -> {
                val success = deviceController.searchYoutube(action.query)
                if (!success) {
                    voiceManager?.speak("I was unable to search YouTube, sir.")
                }
            }
            is JarvisAgent.Action.SaveMemory -> {
                memoryManager.saveFact(action.key, action.value) {
                    addChatMessage(JarvisAgent.ChatMessage("model", "[SYSTEM]: Saved to memory: ${action.key} -> ${action.value}"))
                }
            }
            is JarvisAgent.Action.Navigate -> {
                val screen = action.screen.uppercase().trim()
                if (screen in listOf("VOICE", "SETTINGS", "HISTORY", "ACTIONS")) {
                    addChatMessage(JarvisAgent.ChatMessage("model", "[SYSTEM]: Navigated to $screen screen."))
                    voiceManager?.speak("Navigating to $screen, sir.")
                    // Visual screen routing occurs in MainActivity via registered callbacks
                } else {
                    voiceManager?.speak("I cannot navigate to $screen, sir.")
                }
            }
            is JarvisAgent.Action.SetVolume -> {
                val success = deviceController.setVolume(action.percent)
                if (success) {
                    voiceManager?.speak("Volume adjusted to ${action.percent} percent, sir.")
                } else {
                    voiceManager?.speak("I could not set the volume, sir.")
                }
            }
            is JarvisAgent.Action.SetBrightness -> {
                val success = deviceController.setBrightness(action.percent)
                if (success) {
                    voiceManager?.speak("Screen brightness set to ${action.percent} percent.")
                } else {
                    voiceManager?.speak("Settings authorization required to modify brightness, boss.")
                }
            }
            is JarvisAgent.Action.ToggleWifi -> {
                val success = deviceController.toggleWifi()
                if (success) {
                    voiceManager?.speak("Displaying Wi-Fi configuration panel, boss.")
                } else {
                    voiceManager?.speak("Unable to toggle Wi-Fi adapter.")
                }
            }
            is JarvisAgent.Action.ToggleBluetooth -> {
                val success = deviceController.toggleBluetooth()
                if (success) {
                    voiceManager?.speak("Toggling Bluetooth status, sir.")
                } else {
                    voiceManager?.speak("I was unable to modify Bluetooth state.")
                }
            }
            is JarvisAgent.Action.ToggleDnd -> {
                val success = deviceController.toggleDnd(action.enabled)
                if (success) {
                    val modeStr = if (action.enabled) "enabled" else "disabled"
                    voiceManager?.speak("Do Not Disturb protocol $modeStr.")
                } else {
                    voiceManager?.speak("Notification policy settings authorization required, sir.")
                }
            }
            is JarvisAgent.Action.SetTimer -> {
                val success = deviceController.setTimer(action.seconds)
                if (success) {
                    voiceManager?.speak("Timer set for ${action.seconds} seconds, sir.")
                } else {
                    voiceManager?.speak("I could not register the timer command.")
                }
            }
            is JarvisAgent.Action.DialContactByName -> {
                val success = deviceController.dialContactByName(action.name)
                if (success) {
                    voiceManager?.speak("Dialing ${action.name}, sir.")
                } else {
                    voiceManager?.speak("I could not locate ${action.name} in your contacts database, boss.")
                }
            }
            is JarvisAgent.Action.WeatherCheck -> {
                val weather = weatherProvider.getLatestWeatherContext()
                voiceManager?.speak("Weather diagnostics retrieved: $weather")
                addChatMessage(JarvisAgent.ChatMessage("model", "[SYSTEM]: Weather status: $weather"))
            }
        }
    }

    fun shutdownService() {
        voiceManager?.destroy()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder {
        return binder
    }

    override fun onDestroy() {
        super.onDestroy()
        voiceManager?.destroy()
    }

    private fun getActiveNotification(): Notification {
        val channelId = "jarvis_background_service"
        val channelName = "JARVIS Background Protocol"
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                channelName,
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }

        val listenIntent = Intent(this, JarvisService::class.java).apply {
            action = "ACTION_LISTEN"
        }
        val listenPendingIntent = PendingIntent.getService(
            this, 101, listenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dismissIntent = Intent(this, JarvisService::class.java).apply {
            action = "ACTION_DISMISS"
        }
        val dismissPendingIntent = PendingIntent.getService(
            this, 102, dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val contentIntent = Intent(this, MainActivity::class.java).apply {
            setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this, 100, contentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val name = if (activeAssistant == JarvisAgent.AssistantMode.JARVIS) "J.A.R.V.I.S." else "F.R.I.D.A.Y."
        val greeting = if (activeAssistant == JarvisAgent.AssistantMode.JARVIS) {
            "Neural bridge online. Standing by, sir."
        } else {
            "Core modules loaded. Ready, boss."
        }

        return NotificationCompat.Builder(this, channelId)
            .setContentTitle("$name Active")
            .setContentText(greeting)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(contentPendingIntent)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_btn_speak_now, "Listen", listenPendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Dismiss", dismissPendingIntent)
            .build()
    }

    private fun startForegroundServiceNotification() {
        val notification = getActiveNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                // Check if we have RECORD_AUDIO permission
                val hasMicPermission = androidx.core.content.ContextCompat.checkSelfPermission(
                    this, android.Manifest.permission.RECORD_AUDIO
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED

                if (hasMicPermission) {
                    try {
                        startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                        android.util.Log.d("JarvisService", "Started FGS with MICROPHONE type.")
                    } catch (e: Exception) {
                        android.util.Log.w("JarvisService", "Failed to start FGS with MICROPHONE type, falling back to standard FGS: ${e.message}")
                        startForeground(1, notification)
                    }
                } else {
                    android.util.Log.w("JarvisService", "Microphone permission not granted yet. Starting standard FGS.")
                    startForeground(1, notification)
                }
            } else {
                startForeground(1, notification)
            }
        } catch (e: Exception) {
            android.util.Log.e("JarvisService", "Critical failure starting foreground service: ${e.message}")
            e.printStackTrace()
        }
    }

    fun promoteToMicrophoneFgs() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val hasMicPermission = androidx.core.content.ContextCompat.checkSelfPermission(
                this, android.Manifest.permission.RECORD_AUDIO
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (hasMicPermission) {
                try {
                    val notification = getActiveNotification()
                    startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                    android.util.Log.d("JarvisService", "Successfully promoted to MICROPHONE FGS type.")
                } catch (e: Exception) {
                    android.util.Log.e("JarvisService", "Failed to promote FGS to MICROPHONE: ${e.message}")
                }
            }
        }
    }

    private fun updateNotificationText() {
        val notification = getActiveNotification()
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(1, notification)
    }

    fun showOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            android.util.Log.w("OVERLAY", "Overlay permission not granted, skipping overlay rendering.")
            return
        }
        mainHandler.post {
            if (overlayView != null) return@post

            val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            
            serviceLifecycleOwner.onCreate()
            serviceLifecycleOwner.onStart()

            val composeView = ComposeView(this).apply {
                setViewTreeLifecycleOwner(serviceLifecycleOwner)
                setViewTreeViewModelStoreOwner(serviceLifecycleOwner)
                setViewTreeSavedStateRegistryOwner(serviceLifecycleOwner)

                setContent {
                    AmbientOverlayContent(
                        onDismiss = {
                            hideOverlay()
                        }
                    )
                }
            }

            val density = resources.displayMetrics.density
            val heightPx = (420 * density).toInt() // 420dp height is perfect for a gorgeous bottom overlay panel

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                heightPx,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                } else {
                    @Suppress("DEPRECATION")
                    WindowManager.LayoutParams.TYPE_PHONE
                },
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = android.view.Gravity.BOTTOM
            }

            try {
                wm.addView(composeView, params)
                overlayView = composeView
                android.util.Log.d("OVERLAY", "Ambient Assistant Overlay rendered successfully.")
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun hideOverlay() {
        mainHandler.post {
            val view = overlayView ?: return@post
            val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            try {
                wm.removeView(view)
                serviceLifecycleOwner.onDestroy()
                overlayView = null
                android.util.Log.d("OVERLAY", "Ambient Assistant Overlay dismissed cleanly.")
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    @Composable
    fun AmbientOverlayContent(onDismiss: () -> Unit) {
        val themeColor = if (isRedAlertActive.value) {
            Color(0xFFFF1744)
        } else if (activeAssistant == JarvisAgent.AssistantMode.FRIDAY) {
            Color(0xFFFF8F00)
        } else {
            Color(0xFF00E5FF)
        }
        
        var isVisible by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            isVisible = true
        }

        val state = overlayState.value
        LaunchedEffect(state) {
            if (state == VoiceState.IDLE || state == VoiceState.STANDBY || 
                state == VoiceState.SLEEPING || state == VoiceState.ERROR) {
                delay(4000) // Dismiss after 4s of idle silence
                isVisible = false
                delay(400) // wait for exit animation
                onDismiss()
            }
        }

        // --- Continuous Animated Mesh Gradient Engine ---
        val infiniteTransition = rememberInfiniteTransition(label = "mesh_gradient")
        
        val orb1X by infiniteTransition.animateFloat(
            initialValue = 0.2f,
            targetValue = 0.8f,
            animationSpec = infiniteRepeatable(
                animation = tween(7000, easing = EaseInOutSine),
                repeatMode = RepeatMode.Reverse
            ),
            label = "orb1X"
        )
        val orb1Y by infiniteTransition.animateFloat(
            initialValue = 0.8f,
            targetValue = 0.3f,
            animationSpec = infiniteRepeatable(
                animation = tween(8000, easing = EaseInOutSine),
                repeatMode = RepeatMode.Reverse
            ),
            label = "orb1Y"
        )

        val orb2X by infiniteTransition.animateFloat(
            initialValue = 0.7f,
            targetValue = 0.1f,
            animationSpec = infiniteRepeatable(
                animation = tween(9000, easing = EaseInOutSine),
                repeatMode = RepeatMode.Reverse
            ),
            label = "orb2X"
        )
        val orb2Y by infiniteTransition.animateFloat(
            initialValue = 0.2f,
            targetValue = 0.9f,
            animationSpec = infiniteRepeatable(
                animation = tween(7500, easing = EaseInOutSine),
                repeatMode = RepeatMode.Reverse
            ),
            label = "orb2Y"
        )

        val orb3X by infiniteTransition.animateFloat(
            initialValue = 0.4f,
            targetValue = 0.9f,
            animationSpec = infiniteRepeatable(
                animation = tween(11000, easing = EaseInOutSine),
                repeatMode = RepeatMode.Reverse
            ),
            label = "orb3X"
        )
        val orb3Y by infiniteTransition.animateFloat(
            initialValue = 0.9f,
            targetValue = 0.4f,
            animationSpec = infiniteRepeatable(
                animation = tween(10000, easing = EaseInOutSine),
                repeatMode = RepeatMode.Reverse
            ),
            label = "orb3Y"
        )

        val baseBgColor = if (isRedAlertActive.value) {
            Color(0xFF0D0304).copy(alpha = 0.9f)
        } else if (activeAssistant == JarvisAgent.AssistantMode.FRIDAY) {
            Color(0xFF0A0512).copy(alpha = 0.88f)
        } else {
            Color(0xFF040614).copy(alpha = 0.88f)
        }

        val orb1Color = if (isRedAlertActive.value) {
            Color(0xFFFF1744).copy(alpha = 0.45f)
        } else if (activeAssistant == JarvisAgent.AssistantMode.FRIDAY) {
            Color(0xFFFF8F00).copy(alpha = 0.35f)
        } else {
            Color(0xFF00E5FF).copy(alpha = 0.35f)
        }

        val orb2Color = if (isRedAlertActive.value) {
            Color(0xFFD50000).copy(alpha = 0.4f)
        } else if (activeAssistant == JarvisAgent.AssistantMode.FRIDAY) {
            Color(0xFFFF3D00).copy(alpha = 0.4f)
        } else {
            Color(0xFF0052D4).copy(alpha = 0.4f)
        }

        val orb3Color = if (isRedAlertActive.value) {
            Color(0xFFFFD700).copy(alpha = 0.2f)
        } else if (activeAssistant == JarvisAgent.AssistantMode.FRIDAY) {
            Color(0xFF8E2DE2).copy(alpha = 0.25f)
        } else {
            Color(0xFF7F00FF).copy(alpha = 0.25f)
        }

        androidx.compose.animation.AnimatedVisibility(
            visible = isVisible,
            enter = fadeIn(animationSpec = tween(400)) + slideInVertically(initialOffsetY = { it / 6 }, animationSpec = tween(400)),
            exit = fadeOut(animationSpec = tween(300)) + slideOutVertically(targetOffsetY = { it / 6 }, animationSpec = tween(300))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
            ) {
                // Morphing liquid mesh gradient canvas
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    
                    drawRect(color = baseBgColor)
                    
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(orb1Color, Color.Transparent),
                            center = androidx.compose.ui.geometry.Offset(orb1X * w, orb1Y * h),
                            radius = w * 0.7f
                        ),
                        center = androidx.compose.ui.geometry.Offset(orb1X * w, orb1Y * h),
                        radius = w * 0.7f
                    )
                    
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(orb2Color, Color.Transparent),
                            center = androidx.compose.ui.geometry.Offset(orb2X * w, orb2Y * h),
                            radius = w * 0.8f
                        ),
                        center = androidx.compose.ui.geometry.Offset(orb2X * w, orb2Y * h),
                        radius = w * 0.8f
                    )
                    
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(orb3Color, Color.Transparent),
                            center = androidx.compose.ui.geometry.Offset(orb3X * w, orb3Y * h),
                            radius = w * 0.6f
                        ),
                        center = androidx.compose.ui.geometry.Offset(orb3X * w, orb3Y * h),
                        radius = w * 0.6f
                    )
                }

                // Main vertical layout
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Glowing top divider line
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .background(
                                brush = Brush.horizontalGradient(
                                    listOf(
                                        themeColor.copy(alpha = 0f),
                                        themeColor.copy(alpha = 0.6f),
                                        themeColor.copy(alpha = 1.0f),
                                        themeColor.copy(alpha = 0.6f),
                                        themeColor.copy(alpha = 0f)
                                    )
                                )
                            )
                    )
                    
                    Spacer(modifier = Modifier.height(16.dp))
                    
                    // Holographic AI Core
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        HolographicGlobe(
                            state = state,
                            rmsDb = overlayRms.value,
                            isFriday = (activeAssistant == JarvisAgent.AssistantMode.FRIDAY),
                            redAlertMode = isRedAlertActive.value,
                            scaleFactor = 0.85f
                        )
                    }
                    
                    Spacer(modifier = Modifier.height(12.dp))
                    
                    // State Text
                    val statusText = when (state) {
                        VoiceState.LISTENING -> "Listening..."
                        VoiceState.THINKING -> "Analyzing Request..."
                        VoiceState.SPEAKING -> if (activeAssistant == JarvisAgent.AssistantMode.FRIDAY) "FRIDAY Speaking" else "JARVIS Speaking"
                        VoiceState.ERROR -> "SYSTEM WARN"
                        else -> "How may I assist you?"
                    }

                    Text(
                        text = statusText.uppercase(),
                        color = themeColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 2.sp,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )

                    // Spoken live response text container
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        AnimatedContent(
                            targetState = overlayText.value,
                            transitionSpec = {
                                fadeIn(animationSpec = tween(220)) togetherWith fadeOut(animationSpec = tween(180))
                            },
                            label = "SpokenTextTransition"
                        ) { spokenResponse ->
                            if (spokenResponse.isNotEmpty()) {
                                Text(
                                    text = spokenResponse,
                                    color = Color.White,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = FontFamily.Monospace,
                                    textAlign = TextAlign.Center,
                                    lineHeight = 22.sp,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }

                // Instantly close overlay button
                IconButton(
                    onClick = {
                        serviceScope.launch {
                            isVisible = false
                            delay(300)
                            onDismiss()
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 12.dp, end = 16.dp)
                        .size(32.dp)
                        .border(1.dp, themeColor.copy(alpha = 0.3f), CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Dismiss Overlay",
                        tint = themeColor,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

class ServiceLifecycleOwner : LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateRegistryController = SavedStateRegistryController.create(this)

    init {
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.INITIALIZED
    }

    fun onCreate() {
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
    }

    fun onStart() {
        lifecycleRegistry.currentState = Lifecycle.State.STARTED
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
    }

    fun onDestroy() {
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        store.clear()
    }

    override val lifecycle: Lifecycle
        get() = lifecycleRegistry

    override val viewModelStore: ViewModelStore
        get() = store

    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry
}
