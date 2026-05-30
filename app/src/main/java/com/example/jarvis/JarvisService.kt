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
                if (state == VoiceState.LISTENING || state == VoiceState.SPEAKING || state == VoiceState.THINKING) {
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
                    "Understood, boss. Entering standby mode."
                } else {
                    "Understood, sir. Entering standby mode."
                }
                addChatMessage(JarvisAgent.ChatMessage("model", sleepGreeting))
                voiceManager?.goToSleep(sleepGreeting)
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

    private fun startForegroundServiceNotification() {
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

        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("$name Active")
            .setContentText(greeting)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(contentPendingIntent)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_btn_speak_now, "Listen", listenPendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Dismiss", dismissPendingIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(1, notification)
        }
    }

    private fun updateNotificationText() {
        val channelId = "jarvis_background_service"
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

        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("$name Active")
            .setContentText(greeting)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(contentPendingIntent)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_btn_speak_now, "Listen", listenPendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Dismiss", dismissPendingIntent)
            .build()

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

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                } else {
                    @Suppress("DEPRECATION")
                    WindowManager.LayoutParams.TYPE_PHONE
                },
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            )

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
        val themeColor = if (activeAssistant == JarvisAgent.AssistantMode.FRIDAY) Color(0xFFFF8F00) else Color(0xFF00E5FF)
        val secColor = if (activeAssistant == JarvisAgent.AssistantMode.FRIDAY) Color(0xFF8E2DE2) else Color(0xFF0052D4)
        
        var isVisible by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            isVisible = true
        }

        val state = overlayState.value
        LaunchedEffect(state) {
            if (state == VoiceState.IDLE) {
                delay(4000) // Dismiss after 4s of idle silence
                isVisible = false
                delay(400) // wait for exit animation
                onDismiss()
            }
        }

        val brush = remember(activeAssistant) {
            val colors = if (activeAssistant == JarvisAgent.AssistantMode.FRIDAY) {
                listOf(Color(0xFFFF8F00).copy(alpha = 0.2f), Color(0xFF8E2DE2).copy(alpha = 0.2f))
            } else {
                listOf(Color(0xFF00E5FF).copy(alpha = 0.2f), Color(0xFF0052D4).copy(alpha = 0.2f))
            }
            Brush.linearGradient(colors)
        }

        androidx.compose.animation.AnimatedVisibility(
            visible = isVisible,
            enter = fadeIn(animationSpec = tween(400)) + slideInVertically(initialOffsetY = { it / 6 }, animationSpec = tween(400)),
            exit = fadeOut(animationSpec = tween(300)) + slideOutVertically(targetOffsetY = { it / 6 }, animationSpec = tween(300))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF070B19).copy(alpha = 0.88f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(brush)
                )

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = 80.dp),
                    contentAlignment = Alignment.Center
                ) {
                    HolographicGlobe(
                        state = state,
                        rmsDb = overlayRms.value,
                        isFriday = (activeAssistant == JarvisAgent.AssistantMode.FRIDAY),
                        redAlertMode = false,
                        scaleFactor = 1.0f
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 24.dp, vertical = 64.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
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
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 2.sp,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )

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
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = FontFamily.Monospace,
                                textAlign = TextAlign.Center,
                                lineHeight = 26.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp)
                            )
                        }
                    }
                }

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
                        .padding(top = 40.dp, end = 24.dp)
                        .size(44.dp)
                        .border(1.dp, themeColor.copy(alpha = 0.3f), CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Dismiss Overlay",
                        tint = themeColor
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
