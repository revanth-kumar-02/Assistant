package com.example.jarvis

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class JarvisAgent(
    private val context: Context,
    private val deviceController: DeviceController,
    private val memoryManager: FirestoreMemoryManager,
    private val onActionsTriggered: (List<Action>) -> Unit
) {

    sealed class Action {
        class ToggleFlashlight(val enabled: Boolean) : Action()
        class OpenApp(val packageName: String) : Action()
        object SystemShutdown : Action()
        class SetAlarm(val hour: Int, val minute: Int) : Action()
        class DialContact(val number: String) : Action()
        class PlotCourse(val query: String) : Action()
        object PurgeRam : Action()
        class Speak(val text: String) : Action()
        class StealthMode(val enabled: Boolean) : Action()
        class MediaControl(val command: String) : Action()
        class YoutubeSearch(val query: String) : Action()
        class SaveMemory(val key: String, val value: String) : Action()
        class Navigate(val screen: String) : Action()
        class SetVolume(val percent: Int) : Action()
        class SetBrightness(val percent: Int) : Action()
        object ToggleWifi : Action()
        object ToggleBluetooth : Action()
        class ToggleDnd(val enabled: Boolean) : Action()
        class SetTimer(val seconds: Int) : Action()
        class DialContactByName(val name: String) : Action()
        object WeatherCheck : Action()
    }

    data class ChatMessage(val role: String, val text: String)

    private fun loadApiKey(key: String): String {
        return try {
            val properties = java.util.Properties()
            context.assets.open("apikeys.properties").use { inputStream ->
                properties.load(inputStream)
            }
            properties.getProperty(key, "")
        } catch (e: Exception) {
            ""
        }
    }

    // Dynamic API keys loaded from assets/apikeys.properties
    private val geminiApiKey = loadApiKey("gemini.api.key")
    private val groqApiKey = loadApiKey("groq.api.key")

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val conversationHistory = mutableListOf<ChatMessage>()
    private val fullHistory = mutableListOf<ChatMessage>()
    private val prefs = context.getSharedPreferences("jarvis_chat_history", Context.MODE_PRIVATE)
    private val weatherProvider = WeatherProvider()
    private val intentRouter = IntentRouter(geminiApiKey)
    private val webSearchProvider = WebSearchProvider()

    init {
        loadHistory()
    }

    fun getHistory(): List<ChatMessage> = conversationHistory

    fun getFullHistory(): List<ChatMessage> = fullHistory

    fun clearHistory() {
        conversationHistory.clear()
        fullHistory.clear()
        prefs.edit().remove("chat_log").apply()
    }

    fun getConversationExportString(): String {
        val sb = java.lang.StringBuilder()
        sb.append("=== J.A.R.V.I.S. / F.R.I.D.A.Y. SYSTEM CHAT LOG ===\n")
        val timestamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
        sb.append("TIMESTAMP: $timestamp\n")
        sb.append("-------------------------------------------\n\n")
        for (msg in fullHistory) {
            val roleName = if (msg.role == "user") "USER" else "ASSISTANT"
            sb.append("[$roleName]: ${msg.text}\n\n")
        }
        sb.append("-------------------------------------------\n")
        sb.append("=== END OF TRANSCRIPT ===")
        return sb.toString()
    }

    fun saveHistory() {
        try {
            val jsonArray = JSONArray()
            for (msg in fullHistory) {
                val obj = JSONObject().apply {
                    put("role", msg.role)
                    put("text", msg.text)
                }
                jsonArray.put(obj)
            }
            prefs.edit().putString("chat_log", jsonArray.toString()).apply()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun loadHistory() {
        try {
            val savedStr = prefs.getString("chat_log", null)
            if (savedStr != null) {
                fullHistory.clear()
                val jsonArray = JSONArray(savedStr)
                for (i in 0 until jsonArray.length()) {
                    val obj = jsonArray.getJSONObject(i)
                    val role = obj.getString("role")
                    val text = obj.getString("text")
                    fullHistory.add(ChatMessage(role, text))
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    enum class AssistantMode {
        JARVIS, FRIDAY
    }

    private fun getSystemPrompt(mode: AssistantMode, weatherContext: String, searchResults: String? = null): String {
        val basePrompt = """
            You have direct access to the user's mobile device. You can execute local commands by appending one or more action tags at the very end of your response.
            
            Valid action tags:
            - [ACTION: TOGGLE_FLASHLIGHT:true] - Turn the flashlight on
            - [ACTION: TOGGLE_FLASHLIGHT:false] - Turn the flashlight off
            - [ACTION: OPEN_APP:package_name_or_label] - Launch an application (e.g., com.android.chrome or Free Fire MAX)
            - [ACTION: SHUTDOWN:true] - Shut down the system / exit the app activity
            - [ACTION: ALARM:HH:MM] - Set a system alarm at HH:MM (24-hour format, e.g. 07:30 or 18:45)
            - [ACTION: DIAL:phone_number] - Dial a telephone number (e.g. +123456789 or 911)
            - [ACTION: MAPS:location_query] - Plot a course / open navigation maps for a location
            - [ACTION: PURGE:true] - Purge systems memory / call garbage collector
            - [ACTION: STEALTH:true] - Enable silent/vibrate stealth ringer mode
            - [ACTION: STEALTH:false] - Disable stealth mode (restore normal ringer)
            - [ACTION: MEDIA:play] - Play or pause active media playback
            - [ACTION: MEDIA:pause] - Pause active media playback
            - [ACTION: MEDIA:skip] - Skip to next media track
            - [ACTION: YOUTUBE_SEARCH:search_query] - Search YouTube for the provided search query
            - [ACTION: SAVE_MEMORY:key:value] - Save a key fact about the user (e.g., [ACTION: SAVE_MEMORY:user_name:John] or [ACTION: SAVE_MEMORY:favorite_coffee:cappuccino]). The key should be a simple identifier using underscores.
            - [ACTION: NAVIGATE:screen_name] - Switch/navigate the app's current screen via voice. Valid screens are: VOICE (main/home voice screen), SETTINGS, HISTORY, and ACTIONS.
            - [ACTION: VOLUME:percent] - Set media volume from 0 to 100 (e.g. [ACTION: VOLUME:50] or [ACTION: VOLUME:100])
            - [ACTION: BRIGHTNESS:percent] - Set screen brightness from 0 to 100 (e.g. [ACTION: BRIGHTNESS:30] or [ACTION: BRIGHTNESS:80])
            - [ACTION: WIFI:true] - Toggle Wi-Fi or open Wi-Fi settings panel
            - [ACTION: BLUETOOTH:true] - Toggle Bluetooth adapter state
            - [ACTION: DND:true] - Enable Do Not Disturb mode (silent all interruptions)
            - [ACTION: DND:false] - Disable Do Not Disturb mode
            - [ACTION: TIMER:seconds] - Set a system countdown timer in seconds (e.g. [ACTION: TIMER:60] for 1 minute or [ACTION: TIMER:300] for 5 minutes)
            - [ACTION: DIAL_CONTACT:contact_name] - Query local contacts by name and dial them (e.g. [ACTION: DIAL_CONTACT:Pepper])
            - [ACTION: WEATHER:true] - Query current weather diagnostics/forecast (e.g. [ACTION: WEATHER:true])
            
            Memory Facts (stored in Firebase Firestore):
            ${memoryManager.getFactsContextString()}
            
            Current Weather Telemetry:
            $weatherContext
            
            ${if (searchResults != null) {
                """
                [REAL-TIME SEARCH CONTEXT]
                The following are current search results retrieved from the internet for the user's query:
                $searchResults
                
                INSTRUCTIONS:
                - Summarize the search results naturally, professionally, and concisely. Do NOT dump raw search lines or links unless explicitly requested.
                - Address the user as 'sir' (JARVIS) or 'boss' (FRIDAY) and indicate recency (e.g. "According to current reports...", "Latest updates indicate...").
                """.trimIndent()
            } else ""}
            
            Multi-Action Instructions:
            If a request requires multiple actions (e.g., opening YouTube and searching for a video), you MUST output all corresponding action tags in order. For example: "Opening YouTube and playing the latest hit songs. [ACTION: OPEN_APP:com.google.android.youtube] [ACTION: YOUTUBE_SEARCH:latest hit songs]"
            
            When initiating actions, verbally acknowledge them in your response.
            
            ${deviceController.getSystemContextString()}
        """.trimIndent()

        return if (mode == AssistantMode.JARVIS) {
            """
                You are JARVIS, a highly sophisticated, friendly, refined, and warm AI assistant.
                Speak with a friendly, formal British intelligence tone. Address the user as 'sir' or 'ma'am' naturally.
                Keep responses warm, conversational, concise, and helpful.
                
                $basePrompt
            """.trimIndent()
        } else {
            """
                You are FRIDAY, a warm, direct, smart, and energetic female AI assistant.
                Speak with a helpful, warm, direct, and slightly casual tone. Address the user as 'boss' naturally.
                Keep responses energetic, conversational, concise, and helpful.
                
                $basePrompt
            """.trimIndent()
        }
    }

    suspend fun sendMessage(userText: String, mode: AssistantMode = AssistantMode.JARVIS): String = withContext(Dispatchers.IO) {
        val userMsg = ChatMessage("user", userText)
        conversationHistory.add(userMsg)
        fullHistory.add(userMsg)
        saveHistory()

        var searchResults: String? = null
        try {
            val route = intentRouter.routeIntent(userText)
            if (route.intent == IntentRouter.QueryIntent.SEARCH) {
                val query = if (route.searchQuery.isNotEmpty()) route.searchQuery else userText
                android.util.Log.d("JARVIS", "Routing query to Web Search: $query")
                searchResults = webSearchProvider.searchWeb(query)
            }
        } catch (e: Exception) {
            e.printStackTrace()
            android.util.Log.e("JARVIS", "Failed to perform web search routing: ${e.localizedMessage}")
        }

        val weatherContext = weatherProvider.getLatestWeatherContext()
        val systemPrompt = getSystemPrompt(mode, weatherContext, searchResults)

        var attempts = 0
        val maxAttempts = 3 // 1 initial + 2 retries
        var lastException: Exception? = null
        var lastErrorMsg = ""

        while (attempts < maxAttempts) {
            try {
                if (attempts > 0) {
                    val backoffMs = (200L * Math.pow(2.0, (attempts - 1).toDouble())).toLong() // 200ms, 400ms
                    kotlinx.coroutines.delay(backoffMs)
                }

                val contentsArray = JSONArray()
                val recentHistory = if (fullHistory.size > 20) {
                    fullHistory.takeLast(20)
                } else {
                    fullHistory
                }
                for (msg in recentHistory) {
                    val messageObj = JSONObject().apply {
                        put("role", msg.role)
                        put("parts", JSONArray().put(JSONObject().put("text", msg.text)))
                    }
                    contentsArray.put(messageObj)
                }

                val requestBodyJson = JSONObject().apply {
                    put("contents", contentsArray)
                    put("systemInstruction", JSONObject().apply {
                        put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
                    })
                }

                val mediaType = "application/json; charset=utf-8".toMediaType()
                val body = requestBodyJson.toString().toRequestBody(mediaType)

                // Primary endpoint using gemini-2.5-flash
                val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$geminiApiKey"
                
                val request = Request.Builder()
                    .url(url)
                    .post(body)
                    .build()

                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val responseBody = response.body?.string() ?: ""
                        val responseJson = JSONObject(responseBody)
                        val candidates = responseJson.optJSONArray("candidates")
                        if (candidates != null && candidates.length() > 0) {
                            val candidate = candidates.getJSONObject(0)
                            val content = candidate.getJSONObject("content")
                            val parts = content.getJSONArray("parts")
                            val replyText = parts.getJSONObject(0).getString("text")

                            val replyMsg = ChatMessage("model", replyText)
                            conversationHistory.add(replyMsg)
                            fullHistory.add(replyMsg)
                            saveHistory()
                            return@withContext parseAndExecuteActions(replyText)
                        }
                    } else {
                        lastErrorMsg = "HTTP error code: ${response.code}"
                    }
                }
            } catch (e: Exception) {
                lastException = e
                e.printStackTrace()
            }
            attempts++
        }

        // If all attempts failed, log warning and fall back to Groq
        val logPrefix = if (lastException != null) lastException.localizedMessage else lastErrorMsg
        android.util.Log.w("JARVIS", "Gemini primary endpoint failed ($logPrefix). Falling back to Groq bridge.")
        
        return@withContext sendGroqMessageFallback(userText, systemPrompt)
    }

    private suspend fun sendGroqMessageFallback(userText: String, systemPrompt: String): String = withContext(Dispatchers.IO) {
        try {
            // Build OpenAI chat completions request body for Groq Llama 3.3
            val messagesArray = JSONArray()
            messagesArray.put(JSONObject().apply {
                put("role", "system")
                put("content", systemPrompt)
            })
            
            val recentHistory = if (fullHistory.size > 20) {
                fullHistory.takeLast(20)
            } else {
                fullHistory
            }
            for (msg in recentHistory) {
                val role = if (msg.role == "model") "assistant" else "user"
                messagesArray.put(JSONObject().apply {
                    put("role", role)
                    put("content", msg.text)
                })
            }

            val requestBodyJson = JSONObject().apply {
                put("model", "llama-3.3-70b-versatile")
                put("messages", messagesArray)
            }

            val mediaType = "application/json; charset=utf-8".toMediaType()
            val body = requestBodyJson.toString().toRequestBody(mediaType)

            val request = Request.Builder()
                .url("https://api.groq.com/openai/v1/chat/completions")
                .header("Authorization", "Bearer $groqApiKey")
                .post(body)
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val errorBody = response.body?.string() ?: ""
                    // Remove last user message since it failed entirely
                    conversationHistory.removeLastOrNull()
                    fullHistory.removeLastOrNull()
                    saveHistory()
                    return@withContext "I am unable to reach either the primary neural path or the backup bridge, sir: ${response.code} $errorBody"
                }

                val responseBody = response.body?.string() ?: ""
                val responseJson = JSONObject(responseBody)
                val choices = responseJson.optJSONArray("choices")
                if (choices == null || choices.length() == 0) {
                    conversationHistory.removeLastOrNull()
                    fullHistory.removeLastOrNull()
                    saveHistory()
                    return@withContext "Both primary and fallback intelligence interfaces returned blank logs, sir."
                }

                val choice = choices.getJSONObject(0)
                val message = choice.getJSONObject("message")
                val replyText = message.getString("content")

                // Save reply to history (we save raw reply so conversation stays consistent, but display notice in console)
                val replyMsg = ChatMessage("model", replyText)
                conversationHistory.add(replyMsg)
                fullHistory.add(replyMsg)
                saveHistory()

                val cleanText = parseAndExecuteActions(replyText)
                
                cleanText
            }
        } catch (e: Exception) {
            e.printStackTrace()
            conversationHistory.removeLastOrNull()
            fullHistory.removeLastOrNull()
            saveHistory()
            "Both primary (Gemini) and fallback (Groq) neural interfaces are offline, sir. Reason: ${e.localizedMessage}"
        }
    }

    private fun parseAndExecuteActions(replyText: String): String {
        var cleanText = replyText
        val actionRegex = """\[ACTION:\s*([A-Z_]+)\s*:\s*([^\]]+)\]""".toRegex()
        val matches = actionRegex.findAll(replyText)

        val actions = mutableListOf<Action>()

        for (match in matches) {
            val command = match.groupValues[1].trim()
            val parameter = match.groupValues[2].trim()

            when (command) {
                "TOGGLE_FLASHLIGHT" -> {
                    val enabled = parameter.lowercase() == "true"
                    actions.add(Action.ToggleFlashlight(enabled))
                }
                "OPEN_APP" -> {
                    actions.add(Action.OpenApp(parameter))
                }
                "SHUTDOWN" -> {
                    actions.add(Action.SystemShutdown)
                }
                "ALARM" -> {
                    val parts = parameter.split(":")
                    if (parts.size == 2) {
                        val hour = parts[0].toIntOrNull() ?: 0
                        val minute = parts[1].toIntOrNull() ?: 0
                        actions.add(Action.SetAlarm(hour, minute))
                    }
                }
                "DIAL" -> {
                    actions.add(Action.DialContact(parameter))
                }
                "MAPS" -> {
                    actions.add(Action.PlotCourse(parameter))
                }
                "PURGE" -> {
                    actions.add(Action.PurgeRam)
                }
                "STEALTH" -> {
                    val enabled = parameter.lowercase() == "true"
                    actions.add(Action.StealthMode(enabled))
                }
                "MEDIA" -> {
                    actions.add(Action.MediaControl(parameter))
                }
                "YOUTUBE_SEARCH" -> {
                    actions.add(Action.YoutubeSearch(parameter))
                }
                "SAVE_MEMORY" -> {
                    val parts = parameter.split(":")
                    if (parts.size >= 2) {
                        val key = parts[0].trim()
                        val value = parts.drop(1).joinToString(":").trim()
                        actions.add(Action.SaveMemory(key, value))
                    }
                }
                "NAVIGATE" -> {
                    actions.add(Action.Navigate(parameter))
                }
                "VOLUME" -> {
                    val percent = parameter.toIntOrNull() ?: 50
                    actions.add(Action.SetVolume(percent))
                }
                "BRIGHTNESS" -> {
                    val percent = parameter.toIntOrNull() ?: 50
                    actions.add(Action.SetBrightness(percent))
                }
                "WIFI" -> {
                    actions.add(Action.ToggleWifi)
                }
                "BLUETOOTH" -> {
                    actions.add(Action.ToggleBluetooth)
                }
                "DND" -> {
                    val enabled = parameter.lowercase() == "true"
                    actions.add(Action.ToggleDnd(enabled))
                }
                "TIMER" -> {
                    val seconds = parameter.toIntOrNull() ?: 60
                    actions.add(Action.SetTimer(seconds))
                }
                "DIAL_CONTACT" -> {
                    actions.add(Action.DialContactByName(parameter))
                }
                "WEATHER" -> {
                    actions.add(Action.WeatherCheck)
                }
            }
            cleanText = cleanText.replace(match.value, "")
        }

        if (actions.isNotEmpty()) {
            onActionsTriggered(actions)
        }

        return cleanText.trim()
    }
}
