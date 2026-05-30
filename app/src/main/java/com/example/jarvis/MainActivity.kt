package com.example.jarvis

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.example.jarvis.theme.JarvisTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private var jarvisService: JarvisService? = null
    private var isBound = false

    // Visual states synced in real-time from the started foreground service
    private val voiceState = mutableStateOf<VoiceState>(VoiceState.IDLE)
    private val voiceRms = mutableStateOf(0f)
    private val chatMessages = mutableStateListOf<JarvisAgent.ChatMessage>()
    private val selectedTab = mutableStateOf("VOICE")
    private val redAlertMode = mutableStateOf(false)
    private val activeAssistant = mutableStateOf(JarvisAgent.AssistantMode.JARVIS)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as JarvisService.LocalBinder
            val s = binder.getService()
            jarvisService = s
            isBound = true

            // Sync visual states on connect
            val currentMode = s.voiceManager?.currentListeningMode
            voiceState.value = if (currentMode == VoiceManager.ListeningMode.ACTIVE) VoiceState.LISTENING else VoiceState.IDLE
            activeAssistant.value = s.activeAssistant
            chatMessages.clear()
            chatMessages.addAll(s.chatMessages)

            // Register visual state observer
            s.callback = object : JarvisService.ServiceCallback {
                override fun onVoiceStateChanged(state: VoiceState) {
                    runOnUiThread {
                        voiceState.value = state
                    }
                }

                override fun onVoiceInputRmsChanged(rms: Float) {
                    runOnUiThread {
                        voiceRms.value = rms
                    }
                }

                override fun onActiveAssistantChanged(mode: JarvisAgent.AssistantMode) {
                    runOnUiThread {
                        activeAssistant.value = mode
                    }
                }

                override fun onChatMessagesUpdated(messages: List<JarvisAgent.ChatMessage>) {
                    runOnUiThread {
                        chatMessages.clear()
                        chatMessages.addAll(messages)
                    }
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            isBound = false
            jarvisService = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Force-start foreground service to keep continuous listening loop active in the background
        val serviceIntent = Intent(this, JarvisService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }

        // Bind activity client to the foreground service
        bindService(serviceIntent, connection, Context.BIND_AUTO_CREATE)

        handleIntent(intent)

        enableEdgeToEdge()
        setContent {
            JarvisTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    LaunchedEffect(activeAssistant.value) {
                        jarvisService?.setAssistantMode(activeAssistant.value)
                    }

                    JarvisAppScreen(
                        deviceController = jarvisService?.deviceController ?: DeviceController(this@MainActivity),
                        jarvisAgent = jarvisService?.jarvisAgent ?: JarvisAgent(this@MainActivity, DeviceController(this@MainActivity), FirestoreMemoryManager(this@MainActivity)) {},
                        voiceManager = jarvisService?.voiceManager ?: VoiceManager(this@MainActivity, {}, {}),
                        voiceState = voiceState.value,
                        voiceRms = voiceRms.value,
                        chatMessages = chatMessages,
                        activeAssistant = activeAssistant.value,
                        redAlertMode = redAlertMode.value,
                        selectedTab = selectedTab.value,
                        onTabSelected = { selectedTab.value = it },
                        onRedAlertToggled = { enabled -> redAlertMode.value = enabled },
                        onTextCommandSubmitted = { query ->
                            jarvisService?.processQuery(query)
                        },
                        onClearHistory = {
                            jarvisService?.jarvisAgent?.clearHistory()
                            jarvisService?.chatMessages?.clear()
                            chatMessages.clear()
                        },
                        weatherProvider = jarvisService?.weatherProvider ?: WeatherProvider(),
                        onShareConversation = {
                            try {
                                val exportStr = jarvisService?.jarvisAgent?.getConversationExportString() ?: ""
                                val sendIntent = Intent().apply {
                                    action = Intent.ACTION_SEND
                                    putExtra(Intent.EXTRA_TEXT, exportStr)
                                    type = "text/plain"
                                }
                                val shareIntent = Intent.createChooser(sendIntent, "Export J.A.R.V.I.S. Transcript")
                                shareIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                startActivity(shareIntent)
                            } catch (e: Exception) {
                                e.printStackTrace()
                            }
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action == "ACTION_LISTEN") {
            lifecycleScope.launch {
                delay(350)
                jarvisService?.voiceManager?.startActiveListening()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isBound) {
            jarvisService?.callback = null
            unbindService(connection)
            isBound = false
        }
        // We do NOT stop continuous foreground service loops on UI dismissal to allow true hands-free voice wake ups in the background.
    }
}
