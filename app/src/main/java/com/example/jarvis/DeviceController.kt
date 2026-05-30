package com.example.jarvis

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.StatFs
import android.os.SystemClock
import android.provider.AlarmClock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class AppEntry(
    val name: String,
    val packageName: String,
    val label: String
)

sealed class OpenAppResult {
    object Success : OpenAppResult()
    object NotFound : OpenAppResult()
    data class Ambiguous(val candidates: List<String>) : OpenAppResult()
}

class DeviceController(private val context: Context) {

    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private var isFlashlightOn = false

    private val appRegistry = mutableListOf<AppEntry>()

    init {
        buildAppRegistry()
    }

    private fun buildAppRegistry() {
        appRegistry.clear()
        try {
            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN, null).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val resolveInfos = pm.queryIntentActivities(intent, 0)
            for (resolveInfo in resolveInfos) {
                val packageName = resolveInfo.activityInfo.packageName
                val label = resolveInfo.loadLabel(pm).toString()
                val name = resolveInfo.activityInfo.name
                appRegistry.add(AppEntry(name = name, packageName = packageName, label = label))
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun normalizeText(text: String): String {
        return text.lowercase(Locale.getDefault())
            .replace(Regex("[^a-z0-9\\s]"), "") // Remove punctuation
            .replace(Regex("\\s+"), " ")        // Normalize spaces
            .trim()
    }

    private fun getMatchScore(query: String, label: String): Int {
        val normQuery = normalizeText(query)
        val normLabel = normalizeText(label)
        if (normQuery.isEmpty() || normLabel.isEmpty()) return 0
        
        // Exact match
        if (normQuery == normLabel) return 100
        
        // Starts with / Contains
        if (normLabel.startsWith(normQuery)) {
            return 95 - (normLabel.length - normQuery.length)
        }
        if (normQuery.startsWith(normLabel)) {
            return 90 - (normQuery.length - normLabel.length)
        }
        if (normLabel.contains(normQuery)) {
            return 85 - (normLabel.length - normQuery.length)
        }
        if (normQuery.contains(normLabel)) {
            return 80 - (normQuery.length - normLabel.length)
        }
        
        // Token overlap match
        val queryTokens = normQuery.split(" ").filter { it.isNotEmpty() }
        val labelTokens = normLabel.split(" ").filter { it.isNotEmpty() }
        if (queryTokens.isEmpty() || labelTokens.isEmpty()) return 0
        
        var matchedCount = 0
        for (qToken in queryTokens) {
            if (labelTokens.contains(qToken)) {
                matchedCount++
            }
        }
        
        if (matchedCount > 0) {
            val queryRatio = matchedCount.toFloat() / queryTokens.size
            val labelRatio = matchedCount.toFloat() / labelTokens.size
            val score = (queryRatio * 60 + labelRatio * 15).toInt()
            return score
        }
        
        return 0
    }

    fun openApplication(query: String): OpenAppResult {
        val pm = context.packageManager
        // 1. Try launching direct package
        try {
            val intent = pm.getLaunchIntentForPackage(query)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                return OpenAppResult.Success
            }
        } catch (e: Exception) {}

        // 2. Fuzzy matching from registry
        val candidates = mutableListOf<Pair<AppEntry, Int>>()
        for (app in appRegistry) {
            val score = getMatchScore(query, app.label)
            if (score >= 50) {
                candidates.add(Pair(app, score))
            }
        }

        if (candidates.isEmpty()) {
            return OpenAppResult.NotFound
        }

        // Sort candidates by score descending
        candidates.sortByDescending { it.second }

        // If only 1 candidate exists, or if top candidate is much stronger
        if (candidates.size == 1) {
            val bestApp = candidates[0].first
            return launchAppEntry(bestApp)
        }

        val topScore = candidates[0].second
        val secondScore = candidates[1].second
        if (topScore - secondScore >= 15) {
            return launchAppEntry(candidates[0].first)
        }

        // Otherwise, it's ambiguous
        val names = candidates.map { it.first.label }.distinct().take(3)
        return OpenAppResult.Ambiguous(names)
    }

    private fun launchAppEntry(app: AppEntry): OpenAppResult {
        return try {
            val pm = context.packageManager
            val intent = pm.getLaunchIntentForPackage(app.packageName)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                OpenAppResult.Success
            } else {
                OpenAppResult.NotFound
            }
        } catch (e: Exception) {
            OpenAppResult.NotFound
        }
    }

    fun searchYoutube(query: String): Boolean {
        return try {
            val intent = Intent(Intent.ACTION_SEARCH).apply {
                setPackage("com.google.android.youtube")
                putExtra("query", query)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            try {
                val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=${Uri.encode(query)}")).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                context.startActivity(webIntent)
                true
            } catch (ex: Exception) {
                ex.printStackTrace()
                false
            }
        }
    }

    fun getBatteryLevel(): Int {
        return try {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        } catch (e: Exception) {
            -1
        }
    }

    fun getBatteryTemperature(): Float {
        return try {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val temp = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
            temp / 10f
        } catch (e: Exception) {
            0.0f
        }
    }

    fun getIsCharging(): Boolean {
        return try {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        } catch (e: Exception) {
            false
        }
    }

    fun toggleFlashlight(enabled: Boolean): Boolean {
        return try {
            val cameraId = cameraManager.cameraIdList.firstOrNull { id ->
                val characteristics = cameraManager.getCameraCharacteristics(id)
                characteristics.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            if (cameraId != null) {
                cameraManager.setTorchMode(cameraId, enabled)
                isFlashlightOn = enabled
                true
            } else {
                false
            }
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun getFlashlightState(): Boolean {
        return isFlashlightOn
    }



    fun setAlarm(hour: Int, minute: Int): Boolean {
        return try {
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour)
                putExtra(AlarmClock.EXTRA_MINUTES, minute)
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                putExtra(AlarmClock.EXTRA_MESSAGE, "J.A.R.V.I.S. Scheduled Alarm")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun dialContact(number: String): Boolean {
        return try {
            val intent = Intent(Intent.ACTION_DIAL).apply {
                data = Uri.parse("tel:$number")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun plotCourse(query: String): Boolean {
        return try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                data = Uri.parse("geo:0,0?q=${Uri.encode(query)}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun toggleStealthMode(enabled: Boolean): Boolean {
        return try {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            if (enabled) {
                audioManager.ringerMode = android.media.AudioManager.RINGER_MODE_VIBRATE
            } else {
                audioManager.ringerMode = android.media.AudioManager.RINGER_MODE_NORMAL
            }
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun controlMedia(action: String): Boolean {
        return try {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            val keyCode = when (action.lowercase().trim()) {
                "play", "pause" -> android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                "next", "skip" -> android.view.KeyEvent.KEYCODE_MEDIA_NEXT
                "previous", "back" -> android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
                else -> return false
            }
            val downIntent = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
                putExtra(Intent.EXTRA_KEY_EVENT, android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, keyCode))
            }
            context.sendOrderedBroadcast(downIntent, null)
            
            val upIntent = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
                putExtra(Intent.EXTRA_KEY_EVENT, android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, keyCode))
            }
            context.sendOrderedBroadcast(upIntent, null)
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun getRamUsage(): String {
        return try {
            val runtime = Runtime.getRuntime()
            val usedMem = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)
            val maxMem = runtime.maxMemory() / (1024 * 1024)
            "$usedMem MB / $maxMem MB"
        } catch (e: Exception) {
            "Unknown"
        }
    }

    fun getStorageUsage(): String {
        return try {
            val path = android.os.Environment.getDataDirectory()
            val stat = StatFs(path.path)
            val bytesAvailable = stat.blockSizeLong * stat.availableBlocksLong
            val bytesTotal = stat.blockSizeLong * stat.blockCountLong
            val gigaAvailable = bytesAvailable / (1024 * 1024 * 1024)
            val gigaTotal = bytesTotal / (1024 * 1024 * 1024)
            "$gigaAvailable GB free of $gigaTotal GB total"
        } catch (e: Exception) {
            "Unknown"
        }
    }

    fun getUptime(): String {
        val uptimeMs = SystemClock.elapsedRealtime()
        val uptimeSec = uptimeMs / 1000
        val hours = uptimeSec / 3600
        val minutes = (uptimeSec % 3600) / 60
        return "${hours}h ${minutes}m"
    }

    fun setVolume(percent: Int): Boolean {
        return try {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            val maxVolume = audioManager.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
            val targetVolume = (percent.coerceIn(0, 100) * maxVolume) / 100
            audioManager.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, targetVolume, android.media.AudioManager.FLAG_SHOW_UI)
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun setBrightness(percent: Int): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !android.provider.Settings.System.canWrite(context)) {
                val intent = Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                false
            } else {
                val targetBrightness = (percent.coerceIn(0, 100) * 255) / 100
                android.provider.Settings.System.putInt(
                    context.contentResolver,
                    android.provider.Settings.System.SCREEN_BRIGHTNESS,
                    targetBrightness
                )
                true
            }
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun toggleWifi(): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val panelIntent = Intent(android.provider.Settings.Panel.ACTION_WIFI).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(panelIntent)
            } else {
                val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
                @Suppress("DEPRECATION")
                wifiManager.isWifiEnabled = !wifiManager.isWifiEnabled
            }
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun toggleBluetooth(): Boolean {
        return try {
            val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as android.bluetooth.BluetoothManager
            val bluetoothAdapter = bluetoothManager.adapter
            if (bluetoothAdapter == null) return false
            
            if (bluetoothAdapter.isEnabled) {
                @Suppress("DEPRECATION")
                bluetoothAdapter.disable()
            } else {
                @Suppress("DEPRECATION")
                bluetoothAdapter.enable()
            }
            true
        } catch (e: Exception) {
            try {
                val intent = Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                true
            } catch (ex: Exception) {
                ex.printStackTrace()
                false
            }
        }
    }

    fun toggleDnd(enabled: Boolean): Boolean {
        return try {
            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                if (!notificationManager.isNotificationPolicyAccessGranted) {
                    val intent = Intent(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    false
                } else {
                    if (enabled) {
                        notificationManager.setInterruptionFilter(android.app.NotificationManager.INTERRUPTION_FILTER_NONE)
                    } else {
                        notificationManager.setInterruptionFilter(android.app.NotificationManager.INTERRUPTION_FILTER_ALL)
                    }
                    true
                }
            } else {
                false
            }
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun setTimer(seconds: Int): Boolean {
        return try {
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                putExtra(AlarmClock.EXTRA_MESSAGE, "J.A.R.V.I.S. Scheduled Timer")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun dialContactByName(nameQuery: String): Boolean {
        return try {
            val contentResolver = context.contentResolver
            val uri = android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI
            val projection = arrayOf(
                android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            val cursor = contentResolver.query(
                uri,
                projection,
                "${android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
                arrayOf("%$nameQuery%"),
                null
            )
            
            var foundNumber: String? = null
            cursor?.use {
                if (it.moveToFirst()) {
                    val numberIndex = it.getColumnIndex(android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER)
                    foundNumber = it.getString(numberIndex)
                }
            }
            
            if (foundNumber != null) {
                dialContact(foundNumber)
            } else {
                false
            }
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun getSystemContextString(): String {
        val dateFormat = SimpleDateFormat("EEEE, MMMM dd, yyyy, hh:mm a", Locale.getDefault())
        val currentTime = dateFormat.format(Date())
        val battery = getBatteryLevel()
        val batteryTemp = getBatteryTemperature()
        val isCharging = getIsCharging()
        val deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}"
        val flashlight = if (isFlashlightOn) "ON" else "OFF"
        val ram = getRamUsage()
        val storage = getStorageUsage()
        val uptime = getUptime()
        
        return """
            [System Telemetry Context]
            Current Time: $currentTime
            Device Model: $deviceModel
            Uptime: $uptime
            Battery Level: $battery% (Charging: $isCharging)
            Battery Core Temp: $batteryTemp°C
            Flashlight State: $flashlight
            JVM RAM Usage: $ram
            Internal Disk Space: $storage
        """.trimIndent()
    }
}
