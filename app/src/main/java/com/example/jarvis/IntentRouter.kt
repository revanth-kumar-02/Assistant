package com.example.jarvis

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class IntentRouter(private val apiKey: String) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    enum class QueryIntent {
        MEMORY, DEVICE_ACTION, SEARCH, GENERAL_CONVERSATION
    }

    data class IntentResult(
        val intent: QueryIntent,
        val searchQuery: String
    )

    suspend fun routeIntent(query: String): IntentResult = withContext(Dispatchers.IO) {
        val systemPrompt = """
            You are the Intent Router for a secure, multi-state Android AI assistant.
            Classify the user's query into one of these 4 intents:
            1. MEMORY: The user tells you to remember personal details, preferences, facts, or asks you what you know/remember about them (e.g., "Remember my favorite app is Spotify", "What did I say my coffee preference is?", "What is my name?").
            2. DEVICE_ACTION: Direct commands to control hardware or local apps (e.g., "Open WhatsApp", "turn off flashlight", "set volume to 80%", "dim brightness", "set a timer"). Note: Direct queries about weather forecast, news, or stock prices should prefer SEARCH.
            3. SEARCH: Queries needing current, real-time, live or recent web information that requires searching the internet (e.g., "latest AI news", "current weather tomorrow", "yesterday's sports score", "Bitcoin price", "traffic to home", "what is trending today").
            4. GENERAL_CONVERSATION: General chit-chat, greetings, jokes, philosophical or factual explanations not requiring live info or device execution (e.g., "tell me a joke", "how many planck units in a meter?", "hello jarvis", "write a poem").

            If the intent is SEARCH, you must also synthesize the optimal, concise query string for a search engine to get the relevant web results. Keep it to 2-4 keywords. For other intents, return an empty string for searchQuery.

            You MUST respond with a single, valid JSON object containing exactly these fields: "intent" and "searchQuery".
            "intent" must be one of: "MEMORY", "DEVICE_ACTION", "SEARCH", "GENERAL_CONVERSATION"

            Example Outputs:
            - Query: "What's the weather today?" -> {"intent": "SEARCH", "searchQuery": "current weather"}
            - Query: "Open Spotify" -> {"intent": "DEVICE_ACTION", "searchQuery": ""}
            - Query: "Remember my name is Pepper" -> {"intent": "MEMORY", "searchQuery": ""}
            - Query: "How are you?" -> {"intent": "GENERAL_CONVERSATION", "searchQuery": ""}
        """.trimIndent()

        try {
            val requestBodyJson = JSONObject().apply {
                put("contents", JSONArray().put(JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().put(JSONObject().apply {
                        put("text", "Query: \"$query\"")
                    }))
                }))
                put("systemInstruction", JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().apply {
                        put("text", systemPrompt)
                    }))
                })
                put("generationConfig", JSONObject().apply {
                    put("responseMimeType", "application/json")
                    put("temperature", 0.0) // Low temperature for consistent classification
                })
            }

            val mediaType = "application/json; charset=utf-8".toMediaType()
            val body = requestBodyJson.toString().toRequestBody(mediaType)
            val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey"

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
                        val rawJsonText = parts.getJSONObject(0).getString("text")

                        val resultJson = JSONObject(rawJsonText.trim())
                        val intentStr = resultJson.getString("intent")
                        val searchQuery = resultJson.optString("searchQuery", "")

                        val intent = when (intentStr) {
                            "MEMORY" -> QueryIntent.MEMORY
                            "DEVICE_ACTION" -> QueryIntent.DEVICE_ACTION
                            "SEARCH" -> QueryIntent.SEARCH
                            else -> QueryIntent.GENERAL_CONVERSATION
                        }
                        android.util.Log.d("IntentRouter", "Successfully classified query: \"$query\" -> Intent: $intent, SearchQuery: \"$searchQuery\"")
                        return@withContext IntentResult(intent, searchQuery)
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            android.util.Log.e("IntentRouter", "Error running classification: ${e.localizedMessage}")
        }

        // Fallback: Default to GENERAL_CONVERSATION
        return@withContext IntentResult(QueryIntent.GENERAL_CONVERSATION, "")
    }
}
