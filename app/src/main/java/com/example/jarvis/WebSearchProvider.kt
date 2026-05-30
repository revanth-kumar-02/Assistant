package com.example.jarvis

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

class WebSearchProvider {

    data class CachedResult(val content: String, val timestamp: Long)

    private val cache = ConcurrentHashMap<String, CachedResult>()
    private val cacheDurationMs = 15 * 60 * 1000L // 15 minutes cache

    suspend fun searchWeb(query: String): String = withContext(Dispatchers.IO) {
        val normalizedQuery = query.trim().lowercase()
        if (normalizedQuery.isEmpty()) return@withContext "Query is empty."

        val cached = cache[normalizedQuery]
        val currentTime = System.currentTimeMillis()
        if (cached != null && (currentTime - cached.timestamp < cacheDurationMs)) {
            android.util.Log.d("WebSearchProvider", "Serving search from cache for query: $query")
            return@withContext cached.content
        }

        try {
            android.util.Log.d("WebSearchProvider", "Performing web search for query: $query")
            val encodedQuery = URLEncoder.encode(query, "UTF-8")
            val url = "https://html.duckduckgo.com/html/?q=$encodedQuery"
            
            val doc = Jsoup.connect(url)
                .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                .timeout(8000)
                .followRedirects(true)
                .get()

            val sb = StringBuilder()
            val results = mutableListOf<String>()

            // Try standard DDG HTML selectors
            val items = doc.select(".result")
            if (!items.isEmpty()) {
                for (item in items.take(5)) {
                    val title = item.select(".result__title, .result__a").text().trim()
                    val snippet = item.select(".result__snippet").text().trim()
                    val link = item.select(".result__a").attr("href").trim()
                    if (title.isNotEmpty() && snippet.isNotEmpty()) {
                        results.add("- **$title**\n  $snippet\n  Source: $link")
                    }
                }
            }

            // Fallback: Try DDG Lite HTML selectors
            if (results.isEmpty()) {
                android.util.Log.d("WebSearchProvider", "Standard DDG html empty, falling back to DDG Lite for query: $query")
                val liteUrl = "https://lite.duckduckgo.com/lite/"
                val liteDoc = Jsoup.connect(liteUrl)
                    .data("q", query)
                    .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                    .timeout(8000)
                    .post()

                val links = liteDoc.select("a.result-link")
                val snippets = liteDoc.select("td.result-snippet")
                
                for (i in 0 until minOf(links.size, snippets.size, 5)) {
                    val title = links[i].text().trim()
                    val link = links[i].attr("href").trim()
                    val snippet = snippets[i].text().trim()
                    if (title.isNotEmpty() && snippet.isNotEmpty()) {
                        results.add("- **$title**\n  $snippet\n  Source: $link")
                    }
                }
            }

            if (results.isNotEmpty()) {
                sb.append("Web search results for: \"$query\"\n\n")
                results.forEach { sb.append(it).append("\n\n") }
                val finalResults = sb.toString().trim()
                cache[normalizedQuery] = CachedResult(finalResults, currentTime)
                return@withContext finalResults
            } else {
                return@withContext "No web search results found for \"$query\"."
            }

        } catch (e: Exception) {
            e.printStackTrace()
            return@withContext "Error retrieving real-time web results: ${e.localizedMessage}"
        }
    }
}
