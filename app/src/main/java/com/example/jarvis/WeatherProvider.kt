package com.example.jarvis

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class WeatherProvider {

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    private var cachedWeatherString = "Weather: Telemetry pending."
    private var lastFetchTime = 0L
    private val cacheDurationMs = 30 * 60 * 1000L // 30 minutes

    suspend fun getLatestWeatherContext(): String = withContext(Dispatchers.IO) {
        val currentTime = System.currentTimeMillis()
        if (currentTime - lastFetchTime < cacheDurationMs) {
            return@withContext cachedWeatherString
        }

        try {
            // Fetch weather coordinates for New York (default)
            // Latitude: 40.7128, Longitude: -74.0060
            val url = "https://api.open-meteo.com/v1/forecast?latitude=40.7128&longitude=-74.0060&current_weather=true"
            val request = Request.Builder()
                .url(url)
                .build()

            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val responseBody = response.body?.string() ?: ""
                    val json = JSONObject(responseBody)
                    val current = json.getJSONObject("current_weather")
                    val temp = current.getDouble("temperature")
                    val windSpeed = current.getDouble("windspeed")
                    val weatherCode = current.getInt("weathercode")

                    val condition = when (weatherCode) {
                        0 -> "Clear sky"
                        1, 2, 3 -> "Partly cloudy"
                        45, 48 -> "Foggy condition"
                        51, 53, 55 -> "Drizzle"
                        61, 63, 65 -> "Rainy precipitation"
                        71, 73, 75 -> "Snow fall"
                        80, 81, 82 -> "Rain showers"
                        95, 96, 99 -> "Severe Thunderstorms"
                        else -> "Calm atmosphere"
                    }

                    cachedWeatherString = "Temp: ${temp}°C, Wind: ${windSpeed} km/h, Condition: $condition"
                    lastFetchTime = currentTime
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        cachedWeatherString
    }
}
