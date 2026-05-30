package com.example.jarvis

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale as drawScale
import androidx.compose.ui.graphics.drawscope.translate as drawTranslate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.*
import kotlinx.coroutines.delay

@Composable
fun JarvisAppScreen(
    deviceController: DeviceController,
    jarvisAgent: JarvisAgent,
    voiceManager: VoiceManager,
    voiceState: VoiceState,
    voiceRms: Float,
    chatMessages: List<JarvisAgent.ChatMessage>,
    activeAssistant: JarvisAgent.AssistantMode,
    redAlertMode: Boolean,
    selectedTab: String,
    onTabSelected: (String) -> Unit,
    onRedAlertToggled: (Boolean) -> Unit,
    onTextCommandSubmitted: (String) -> Unit,
    onClearHistory: () -> Unit,
    weatherProvider: WeatherProvider,
    onShareConversation: () -> Unit
) {
    val context = LocalContext.current

    // Double tap scaling factor state for AI Core Globe
    var orbScaleFactor by remember { mutableStateOf(1.0f) }

    // Permissions check
    val permissions = arrayOf(
        Manifest.permission.RECORD_AUDIO,
        Manifest.permission.CAMERA,
        Manifest.permission.READ_CONTACTS,
        Manifest.permission.ACCESS_COARSE_LOCATION,
        Manifest.permission.ACCESS_FINE_LOCATION
    )
    var permissionsGranted by remember {
        mutableStateOf(
            permissions.all {
                ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
            }
        )
    }
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        permissionsGranted = result.values.all { it }
        if (!permissionsGranted) {
            Toast.makeText(context, "Permissions required for operational status, sir.", Toast.LENGTH_LONG).show()
        }
    }

    LaunchedEffect(permissionsGranted) {
        if (permissionsGranted) {
            try {
                val serviceIntent = android.content.Intent(context, JarvisService::class.java)
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    context.startForegroundService(serviceIntent)
                } else {
                    context.startService(serviceIntent)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
            val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            val timeGreeting = when (hour) {
                in 5..11 -> "Good morning"
                in 12..16 -> "Good afternoon"
                in 17..21 -> "Good evening"
                else -> "Systems online"
            }
            val startupSpeech = if (activeAssistant == JarvisAgent.AssistantMode.FRIDAY) {
                "FRIDAY $timeGreeting, boss. Ready."
            } else {
                "JARVIS $timeGreeting, sir. Standing by."
            }
            voiceManager.speak(startupSpeech)
        } else {
            launcher.launch(permissions)
        }
    }

    // Colors & Theme mappings
    val isFriday = activeAssistant == JarvisAgent.AssistantMode.FRIDAY
    val themeColor = if (redAlertMode) {
        Color(0xFFD50000) // Crimson
    } else if (isFriday) {
        Color(0xFFFF8F00) // Amber / Orange
    } else {
        Color(0xFF00E5FF) // Neon Cyan
    }

    val secColor = if (redAlertMode) {
        Color(0xFFFFD54F) // Gold
    } else if (isFriday) {
        Color(0xFFFFAB00) // Dark Amber
    } else {
        Color(0xFF00B0FF) // Electric Blue
    }

    // Glassmorphism card bg
    val cardBg = Color(0xFF0C1322).copy(alpha = 0.5f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF03060b))
            .safeContentPadding()
    ) {
        // Holographic grid background lines
        Canvas(modifier = Modifier.fillMaxSize()) {
            val gridSpacing = 50.dp.toPx()
            val gridColor = themeColor.copy(alpha = 0.02f)
            
            var x = 0f
            while (x < size.width) {
                drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                x += gridSpacing
            }
            
            var y = 0f
            while (y < size.height) {
                drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                y += gridSpacing
            }
        }

        // Main content column (Anchored/Non-Scrollable at root)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (!redAlertMode) {
                // 1. Header Component
                HeaderSection(
                    activeAssistant = activeAssistant,
                    themeColor = themeColor,
                    redAlertMode = redAlertMode,
                    onSettingsClicked = { onTabSelected(if (selectedTab == "SETTINGS") "VOICE" else "SETTINGS") },
                    onAvatarClicked = {
                        val nextAssistant = if (activeAssistant == JarvisAgent.AssistantMode.JARVIS) {
                            JarvisAgent.AssistantMode.FRIDAY
                        } else {
                            JarvisAgent.AssistantMode.JARVIS
                        }
                        onTextCommandSubmitted("switch to ${nextAssistant.name.lowercase()}")
                    }
                )
                Spacer(modifier = Modifier.height(6.dp))
            }

            // Tab Page Router (Fills remaining height)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                AnimatedContent(
                    targetState = selectedTab,
                    transitionSpec = {
                        fadeIn(animationSpec = tween(220)) togetherWith fadeOut(animationSpec = tween(220))
                    },
                    label = "TabPageTransition"
                ) { targetTab ->
                    when (targetTab) {
                        "VOICE" -> {
                            if (redAlertMode) {
                                RedAlertDashboard(
                                    state = voiceState,
                                    rmsDb = voiceRms,
                                    onDisableAlert = { onRedAlertToggled(false) },
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Column(
                                    modifier = Modifier.fillMaxSize(),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.SpaceBetween
                                ) {
                                    // 2. Telemetry Status row
                                    StatusRowSection(deviceController = deviceController, themeColor = themeColor, voiceState = voiceState)

                                    Spacer(modifier = Modifier.height(10.dp))

                                    // 3. AI Core Visualization (Holographic Globe - takes major space)
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .weight(3.5f)
                                            .pointerInput(Unit) {
                                                detectTapGestures(
                                                    onDoubleTap = {
                                                        orbScaleFactor = if (orbScaleFactor == 1.0f) 1.35f else 1.0f
                                                    }
                                                )
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        HolographicGlobe(
                                            state = voiceState,
                                            rmsDb = voiceRms,
                                            isFriday = isFriday,
                                            redAlertMode = redAlertMode,
                                            scaleFactor = orbScaleFactor,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }

                                    Spacer(modifier = Modifier.height(10.dp))

                                    // 4. Voice Status Card
                                    VoiceStatusCard(voiceState = voiceState, themeColor = themeColor, isFriday = isFriday)

                                    Spacer(modifier = Modifier.height(12.dp))

                                    // 5. Conversation Cards Section (Weighted & Internally Scrollable)
                                    ConversationSection(
                                        chatMessages = chatMessages,
                                        themeColor = themeColor,
                                        secColor = secColor,
                                        voiceManager = voiceManager,
                                        voiceState = voiceState,
                                        modifier = Modifier.weight(4.5f)
                                    )

                                    Spacer(modifier = Modifier.height(8.dp))

                                    // 6. Voice Control Button
                                    VoiceControlButton(
                                        voiceState = voiceState,
                                        voiceManager = voiceManager,
                                        themeColor = themeColor,
                                        voiceRms = voiceRms,
                                        permissionsGranted = permissionsGranted,
                                        onTriggerPermission = { launcher.launch(permissions) }
                                    )
                                }
                            }
                        }

                        "HISTORY" -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                            ) {
                                Text(
                                    text = "COMMUNICATION HISTORY",
                                    color = themeColor,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 18.sp,
                                    modifier = Modifier.padding(bottom = 12.dp)
                                )
                                
                                val fullHistory = jarvisAgent.getFullHistory()
                                if (fullHistory.isEmpty()) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(300.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "Memory transcripts empty, sir.",
                                            color = themeColor.copy(alpha = 0.4f),
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 13.sp
                                        )
                                    }
                                } else {
                                    fullHistory.forEach { message ->
                                        ChatMessageCard(message = message, themeColor = themeColor, secColor = secColor, voiceManager = voiceManager)
                                        Spacer(modifier = Modifier.height(8.dp))
                                    }
                                }
                            }
                        }

                        "ACTIONS" -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                            ) {
                                Text(
                                    text = "TACTICAL SYSTEM ACTIONS",
                                    color = themeColor,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 18.sp,
                                    modifier = Modifier.padding(bottom = 16.dp)
                                )
                                
                                ActionsControlPanel(
                                    deviceController = deviceController,
                                    voiceManager = voiceManager,
                                    themeColor = themeColor,
                                    onCommandSubmitted = onTextCommandSubmitted
                                )
                            }
                        }

                        "SETTINGS" -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                            ) {
                                Text(
                                    text = "SYSTEM SETTINGS",
                                    color = themeColor,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 18.sp,
                                    modifier = Modifier.padding(bottom = 16.dp)
                                )
                                
                                SettingsPanel(
                                    activeAssistant = activeAssistant,
                                    redAlertMode = redAlertMode,
                                    onRedAlertToggled = onRedAlertToggled,
                                    themeColor = themeColor,
                                    onCommandSubmitted = onTextCommandSubmitted,
                                    deviceController = deviceController,
                                    onClearHistory = onClearHistory,
                                    weatherProvider = weatherProvider,
                                    onShareConversation = onShareConversation
                                )
                            }
                        }
                    }
                }
            }
        }


    }
}

// ==========================================
// 1. Header Component
// ==========================================
@Composable
fun HeaderSection(
    activeAssistant: JarvisAgent.AssistantMode,
    themeColor: Color,
    redAlertMode: Boolean,
    onSettingsClicked: () -> Unit,
    onAvatarClicked: () -> Unit
) {
    val isFriday = activeAssistant == JarvisAgent.AssistantMode.FRIDAY
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text(
                text = if (isFriday) "F.R.I.D.A.Y" else "J.A.R.V.I.S",
                color = themeColor,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 28.sp,
                letterSpacing = 2.sp
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 2.dp)
            ) {
                // Blinking operational status dot
                val infiniteTransition = rememberInfiniteTransition(label = "blink")
                val alpha by infiniteTransition.animateFloat(
                    initialValue = 0.3f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(800, easing = LinearEasing),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "blink_dot"
                )
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF00FF88).copy(alpha = alpha))
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "SYSTEM ONLINE",
                    color = Color(0xFF00FF88),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.sp
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            IconButton(
                onClick = onSettingsClicked,
                modifier = Modifier
                    .border(1.dp, themeColor.copy(alpha = 0.2f), CircleShape)
                    .background(Color(0xFF0C1322).copy(alpha = 0.4f))
                    .size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = "Settings",
                    tint = themeColor,
                    modifier = Modifier.size(18.dp)
                )
            }
            
            // Stark avatar display (clickable)
            Box(
                modifier = Modifier
                    .border(1.5.dp, themeColor.copy(alpha = 0.5f), CircleShape)
                    .clickable { onAvatarClicked() }
                    .padding(3.dp)
                    .size(38.dp),
                contentAlignment = Alignment.Center
            ) {
                AssistantAvatar(activeAssistant = activeAssistant, redAlertMode = redAlertMode, tint = themeColor)
            }
        }
    }
}

// ==========================================
// 2. Status telemetry row
// ==========================================
@Composable
fun StatusRowSection(deviceController: DeviceController, themeColor: Color, voiceState: VoiceState) {
    val formatter = remember { SimpleDateFormat("hh:mm a", Locale.getDefault()) }
    var currentTime by remember { mutableStateOf(formatter.format(Date())) }
    LaunchedEffect(Unit) {
        while (true) {
            currentTime = formatter.format(Date())
            delay(15000)
        }
    }

    val battery = deviceController.getBatteryLevel()
    val isCharging = deviceController.getIsCharging()
    val chargingSuffix = if (isCharging) " ⚡" else ""
    
    val voiceStatus = when (voiceState) {
        VoiceState.IDLE -> "ONLINE"
        VoiceState.STANDBY -> "STANDBY"
        VoiceState.LISTENING -> "ACTIVE"
        VoiceState.THINKING -> "THNK"
        VoiceState.SPEAKING -> "VOCAL"
        VoiceState.CONVERSATION_MODE -> "CONV"
        VoiceState.SLEEPING -> "SLEEP"
        VoiceState.ERROR -> "WARN"
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        StatusCard(title = "TIME", value = currentTime, iconType = "TIME", themeColor = themeColor, modifier = Modifier.weight(1f))
        StatusCard(title = "BATTERY", value = "$battery%$chargingSuffix", iconType = "BATTERY", themeColor = themeColor, modifier = Modifier.weight(1f))
        StatusCard(title = "NETWORK", value = "STRONG", iconType = "NETWORK", themeColor = themeColor, modifier = Modifier.weight(1f))
        StatusCard(title = "STATUS", value = voiceStatus, iconType = "STATUS", themeColor = themeColor, modifier = Modifier.weight(1f))
    }
}

@Composable
fun StatusCard(title: String, value: String, iconType: String, themeColor: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .border(1.dp, themeColor.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
            .background(Color(0xFF0C1322).copy(alpha = 0.5f))
            .padding(horizontal = 5.dp, vertical = 4.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            StatusCardIcon(type = iconType, tint = themeColor, modifier = Modifier.size(12.dp))
            Column(verticalArrangement = Arrangement.Center) {
                Text(
                    text = value,
                    color = Color.White,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1
                )
                Text(
                    text = title,
                    color = themeColor.copy(alpha = 0.6f),
                    fontSize = 7.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 0.5.sp,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun StatusCardIcon(type: String, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(12.dp)) {
        val w = size.width
        val h = size.height
        when (type) {
            "TIME" -> {
                val stroke = 1.dp.toPx()
                drawCircle(tint, w / 2, Offset(w / 2, h / 2), style = Stroke(stroke))
                drawLine(tint, Offset(w / 2, h / 2), Offset(w / 2, h * 0.25f), strokeWidth = stroke)
                drawLine(tint, Offset(w / 2, h / 2), Offset(w * 0.7f, h / 2), strokeWidth = stroke)
            }
            "BATTERY" -> {
                val stroke = 1.dp.toPx()
                drawRoundRect(tint, Offset(0f, h * 0.15f), Size(w * 0.8f, h * 0.7f), CornerRadius(1.dp.toPx(), 1.dp.toPx()), style = Stroke(stroke))
                drawRect(tint, Offset(w * 0.83f, h * 0.35f), Size(w * 0.17f, h * 0.3f))
                drawRect(tint, Offset(w * 0.15f, h * 0.25f), Size(w * 0.5f, h * 0.5f))
            }
            "NETWORK" -> {
                val stroke = 1.dp.toPx()
                drawCircle(tint, 1.dp.toPx(), Offset(w / 2, h * 0.85f))
                drawArc(tint, 220f, 100f, false, Offset(w * 0.3f, h * 0.5f), Size(w * 0.4f, h * 0.4f), style = Stroke(stroke))
                drawArc(tint, 220f, 100f, false, Offset(w * 0.15f, h * 0.25f), Size(w * 0.7f, h * 0.7f), style = Stroke(stroke))
                drawArc(tint, 220f, 100f, false, Offset(0f, 0f), Size(w, h), style = Stroke(stroke))
            }
            "STATUS" -> {
                val stroke = 1.dp.toPx()
                drawCircle(tint, w * 0.22f, Offset(w * 0.35f, h * 0.6f), style = Stroke(stroke))
                drawCircle(tint, w * 0.28f, Offset(w * 0.6f, h * 0.45f), style = Stroke(stroke))
                drawCircle(tint, w * 0.22f, Offset(w * 0.8f, h * 0.6f), style = Stroke(stroke))
                drawLine(tint, Offset(w * 0.35f, h * 0.82f), Offset(w * 0.8f, h * 0.82f), strokeWidth = stroke)
            }
        }
    }
}

// ==========================================
// 3. Holographic Globe Core Visualizer
// ==========================================
@Composable
fun HolographicGlobe(
    state: VoiceState,
    rmsDb: Float,
    isFriday: Boolean,
    redAlertMode: Boolean,
    scaleFactor: Float,
    modifier: Modifier = Modifier
) {
    // 1. Particle System initialization (Drifting energy nodes)
    val particles = remember {
        List(15) {
            HolographicParticle(
                angle = (0..359).random().toFloat(),
                distance = 0.2f + (0..80).random().toFloat() / 100f,
                speed = 8f + (0..12).random().toFloat(),
                size = 1.5f + (0..20).random().toFloat() / 10f,
                alpha = 0.15f + (0..50).random().toFloat() / 100f
            )
        }
    }

    // 2. State-driven continuous physics loop for frame-rate independent rotations
    var rotationAngle by remember { mutableStateOf(0f) }
    var innerRotationAngle by remember { mutableStateOf(0f) }
    var pitchAngle by remember { mutableStateOf(0f) }
    
    val targetSpeed = when (state) {
        VoiceState.LISTENING -> 2.5f
        VoiceState.SPEAKING -> 2.0f
        VoiceState.THINKING -> 1.5f
        else -> 1.0f
    }
    
    val smoothSpeed by animateFloatAsState(
        targetValue = targetSpeed,
        animationSpec = tween(800, easing = EaseInOutSine),
        label = "smoothSpeed"
    )

    LaunchedEffect(state) {
        var lastTime = System.nanoTime()
        while (true) {
            withFrameNanos { time ->
                val deltaSeconds = (time - lastTime) / 1_000_000_000f
                lastTime = time
                
                // Rotation angle increments
                rotationAngle = (rotationAngle + deltaSeconds * 18f * smoothSpeed) % 360f
                innerRotationAngle = (innerRotationAngle - deltaSeconds * 12f * smoothSpeed) % 360f
                pitchAngle = (pitchAngle + deltaSeconds * 8f * smoothSpeed) % 360f

                // Drifting energy particles updates
                particles.forEach { p ->
                    p.angle = (p.angle + deltaSeconds * p.speed * smoothSpeed) % 360f
                    // Subtle orbital drift
                    p.distance = p.distance + (Math.sin((pitchAngle * 0.04f + p.angle * 0.02f).toDouble()).toFloat() * 0.0006f)
                    p.distance = p.distance.coerceIn(0.15f, 1.25f)
                }
            }
        }
    }

    // 3. Gentle Breathing floating offset (Organic floating AI core effect)
    val infiniteTransition = rememberInfiniteTransition(label = "core_glow")
    
    val breatheScale by infiniteTransition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(
            animation = tween(2500, easing = EaseInOutSine),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breathe"
    )
    
    val floatX by infiniteTransition.animateFloat(
        initialValue = -4f,
        targetValue = 4f,
        animationSpec = infiniteRepeatable(
            animation = tween(4200, easing = EaseInOutSine),
            repeatMode = RepeatMode.Reverse
        ),
        label = "floatX"
    )
    
    val floatY by infiniteTransition.animateFloat(
        initialValue = -7f,
        targetValue = 7f,
        animationSpec = infiniteRepeatable(
            animation = tween(5300, easing = EaseInOutSine),
            repeatMode = RepeatMode.Reverse
        ),
        label = "floatY"
    )

    val phaseShift by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 2 * Math.PI.toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "phaseShift"
    )

    // 4. Dampened Low-Pass Filtered RMS Reactiveness
    val targetReactiveScale = when (state) {
        VoiceState.LISTENING -> 1.04f + (rmsDb.coerceAtLeast(0f) / 45f).coerceAtMost(0.04f)
        VoiceState.SPEAKING -> 1.02f + (rmsDb.coerceAtLeast(0f) / 40f).coerceAtMost(0.06f)
        VoiceState.THINKING -> 1.01f
        else -> 1.0f
    }
    
    val smoothReactiveScale by animateFloatAsState(
        targetValue = targetReactiveScale,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessVeryLow
        ),
        label = "smoothReactiveScale"
    )
    
    val finalScale = breatheScale * scaleFactor * smoothReactiveScale

    val baseThemeColor = if (redAlertMode) {
        Color(0xFFD50000)
    } else if (isFriday) {
        Color(0xFFFF8F00)
    } else {
        Color(0xFF00E5FF)
    }

    val glowColor = if (redAlertMode) {
        Color(0xFFD50000).copy(alpha = 0.35f)
    } else if (isFriday) {
        Color(0xFFFFAB00).copy(alpha = 0.3f)
    } else {
        Color(0xFF00E5FF).copy(alpha = 0.3f)
    }

    // Continent vector outlines
    val americas = remember {
        Path().apply {
            moveTo(-0.4f, -0.5f)
            lineTo(-0.25f, -0.3f)
            lineTo(-0.28f, -0.1f)
            lineTo(-0.15f, 0.2f)
            lineTo(-0.2f, 0.5f)
            lineTo(-0.35f, 0.4f)
            lineTo(-0.38f, 0.1f)
            lineTo(-0.5f, -0.2f)
            close()
        }
    }
    val eurasiaAfrica = remember {
        Path().apply {
            moveTo(0.1f, -0.4f)
            lineTo(0.55f, -0.45f)
            lineTo(0.65f, -0.1f)
            lineTo(0.5f, 0.1f)
            lineTo(0.25f, 0f)
            lineTo(0.35f, 0.45f)
            lineTo(0.15f, 0.5f)
            lineTo(0.1f, 0.2f)
            lineTo(0f, 0.05f)
            close()
        }
    }
    val australia = remember {
        Path().apply {
            moveTo(0.4f, 0.3f)
            lineTo(0.55f, 0.3f)
            lineTo(0.5f, 0.45f)
            lineTo(0.35f, 0.4f)
            close()
        }
    }

    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2, size.height / 2)
        val w = size.width
        val h = size.height
        val globeRadius = (w.coerceAtMost(h) / 3.2f) * finalScale
        
        // Translate entire core canvas organically for premium floating feel
        drawTranslate(left = floatX.dp.toPx(), top = floatY.dp.toPx()) {
            
            // Halo Backing Glow
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(glowColor.copy(alpha = 0.35f), glowColor.copy(alpha = 0.08f), Color.Transparent),
                    center = center,
                    radius = globeRadius * 1.8f
                ),
                radius = globeRadius * 1.8f,
                center = center
            )
            
            // Rotating Ticks Outer Ring 1
            rotate(degrees = rotationAngle, pivot = center) {
                drawCircle(
                    color = baseThemeColor.copy(alpha = 0.12f),
                    radius = globeRadius * 1.45f,
                    center = center,
                    style = Stroke(width = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 18f), 0f))
                )
                
                // Major compass ticks (8 ticks)
                for (i in 0..7) {
                    val angle = i * 45 * Math.PI / 180
                    val x1 = center.x + globeRadius * 1.35f * Math.cos(angle).toFloat()
                    val y1 = center.y + globeRadius * 1.35f * Math.sin(angle).toFloat()
                    val x2 = center.x + globeRadius * 1.48f * Math.cos(angle).toFloat()
                    val y2 = center.y + globeRadius * 1.48f * Math.sin(angle).toFloat()
                    drawLine(baseThemeColor.copy(alpha = 0.5f), Offset(x1, y1), Offset(x2, y2), strokeWidth = 1.5.dp.toPx())
                }
            }

            // Rotating dashes Outer Ring 2
            rotate(degrees = innerRotationAngle, pivot = center) {
                drawCircle(
                    color = baseThemeColor.copy(alpha = 0.22f),
                    radius = globeRadius * 1.25f,
                    center = center,
                    style = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 36f), 0f))
                )
                
                // Orbiting Node Dot
                val dotAngle = 60 * Math.PI / 180
                val dotX = center.x + globeRadius * 1.25f * Math.cos(dotAngle).toFloat()
                val dotY = center.y + globeRadius * 1.25f * Math.sin(dotAngle).toFloat()
                drawCircle(baseThemeColor, 4.dp.toPx(), Offset(dotX, dotY))
            }

            // Draw Globe Latitude Lines (Fitted Ellipses with mesh nodes)
            for (i in -3..3) {
                val ratio = i / 4.0f
                val latRadiusH = globeRadius * Math.sqrt(1.0 - ratio * ratio).toFloat()
                val yOffset = globeRadius * ratio
                
                drawOval(
                    color = baseThemeColor.copy(alpha = 0.15f),
                    topLeft = Offset(center.x - latRadiusH, center.y + yOffset - (latRadiusH * 0.12f)),
                    size = Size(latRadiusH * 2f, latRadiusH * 0.24f),
                    style = Stroke(width = 0.8.dp.toPx())
                )
                
                // Draw glowing node intersections
                drawCircle(baseThemeColor.copy(alpha = 0.45f), 1.5.dp.toPx(), Offset(center.x - latRadiusH, center.y + yOffset))
                drawCircle(baseThemeColor.copy(alpha = 0.45f), 1.5.dp.toPx(), Offset(center.x + latRadiusH, center.y + yOffset))
            }
            
            // Draw Globe Longitude Lines
            rotate(degrees = pitchAngle, pivot = center) {
                for (i in 0..3) {
                    val angle = i * 45f
                    rotate(degrees = angle, pivot = center) {
                        drawOval(
                            color = baseThemeColor.copy(alpha = 0.15f),
                            topLeft = Offset(center.x - globeRadius, center.y - (globeRadius * 0.15f)),
                            size = Size(globeRadius * 2f, globeRadius * 0.3f),
                            style = Stroke(width = 0.8.dp.toPx())
                        )
                    }
                }
            }

            // Styled continent landmass outlines (Earth Hologram look)
            val landAlpha = if (state == VoiceState.SPEAKING) 0.3f else 0.18f
            drawTranslate(left = center.x, top = center.y) {
                drawScale(scale = globeRadius, pivot = Offset.Zero) {
                    rotate(degrees = pitchAngle * 1.5f, pivot = Offset.Zero) {
                        drawPath(americas, baseThemeColor.copy(alpha = landAlpha))
                        drawPath(eurasiaAfrica, baseThemeColor.copy(alpha = landAlpha))
                        drawPath(australia, baseThemeColor.copy(alpha = landAlpha))
                    }
                }
            }

            // Inner Core Sphere
            drawCircle(
                color = baseThemeColor.copy(alpha = 0.35f),
                radius = globeRadius,
                center = center,
                style = Stroke(width = 1.5.dp.toPx())
            )

            // Draw organic drifting particles
            particles.forEach { p ->
                val pAngleRad = Math.toRadians(p.angle.toDouble())
                val px = center.x + globeRadius * p.distance * Math.cos(pAngleRad).toFloat()
                val py = center.y + globeRadius * p.distance * Math.sin(pAngleRad).toFloat()
                
                drawCircle(
                    color = baseThemeColor.copy(alpha = p.alpha * (if (state == VoiceState.LISTENING) 1.5f else 1.0f).coerceAtMost(1f)),
                    radius = p.size.dp.toPx(),
                    center = Offset(px, py)
                )
            }

            // Main Horizontal Axis Line
            drawLine(
                color = baseThemeColor.copy(alpha = 0.7f),
                start = Offset(center.x - globeRadius * 1.4f, center.y),
                end = Offset(center.x + globeRadius * 1.4f, center.y),
                strokeWidth = 1.2.dp.toPx()
            )

            // --- STATE-SPECIFIC ENERGY WAVES (Premium Fluid Waveforms) ---
            if (state == VoiceState.LISTENING) {
                // Listening State: Siri-like organic concentric wavy rings flowing around the core
                val waveCount = 3
                val baseWaveAmp = (globeRadius * 0.06f) * (1f + (rmsDb.coerceAtLeast(0f) / 18f))
                
                for (layer in 0 until waveCount) {
                    val path = Path()
                    val phase = phaseShift * (1.3f - layer * 0.25f) + (layer * 1.6f)
                    val freq = 4 + layer
                    val amp = baseWaveAmp * (1.0f - layer * 0.28f)
                    
                    for (deg in 0..360 step 4) {
                        val rad = Math.toRadians(deg.toDouble())
                        val waveRadius = globeRadius + Math.sin(deg * freq * Math.PI / 180 + phase).toFloat() * amp
                        val wx = center.x + waveRadius * Math.cos(rad).toFloat()
                        val wy = center.y + waveRadius * Math.sin(rad).toFloat()
                        
                        if (deg == 0) path.moveTo(wx, wy) else path.lineTo(wx, wy)
                    }
                    path.close()
                    drawPath(
                        path = path,
                        color = baseThemeColor.copy(alpha = 0.6f / (layer + 1.2f)),
                        style = Stroke(width = (2.2f - layer * 0.6f).dp.toPx())
                    )
                }
            } else if (state == VoiceState.SPEAKING) {
                // Speaking State: Organic flowing horizontal waveforms traveling *through* the globe core
                val pointsCount = 100
                val wavePath = Path()
                val baseWaveHeight = (h * 0.05f) * (1f + (rmsDb.coerceAtLeast(0f) / 16f))
                
                for (layer in 0..2) {
                    val opacity = when (layer) {
                        0 -> 0.8f
                        1 -> 0.45f
                        else -> 0.18f
                    }
                    val phaseOffset = layer * 1.5f
                    val freqMultiplier = when (layer) {
                        0 -> 3.5f
                        1 -> 5.0f
                        else -> 2.0f
                    }
                    val amp = baseWaveHeight * when (layer) {
                        0 -> 1.0f
                        1 -> 0.6f
                        else -> 0.3f
                    }
                    
                    wavePath.reset()
                    for (i in 0..pointsCount) {
                        val x = center.x - globeRadius * 1.3f + (globeRadius * 2.6f / pointsCount) * i
                        val distFromCenter = Math.abs(x - center.x)
                        // Gaussian-like envelope to taper wave heights smoothly towards the left/right boundaries
                        val envelope = Math.exp(-5.0 * (distFromCenter * distFromCenter) / (globeRadius * globeRadius)).toFloat()
                        val waveAngle = (i.toFloat() / pointsCount) * 2 * Math.PI.toFloat() * freqMultiplier + phaseShift + phaseOffset
                        val y = center.y + Math.sin(waveAngle.toDouble()).toFloat() * amp * envelope
                        
                        if (i == 0) {
                            wavePath.moveTo(x, y)
                        } else {
                            wavePath.lineTo(x, y)
                        }
                    }
                    drawPath(
                        path = wavePath,
                        color = baseThemeColor.copy(alpha = opacity),
                        style = Stroke(width = (2.2f - layer * 0.6f).dp.toPx())
                    )
                }
            }
        }
    }
}

// Data class representing individual drifting energy particles
private class HolographicParticle(
    var angle: Float,
    var distance: Float,
    val speed: Float,
    val size: Float,
    val alpha: Float
)

// ==========================================
// 4. Voice Status Card
// ==========================================
@Composable
fun VoiceStatusCard(voiceState: VoiceState, themeColor: Color, isFriday: Boolean) {
    val isAnimating = voiceState == VoiceState.LISTENING || voiceState == VoiceState.SPEAKING || voiceState == VoiceState.CONVERSATION_MODE

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, themeColor.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
            .background(Color(0xFF0C1322).copy(alpha = 0.5f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Futuristic radar grid indicator
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .border(1.dp, themeColor.copy(alpha = 0.3f), CircleShape)
                    .padding(2.dp),
                contentAlignment = Alignment.Center
            ) {
                // Spinning sweep
                val sweepAngle by rememberInfiniteTransition(label = "radar").animateFloat(
                    initialValue = 0f,
                    targetValue = 360f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(2000, easing = LinearEasing),
                        repeatMode = RepeatMode.Restart
                    ),
                    label = "radarSpin"
                )
                
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawCircle(color = themeColor.copy(alpha = 0.05f))
                    drawLine(
                        color = themeColor.copy(alpha = 0.15f),
                        start = Offset(0f, size.height/2),
                        end = Offset(size.width, size.height/2),
                        strokeWidth = 1f
                    )
                    drawLine(
                        color = themeColor.copy(alpha = 0.15f),
                        start = Offset(size.width/2, 0f),
                        end = Offset(size.width/2, size.height),
                        strokeWidth = 1f
                    )
                    
                    if (isAnimating) {
                        val r = size.width / 2
                        val angleRad = Math.toRadians(sweepAngle.toDouble()).toFloat()
                        val x = r + r * Math.cos(angleRad.toDouble()).toFloat()
                        val y = r + r * Math.sin(angleRad.toDouble()).toFloat()
                        drawLine(
                            color = themeColor,
                            start = Offset(size.width/2, size.height/2),
                            end = Offset(x, y),
                            strokeWidth = 2f
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column {
                Crossfade(
                    targetState = voiceState,
                    animationSpec = tween(400),
                    label = "StatusTextTransition"
                ) { targetState ->
                    val stateText = when (targetState) {
                        VoiceState.IDLE -> "READY..."
                        VoiceState.STANDBY -> "STANDBY..."
                        VoiceState.LISTENING -> "LISTENING..."
                        VoiceState.THINKING -> "THINKING..."
                        VoiceState.SPEAKING -> "SPEAKING..."
                        VoiceState.CONVERSATION_MODE -> "ACTIVE..."
                        VoiceState.SLEEPING -> "STANDBY..."
                        VoiceState.ERROR -> "RECONNECTING..."
                    }
                    
                    val stateDesc = when (targetState) {
                        VoiceState.IDLE -> if (isFriday) "Standing by, boss." else "Ready to assist, sir."
                        VoiceState.STANDBY -> if (isFriday) "Waiting for wake word, boss." else "Standing by for wake word, sir."
                        VoiceState.LISTENING -> if (isFriday) "I'm listening, boss." else "I'm listening, sir."
                        VoiceState.THINKING -> "Analyzing neural nodes..."
                        VoiceState.SPEAKING -> if (isFriday) "Speaking, boss." else "Speaking, sir."
                        VoiceState.CONVERSATION_MODE -> if (isFriday) "Conversing, boss. Ready for command." else "Conversing, sir. Command stream open."
                        VoiceState.SLEEPING -> if (isFriday) "Sleeping, boss." else "Standby sleep mode, sir."
                        VoiceState.ERROR -> "Recalibrating voice module..."
                    }

                    Column {
                        Text(
                            text = stateText,
                            color = themeColor,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = 1.sp
                        )
                        Text(
                            text = stateDesc,
                            color = Color.White.copy(alpha = 0.8f),
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
        
        // Equalizer animation
        AnimatedEqualizer(tint = themeColor, isAnimating = isAnimating)
    }
}

@Composable
fun SectionHeader(title: String, themeColor: Color, modifier: Modifier = Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp)
    ) {
        HorizontalDivider(color = themeColor.copy(alpha = 0.25f), thickness = 1.dp, modifier = Modifier.width(16.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = title,
            color = themeColor,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 10.sp,
            letterSpacing = 1.5.sp
        )
        Spacer(modifier = Modifier.width(6.dp))
        HorizontalDivider(color = themeColor.copy(alpha = 0.25f), thickness = 1.dp, modifier = Modifier.weight(1f))
    }
}

// ==========================================
// 5. Conversation Cards Section
// ==========================================
@Composable
fun ThinkingIndicatorCard(themeColor: Color) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.Start
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF152238).copy(alpha = 0.6f))
                .border(1.dp, themeColor.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "ANALYZING NEURAL CHANNELS",
                    color = themeColor.copy(alpha = 0.7f),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold
                )
                
                val infiniteTransition = rememberInfiniteTransition(label = "dots")
                
                val dot1Alpha by infiniteTransition.animateFloat(
                    initialValue = 0.2f, targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(600, delayMillis = 0), RepeatMode.Reverse),
                    label = "d1"
                )
                val dot2Alpha by infiniteTransition.animateFloat(
                    initialValue = 0.2f, targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(600, delayMillis = 200), RepeatMode.Reverse),
                    label = "d2"
                )
                val dot3Alpha by infiniteTransition.animateFloat(
                    initialValue = 0.2f, targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(600, delayMillis = 400), RepeatMode.Reverse),
                    label = "d3"
                )
                
                Box(modifier = Modifier.size(4.dp).clip(CircleShape).background(themeColor.copy(alpha = dot1Alpha)))
                Box(modifier = Modifier.size(4.dp).clip(CircleShape).background(themeColor.copy(alpha = dot2Alpha)))
                Box(modifier = Modifier.size(4.dp).clip(CircleShape).background(themeColor.copy(alpha = dot3Alpha)))
            }
        }
    }
}

@Composable
fun ConversationSection(
    chatMessages: List<JarvisAgent.ChatMessage>,
    themeColor: Color,
    secColor: Color,
    voiceManager: VoiceManager,
    voiceState: VoiceState,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(title = "CONVERSATION", themeColor = themeColor, modifier = Modifier.padding(bottom = 4.dp))
        
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .border(1.dp, themeColor.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
                .background(Color(0xFF0C1322).copy(alpha = 0.5f))
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            val listState = rememberLazyListState()
            val isThinking = voiceState == VoiceState.THINKING

            LaunchedEffect(chatMessages.size, isThinking) {
                val totalItems = chatMessages.size + (if (isThinking) 1 else 0)
                if (totalItems > 0) {
                    listState.animateScrollToItem(totalItems - 1)
                }
            }

            if (chatMessages.isEmpty() && !isThinking) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No active speech packets, sir.",
                        color = themeColor.copy(alpha = 0.3f),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize()
                ) {
                    itemsIndexed(chatMessages) { index, message ->
                        ChatMessageCard(
                            message = message,
                            themeColor = themeColor,
                            secColor = secColor,
                            voiceManager = voiceManager
                        )
                        if (index < chatMessages.lastIndex || isThinking) {
                            HorizontalDivider(
                                color = themeColor.copy(alpha = 0.15f),
                                thickness = 1.dp,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        }
                    }
                    if (isThinking) {
                        item {
                            ThinkingIndicatorCard(themeColor = themeColor)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ChatMessageCard(
    message: JarvisAgent.ChatMessage,
    themeColor: Color,
    secColor: Color,
    voiceManager: VoiceManager
) {
    val isUser = message.role == "user"

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top
    ) {
        // Avatar icon
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(if (isUser) secColor.copy(alpha = 0.12f) else themeColor.copy(alpha = 0.12f))
                .border(1.5.dp, if (isUser) secColor.copy(alpha = 0.4f) else themeColor.copy(alpha = 0.4f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (isUser) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    drawCircle(secColor, w * 0.18f, Offset(w / 2, h * 0.35f))
                    drawArc(
                        color = secColor,
                        startAngle = 180f,
                        sweepAngle = 180f,
                        useCenter = false,
                        topLeft = Offset(w * 0.25f, h * 0.6f),
                        size = Size(w * 0.5f, h * 0.45f),
                        style = Stroke(1.5f.dp.toPx())
                    )
                }
            } else {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    drawCircle(themeColor, w * 0.4f, Offset(w / 2, h / 2), style = Stroke(1.dp.toPx()))
                    drawCircle(themeColor, w * 0.25f, Offset(w / 2, h / 2), style = Stroke(0.8f.dp.toPx()))
                    drawCircle(themeColor, w * 0.1f, Offset(w / 2, h / 2))
                    drawLine(themeColor.copy(alpha = 0.6f), Offset(w * 0.2f, h / 2), Offset(w * 0.8f, h / 2), strokeWidth = 0.8f.dp.toPx())
                    drawLine(themeColor.copy(alpha = 0.6f), Offset(w / 2, h * 0.2f), Offset(w / 2, h * 0.8f), strokeWidth = 0.8f.dp.toPx())
                }
            }
        }
        
        Spacer(modifier = Modifier.width(14.dp))
        
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isUser) "You" else if (themeColor == Color(0xFFFF8F00)) "F.R.I.D.A.Y." else "J.A.R.V.I.S.",
                    color = if (isUser) secColor else themeColor,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                
                val timeStr = remember { SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date()) }
                Text(
                    text = timeStr,
                    color = Color.White.copy(alpha = 0.4f),
                    fontSize = 8.5.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = message.text,
                color = Color.White.copy(alpha = 0.9f),
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontFamily = FontFamily.Monospace
            )
        }
        

    }
}


// ==========================================
// 7. Voice Control Button
// ==========================================
@Composable
fun VoiceControlButton(
    voiceState: VoiceState,
    voiceManager: VoiceManager,
    themeColor: Color,
    voiceRms: Float,
    permissionsGranted: Boolean,
    onTriggerPermission: () -> Unit
) {
    val infiniteTransition = rememberInfiniteTransition(label = "mic")
    val isListening = voiceState == VoiceState.LISTENING
    val isSpeaking = voiceState == VoiceState.SPEAKING
    
    val rmsScale = 1.0f + (voiceRms.coerceAtLeast(0f) / 18f)
    val outerPulseScale by infiniteTransition.animateFloat(
        initialValue = 0.9f,
        targetValue = 1.3f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "outerPulse"
    )

    val phaseShift by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 2 * Math.PI.toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(1000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "micPhase"
    )

    val finalPulseScale = if (isListening) outerPulseScale * rmsScale else 1.0f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(90.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        // Left Wave (Fades out to the left)
        Canvas(modifier = Modifier.weight(1f).height(24.dp)) {
            val hCenter = size.height / 2
            val wavePath = Path()
            val points = 50
            
            val isWaveActive = isListening || isSpeaking
            val amp = if (isWaveActive) {
                (10.dp.toPx() * (voiceRms.coerceAtLeast(0f) / 15f)).coerceAtLeast(3.dp.toPx())
            } else {
                0f
            }
            
            wavePath.moveTo(0f, hCenter)
            for (i in 0..points) {
                val x = (size.width / points) * i
                val envelope = x / size.width // 0 at left, 1 at right
                val freq = if (isWaveActive) 3 else 0
                val angle = (i.toFloat() / points) * 2 * Math.PI * freq - phaseShift
                val y = hCenter + Math.sin(angle).toFloat() * amp * envelope
                wavePath.lineTo(x, y)
            }
            
            drawPath(
                path = wavePath,
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, themeColor)
                ),
                style = Stroke(width = 1.5f.dp.toPx())
            )
        }
        
        Box(
            modifier = Modifier.size(76.dp),
            contentAlignment = Alignment.Center
        ) {
            if (isListening) {
                Box(
                    modifier = Modifier
                        .size(76.dp)
                        .scale(finalPulseScale)
                        .border(1.5.dp, themeColor.copy(alpha = 0.25f), CircleShape)
                )
                Box(
                    modifier = Modifier
                        .size(76.dp)
                        .scale(finalPulseScale * 1.15f)
                        .border(1.5.dp, themeColor.copy(alpha = 0.1f), CircleShape)
                )
            }
            
            Box(
                modifier = Modifier
                    .size(60.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(themeColor.copy(alpha = 0.35f), themeColor.copy(alpha = 0.05f))
                        )
                    )
                    .border(2.dp, themeColor, CircleShape)
                    .clickable {
                        if (!permissionsGranted) {
                            onTriggerPermission()
                        } else {
                            voiceManager.toggleMicrophone()
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(24.dp)) {
                    val w = size.width
                    val h = size.height
                    val stroke = 2.dp.toPx()
                    
                    drawRoundRect(
                        color = themeColor,
                        topLeft = Offset(w * 0.35f, h * 0.15f),
                        size = Size(w * 0.3f, h * 0.45f),
                        cornerRadius = CornerRadius(w * 0.15f, w * 0.15f),
                        style = Stroke(stroke)
                    )
                    drawArc(
                        color = themeColor,
                        startAngle = 0f,
                        sweepAngle = 180f,
                        useCenter = false,
                        topLeft = Offset(w * 0.2f, h * 0.3f),
                        size = Size(w * 0.6f, h * 0.45f),
                        style = Stroke(stroke)
                    )
                    drawLine(themeColor, Offset(w * 0.5f, h * 0.75f), Offset(w * 0.5f, h * 0.95f), strokeWidth = stroke)
                    drawLine(themeColor, Offset(w * 0.35f, h * 0.95f), Offset(w * 0.65f, h * 0.95f), strokeWidth = stroke)
                }
            }
        }

        // Right Wave (Fades out to the right)
        Canvas(modifier = Modifier.weight(1f).height(24.dp)) {
            val hCenter = size.height / 2
            val wavePath = Path()
            val points = 50
            
            val isWaveActive = isListening || isSpeaking
            val amp = if (isWaveActive) {
                (10.dp.toPx() * (voiceRms.coerceAtLeast(0f) / 15f)).coerceAtLeast(3.dp.toPx())
            } else {
                0f
            }
            
            wavePath.moveTo(0f, hCenter)
            for (i in 0..points) {
                val x = (size.width / points) * i
                val envelope = (size.width - x) / size.width // 1 at left, 0 at right
                val freq = if (isWaveActive) 3 else 0
                val angle = (i.toFloat() / points) * 2 * Math.PI * freq - phaseShift
                val y = hCenter + Math.sin(angle).toFloat() * amp * envelope
                wavePath.lineTo(x, y)
            }
            
            drawPath(
                path = wavePath,
                brush = Brush.horizontalGradient(
                    colors = listOf(themeColor, Color.Transparent)
                ),
                style = Stroke(width = 1.5f.dp.toPx())
            )
        }
    }
}

// ==========================================
// 8. Bottom Glassmorphism Navigation Bar
// ==========================================
@Composable
fun BottomNavigationBar(selectedTab: String, onTabSelected: (String) -> Unit, themeColor: Color) {
    val tabs = listOf("VOICE")
    
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .border(1.dp, themeColor.copy(alpha = 0.2f), RoundedCornerShape(18.dp))
            .background(Color(0xFF0C1322).copy(alpha = 0.85f))
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        tabs.forEach { tab ->
            val isSelected = selectedTab == tab
            val labelColor = if (isSelected) themeColor else Color.White.copy(alpha = 0.5f)
            
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onTabSelected(tab) }
                    .padding(horizontal = 24.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    TabMicroIcon(tabType = tab, tint = labelColor, isSelected = isSelected)
                    
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = tab,
                        color = labelColor,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 9.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        letterSpacing = 0.5.sp
                    )
                }
            }
        }
    }
}

@Composable
fun TabMicroIcon(tabType: String, tint: Color, isSelected: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(16.dp)) {
        val w = size.width
        val h = size.height
        val stroke = 1.5.dp.toPx()
        when (tabType) {
            "VOICE" -> {
                drawCircle(tint, w * 0.2f, Offset(w / 2, h * 0.4f), style = Stroke(stroke))
                drawArc(tint, 0f, 180f, false, Offset(w * 0.2f, h * 0.45f), Size(w * 0.6f, h * 0.4f), style = Stroke(stroke))
                drawLine(tint, Offset(w / 2, h * 0.85f), Offset(w / 2, h), strokeWidth = stroke)
            }
            "HISTORY" -> {
                drawCircle(tint, w / 2, Offset(w / 2, h / 2), style = Stroke(stroke))
                drawLine(tint, Offset(w / 2, h / 2), Offset(w / 2, h * 0.25f), strokeWidth = stroke)
                drawLine(tint, Offset(w / 2, h / 2), Offset(w * 0.7f, h / 2), strokeWidth = stroke)
            }
            "ACTIONS" -> {
                val path = Path().apply {
                    moveTo(w * 0.6f, 0f)
                    lineTo(w * 0.15f, h * 0.55f)
                    lineTo(w * 0.45f, h * 0.55f)
                    lineTo(w * 0.35f, h)
                    lineTo(w * 0.85f, h * 0.45f)
                    lineTo(w * 0.55f, h * 0.45f)
                    close()
                }
                drawPath(path, tint, style = Stroke(stroke))
            }
            "SETTINGS" -> {
                drawCircle(tint, w * 0.22f, Offset(w / 2, h / 2), style = Stroke(stroke))
                for (i in 0..5) {
                    val angle = i * 60 * Math.PI / 180
                    val x = w / 2 + w * 0.35f * Math.cos(angle).toFloat()
                    val y = h / 2 + h * 0.35f * Math.sin(angle).toFloat()
                    drawCircle(tint, 1.5.dp.toPx(), Offset(x, y))
                }
            }
        }
    }
}

// ==========================================
// Custom Avatar segment drawers
// ==========================================
@Composable
fun AssistantAvatar(activeAssistant: JarvisAgent.AssistantMode, redAlertMode: Boolean, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(36.dp)) {
        val w = size.width
        val h = size.height
        val center = Offset(w / 2, h / 2)
        val radius = w / 2
        
        if (redAlertMode) {
            val stroke = 2.dp.toPx()
            val path = Path().apply {
                moveTo(w * 0.5f, h * 0.1f)
                lineTo(w * 0.9f, h * 0.85f)
                lineTo(w * 0.1f, h * 0.85f)
                close()
            }
            drawPath(path, tint, style = Stroke(stroke))
            drawRect(tint, Offset(w * 0.45f, h * 0.35f), Size(w * 0.1f, h * 0.28f))
            drawCircle(tint, w * 0.05f, Offset(w * 0.5f, h * 0.72f))
        } else if (activeAssistant == JarvisAgent.AssistantMode.JARVIS) {
            val stroke = 1.2f.dp.toPx()
            // Outer HUD circles
            drawCircle(tint, radius * 0.95f, center, style = Stroke(stroke))
            drawCircle(tint, radius * 0.82f, center, style = Stroke(stroke * 0.7f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 8f), 0f)))
            drawCircle(tint, radius * 0.7f, center, style = Stroke(stroke))
            
            // J.A.R.V.I.S. Skull / Cyber helmet path
            val helmetPath = Path().apply {
                moveTo(w * 0.5f, h * 0.25f)
                // Crown left
                cubicTo(w * 0.32f, h * 0.25f, w * 0.28f, h * 0.38f, w * 0.28f, h * 0.5f)
                // Cheekbone
                lineTo(w * 0.33f, h * 0.62f)
                // Jaw line
                lineTo(w * 0.38f, h * 0.72f)
                // Chin
                lineTo(w * 0.62f, h * 0.72f)
                // Jaw line right
                lineTo(w * 0.67f, h * 0.62f)
                // Cheekbone right
                lineTo(w * 0.72f, h * 0.5f)
                // Crown right
                cubicTo(w * 0.72f, h * 0.38f, w * 0.68f, h * 0.25f, w * 0.5f, h * 0.25f)
                close()
            }
            drawPath(helmetPath, tint.copy(alpha = 0.2f))
            drawPath(helmetPath, tint, style = Stroke(1.2f.dp.toPx()))
            
            // Eyes
            val leftEye = Path().apply {
                moveTo(w * 0.36f, h * 0.46f)
                lineTo(w * 0.46f, h * 0.49f)
                lineTo(w * 0.44f, h * 0.52f)
                lineTo(w * 0.35f, h * 0.49f)
                close()
            }
            val rightEye = Path().apply {
                moveTo(w * 0.64f, h * 0.46f)
                lineTo(w * 0.54f, h * 0.49f)
                lineTo(w * 0.56f, h * 0.52f)
                lineTo(w * 0.65f, h * 0.49f)
                close()
            }
            drawPath(leftEye, tint)
            drawPath(rightEye, tint)
            
            // Grille/Teeth slits on chin
            drawLine(tint, Offset(w * 0.46f, h * 0.66f), Offset(w * 0.46f, h * 0.7f), strokeWidth = 1.dp.toPx())
            drawLine(tint, Offset(w * 0.50f, h * 0.65f), Offset(w * 0.50f, h * 0.71f), strokeWidth = 1.dp.toPx())
            drawLine(tint, Offset(w * 0.54f, h * 0.66f), Offset(w * 0.54f, h * 0.7f), strokeWidth = 1.dp.toPx())
            
            // Center crest line
            drawLine(tint.copy(alpha = 0.5f), Offset(w * 0.5f, h * 0.25f), Offset(w * 0.5f, h * 0.4f), strokeWidth = 0.8f.dp.toPx())
        } else {
            val stroke = 1.2f.dp.toPx()
            // Outer circular HUD
            drawCircle(tint, radius * 0.95f, center, style = Stroke(stroke))
            // Outer hexagon ring
            val hexOuterPath = Path().apply {
                for (i in 0..5) {
                    val angle = i * 60 * Math.PI / 180
                    val x = center.x + radius * 0.82f * Math.cos(angle).toFloat()
                    val y = center.y + radius * 0.82f * Math.sin(angle).toFloat()
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
                close()
            }
            drawPath(hexOuterPath, tint, style = Stroke(stroke * 0.7f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)))
            drawCircle(tint, radius * 0.72f, center, style = Stroke(stroke))

            // F.R.I.D.A.Y. Female face profile path
            val femaleMaskPath = Path().apply {
                moveTo(w * 0.5f, h * 0.22f)
                // Left head
                cubicTo(w * 0.32f, h * 0.22f, w * 0.26f, h * 0.36f, w * 0.26f, h * 0.5f)
                // Left cheek sleek curve
                cubicTo(w * 0.26f, h * 0.62f, w * 0.36f, h * 0.74f, w * 0.42f, h * 0.82f)
                // Chin
                lineTo(w * 0.5f, h * 0.86f)
                lineTo(w * 0.58f, h * 0.82f)
                // Right cheek sleek curve
                cubicTo(w * 0.64f, h * 0.74f, w * 0.74f, h * 0.62f, w * 0.74f, h * 0.5f)
                // Right head
                cubicTo(w * 0.74f, h * 0.36f, w * 0.68f, h * 0.22f, w * 0.5f, h * 0.22f)
                close()
            }
            drawPath(femaleMaskPath, tint.copy(alpha = 0.2f))
            drawPath(femaleMaskPath, tint, style = Stroke(1.2f.dp.toPx()))

            // Sleek narrow eyes
            val leftEyeFem = Path().apply {
                moveTo(w * 0.36f, h * 0.46f)
                lineTo(w * 0.46f, h * 0.48f)
                lineTo(w * 0.44f, h * 0.51f)
                lineTo(w * 0.35f, h * 0.48f)
                close()
            }
            val rightEyeFem = Path().apply {
                moveTo(w * 0.64f, h * 0.46f)
                lineTo(w * 0.54f, h * 0.49f)
                lineTo(w * 0.56f, h * 0.51f)
                lineTo(w * 0.65f, h * 0.48f)
                close()
            }
            drawPath(leftEyeFem, tint)
            drawPath(rightEyeFem, tint)
            
            // Forehead crest line
            drawLine(tint, Offset(w * 0.5f, h * 0.22f), Offset(w * 0.5f, h * 0.38f), strokeWidth = 1.dp.toPx())
            // Cheek accent lines
            drawLine(tint.copy(alpha = 0.7f), Offset(w * 0.32f, h * 0.58f), Offset(w * 0.42f, h * 0.66f), strokeWidth = 0.8f.dp.toPx())
            drawLine(tint.copy(alpha = 0.7f), Offset(w * 0.68f, h * 0.58f), Offset(w * 0.58f, h * 0.66f), strokeWidth = 0.8f.dp.toPx())
        }
    }
}

// ==========================================
// Custom line-art icons for actions
// ==========================================
@Composable
fun QuickActionIcon(actionType: String, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(20.dp)) {
        val w = size.width
        val h = size.height
        val stroke = 1.5f.dp.toPx()
        when (actionType) {
            "Open Apps" -> {
                val s = w * 0.38f
                drawRect(tint, Offset(0f, 0f), Size(s, s), style = Stroke(stroke))
                drawRect(tint, Offset(w - s, 0f), Size(s, s), style = Stroke(stroke))
                drawRect(tint, Offset(0f, h - s), Size(s, s), style = Stroke(stroke))
                drawRect(tint, Offset(w - s, h - s), Size(s, s), style = Stroke(stroke))
            }
            "Call Contact" -> {
                val path = Path().apply {
                    moveTo(w * 0.2f, h * 0.2f)
                    lineTo(w * 0.35f, h * 0.2f)
                    lineTo(w * 0.42f, h * 0.4f)
                    lineTo(w * 0.32f, h * 0.48f)
                    quadraticTo(w * 0.42f, h * 0.58f, w * 0.52f, h * 0.68f)
                    lineTo(w * 0.6f, h * 0.58f)
                    lineTo(w * 0.8f, h * 0.65f)
                    lineTo(w * 0.8f, h * 0.8f)
                    quadraticTo(w * 0.5f, h * 0.85f, w * 0.2f, h * 0.5f)
                    quadraticTo(w * 0.15f, h * 0.35f, w * 0.2f, h * 0.2f)
                    close()
                }
                drawPath(path, tint, style = Stroke(stroke))
            }
            "Navigate" -> {
                val path = Path().apply {
                    moveTo(w * 0.1f, h * 0.5f)
                    lineTo(w * 0.9f, h * 0.1f)
                    lineTo(w * 0.5f, h * 0.9f)
                    lineTo(w * 0.42f, h * 0.58f)
                    close()
                }
                drawPath(path, tint, style = Stroke(stroke))
            }
            "Play Music" -> {
                val path = Path().apply {
                    moveTo(w * 0.35f, h * 0.7f)
                    quadraticTo(w * 0.35f, h * 0.85f, w * 0.2f, h * 0.85f)
                    quadraticTo(w * 0.05f, h * 0.85f, w * 0.05f, h * 0.7f)
                    quadraticTo(w * 0.05f, h * 0.55f, w * 0.2f, h * 0.55f)
                    quadraticTo(w * 0.35f, h * 0.55f, w * 0.35f, h * 0.7f)
                    lineTo(w * 0.35f, h * 0.2f)
                    lineTo(w * 0.8f, h * 0.12f)
                    lineTo(w * 0.8f, h * 0.55f)
                    quadraticTo(w * 0.8f, h * 0.7f, w * 0.65f, h * 0.7f)
                    quadraticTo(w * 0.5f, h * 0.7f, w * 0.5f, h * 0.55f)
                    quadraticTo(w * 0.5f, h * 0.4f, w * 0.65f, h * 0.4f)
                    quadraticTo(w * 0.8f, h * 0.4f, w * 0.8f, h * 0.55f)
                    moveTo(w * 0.35f, h * 0.25f)
                    lineTo(w * 0.8f, h * 0.17f)
                }
                drawPath(path, tint, style = Stroke(stroke))
            }
            "Send Message" -> {
                drawRoundRect(tint, Offset(0f, h * 0.05f), Size(w, h * 0.75f), CornerRadius(3.dp.toPx(), 3.dp.toPx()), style = Stroke(stroke))
                val tail = Path().apply {
                    moveTo(w * 0.25f, h * 0.8f)
                    lineTo(w * 0.18f, h * 0.98f)
                    lineTo(w * 0.4f, h * 0.8f)
                }
                drawPath(tail, tint, style = Stroke(stroke))
                drawCircle(tint, 1.5f, Offset(w * 0.28f, h * 0.42f))
                drawCircle(tint, 1.5f, Offset(w * 0.5f, h * 0.42f))
                drawCircle(tint, 1.5f, Offset(w * 0.72f, h * 0.42f))
            }
            "Set Alarm" -> {
                drawCircle(tint, w * 0.36f, Offset(w * 0.5f, h * 0.55f), style = Stroke(stroke))
                drawLine(tint, Offset(w * 0.25f, h * 0.88f), Offset(w * 0.15f, h * 0.98f), strokeWidth = stroke)
                drawLine(tint, Offset(w * 0.75f, h * 0.88f), Offset(w * 0.85f, h * 0.98f), strokeWidth = stroke)
                drawArc(tint, 210f, 120f, false, Offset(w * 0.12f, h * 0.12f), Size(w * 0.28f, h * 0.28f), style = Stroke(stroke))
                drawArc(tint, 210f, 120f, false, Offset(w * 0.6f, h * 0.12f), Size(w * 0.28f, h * 0.28f), style = Stroke(stroke))
                drawLine(tint, Offset(w * 0.5f, h * 0.55f), Offset(w * 0.5f, h * 0.35f), strokeWidth = stroke)
                drawLine(tint, Offset(w * 0.5f, h * 0.55f), Offset(w * 0.68f, h * 0.55f), strokeWidth = stroke)
            }
            "Take Notes" -> {
                drawRoundRect(tint, Offset(w * 0.18f, h * 0.18f), Size(w * 0.64f, h * 0.78f), CornerRadius(3.dp.toPx(), 3.dp.toPx()), style = Stroke(stroke))
                drawRect(tint, Offset(w * 0.36f, h * 0.06f), Size(w * 0.28f, h * 0.12f), style = Stroke(stroke))
                drawLine(tint, Offset(w * 0.3f, h * 0.42f), Offset(w * 0.7f, h * 0.42f), strokeWidth = stroke)
                drawLine(tint, Offset(w * 0.3f, h * 0.62f), Offset(w * 0.7f, h * 0.62f), strokeWidth = stroke)
                drawLine(tint, Offset(w * 0.3f, h * 0.82f), Offset(w * 0.7f, h * 0.82f), strokeWidth = stroke)
            }
            "Search Web" -> {
                val radius = w * 0.28f
                drawCircle(tint, radius, Offset(w * 0.38f, h * 0.38f), style = Stroke(stroke))
                drawLine(tint, Offset(w * 0.38f + radius * 0.7f, h * 0.38f + radius * 0.7f), Offset(w * 0.88f, h * 0.88f), strokeWidth = stroke * 1.5f)
            }
            else -> {
                drawCircle(tint, w * 0.4f, Offset(w * 0.5f, h * 0.5f), style = Stroke(stroke))
            }
        }
    }
}

@Composable
fun RedAlertHeader(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(30.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Canvas(modifier = Modifier.weight(1f).height(16.dp)) {
            val hCenter = size.height / 2
            drawLine(Color(0xFFD50000), Offset(0f, hCenter), Offset(size.width - 8.dp.toPx(), hCenter), strokeWidth = 1.5f.dp.toPx())
            drawLine(Color(0xFFD50000), Offset(size.width - 8.dp.toPx(), hCenter), Offset(size.width, hCenter + 8.dp.toPx()), strokeWidth = 1.5f.dp.toPx())
        }
        Box(
            modifier = Modifier
                .border(1.5.dp, Color(0xFFD50000), RoundedCornerShape(bottomStart = 8.dp, bottomEnd = 8.dp))
                .background(Color(0xFF0C0708))
                .padding(horizontal = 24.dp, vertical = 4.dp)
        ) {
            Text(
                text = "RED ALERT MODE",
                color = Color(0xFFD50000),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 1.5.sp
            )
        }
        Canvas(modifier = Modifier.weight(1f).height(16.dp)) {
            val hCenter = size.height / 2
            drawLine(Color(0xFFD50000), Offset(0f, hCenter + 8.dp.toPx()), Offset(8.dp.toPx(), hCenter), strokeWidth = 1.5f.dp.toPx())
            drawLine(Color(0xFFD50000), Offset(8.dp.toPx(), hCenter), Offset(size.width, hCenter), strokeWidth = 1.5f.dp.toPx())
        }
    }
}

// ==========================================
// Red Alert Full-Screen Dashboard Layout
// ==========================================
@Composable
fun RedAlertDashboard(
    state: VoiceState,
    rmsDb: Float,
    onDisableAlert: () -> Unit,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "red_alert_pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.4f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "red_pulse"
    )

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isLandscape = maxWidth > maxHeight
        
        if (isLandscape) {
            Column(modifier = Modifier.fillMaxSize()) {
                RedAlertHeader(modifier = Modifier.padding(bottom = 8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Column 1: Red Alert info
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .border(1.dp, Color(0xFFD50000).copy(alpha = 0.3f), RoundedCornerShape(12.dp))
                            .background(Color(0xFF0C0708).copy(alpha = 0.6f))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.Center
                    ) {
                        RedAlertWarningHeader(pulseAlpha)
                        Spacer(modifier = Modifier.height(12.dp))
                        RedAlertBullets()
                    }

                    // Column 2: Globe
                    Box(
                        modifier = Modifier
                            .weight(1.2f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.Center
                    ) {
                        HolographicGlobe(
                            state = state,
                            rmsDb = rmsDb,
                            isFriday = false,
                            redAlertMode = true,
                            scaleFactor = 1.1f,
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    // Column 3: System Status progress bars
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .border(1.dp, Color(0xFFD50000).copy(alpha = 0.3f), RoundedCornerShape(12.dp))
                            .background(Color(0xFF0C0708).copy(alpha = 0.6f))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        RedAlertStatusBars()
                        Spacer(modifier = Modifier.height(12.dp))
                        EndAlertButton(onDisableAlert)
                    }
                }
            }
        } else {
            // Portrait layout (vertical stack for clean HUD)
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RedAlertHeader()
                
                // Globe takes the central area
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1.3f),
                    contentAlignment = Alignment.Center
                ) {
                    HolographicGlobe(
                        state = state,
                        rmsDb = rmsDb,
                        isFriday = false,
                        redAlertMode = true,
                        scaleFactor = 1.0f,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // Warning card
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, Color(0xFFD50000).copy(alpha = 0.25f), RoundedCornerShape(10.dp))
                        .background(Color(0xFF0C0708).copy(alpha = 0.6f))
                        .padding(12.dp)
                ) {
                    RedAlertWarningHeader(pulseAlpha)
                    Spacer(modifier = Modifier.height(6.dp))
                    RedAlertBullets()
                }

                // Progress bars & End alert button
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, Color(0xFFD50000).copy(alpha = 0.25f), RoundedCornerShape(10.dp))
                        .background(Color(0xFF0C0708).copy(alpha = 0.6f))
                        .padding(12.dp)
                ) {
                    RedAlertStatusBars()
                    Spacer(modifier = Modifier.height(10.dp))
                    EndAlertButton(onDisableAlert)
                }
            }
        }
    }
}

@Composable
fun RedAlertWarningHeader(pulseAlpha: Float) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(modifier = Modifier.size(24.dp)) {
                val w = size.width
                val h = size.height
                val stroke = 2.dp.toPx()
                val path = Path().apply {
                    moveTo(w * 0.5f, h * 0.08f)
                    lineTo(w * 0.95f, h * 0.9f)
                    lineTo(w * 0.05f, h * 0.9f)
                    close()
                }
                drawPath(path, Color(0xFFD50000).copy(alpha = pulseAlpha), style = Stroke(stroke))
                drawRect(Color(0xFFD50000).copy(alpha = pulseAlpha), Offset(w * 0.46f, h * 0.36f), Size(w * 0.08f, h * 0.28f))
                drawCircle(Color(0xFFD50000).copy(alpha = pulseAlpha), w * 0.04f, Offset(w * 0.5f, h * 0.76f))
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "RED ALERT",
                color = Color(0xFFD50000),
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 1.sp
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "SYSTEM IN EMERGENCY MODE",
            color = Color(0xFFFFD54F),
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
fun RedAlertBullets() {
    val bullets = listOf(
        "All systems on high priority",
        "Security protocols active",
        "Voice interface elevated"
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        bullets.forEach { bullet ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(vertical = 1.dp)
            ) {
                // Circular hollow bullet (outline circle)
                Canvas(modifier = Modifier.size(6.dp)) {
                    drawCircle(Color(0xFFFFD54F), 2.5.dp.toPx(), style = Stroke(1.dp.toPx()))
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = bullet,
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

@Composable
fun RedAlertStatusBars() {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "SYSTEM STATUS",
            color = Color.White.copy(alpha = 0.5f),
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(bottom = 2.dp)
        )
        
        EmergencyBar(label = "CORE SYSTEMS", progress = 1.0f)
        EmergencyBar(label = "SECURITY", progress = 1.0f)
        EmergencyBar(label = "NETWORK", progress = 0.92f)
        EmergencyBar(label = "VOICE MODULE", progress = 1.0f)
    }
}

@Composable
fun EmergencyBar(label: String, progress: Float) {
    Column(modifier = Modifier.padding(vertical = 2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                color = Color.White.copy(alpha = 0.8f),
                fontSize = 8.sp,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = "${(progress * 100).toInt()}%",
                color = Color(0xFFFFD54F),
                fontSize = 8.sp,
                fontFamily = FontFamily.Monospace
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        LinearProgressIndicator(
            progress = { progress },
            color = Color(0xFFD50000),
            trackColor = Color(0xFFD50000).copy(alpha = 0.2f),
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(1.dp))
        )
    }
}

@Composable
fun EndAlertButton(onDisableAlert: () -> Unit) {
    Button(
        onClick = onDisableAlert,
        colors = ButtonDefaults.buttonColors(
            containerColor = Color(0xFFD50000),
            contentColor = Color.White
        ),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(36.dp),
        contentPadding = PaddingValues(0.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            // Shield outline warning icon
            Canvas(modifier = Modifier.size(12.dp)) {
                val w = size.width
                val h = size.height
                val stroke = 1.5.dp.toPx()
                val path = Path().apply {
                    moveTo(w * 0.5f, 0f)
                    quadraticTo(w * 0.85f, h * 0.05f, w * 0.9f, h * 0.25f)
                    quadraticTo(w * 0.9f, h * 0.7f, w * 0.5f, h)
                    quadraticTo(w * 0.1f, h * 0.7f, w * 0.1f, h * 0.25f)
                    quadraticTo(w * 0.15f, h * 0.05f, w * 0.5f, 0f)
                    close()
                }
                drawPath(path, Color.White, style = Stroke(stroke))
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "END ALERT MODE",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp
            )
        }
    }
}

// ==========================================
// Tab Layout Components (Actions & Settings)
// ==========================================
@Composable
fun ActionsControlPanel(
    deviceController: DeviceController,
    voiceManager: VoiceManager,
    themeColor: Color,
    onCommandSubmitted: (String) -> Unit
) {
    val items = listOf(
        Triple("Toggle Flashlight On", "turn on flashlight", "Open Apps"),
        Triple("Toggle Flashlight Off", "turn off flashlight", "Open Apps"),
        Triple("Purge Systems RAM", "purge memory", "Take Notes"),
        Triple("Set Morning Alarm", "set alarm for 7:30 AM", "Set Alarm"),
        Triple("Tactical Dial Contact", "call contact", "Call Contact"),
        Triple("Plot Course (Maps)", "navigate to stark tower", "Navigate"),
        Triple("Play Audio Stream", "play music", "Play Music"),
        Triple("Force Shutdown exit", "shutdown systems", "Search Web")
    )
    
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items.forEach { item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, themeColor.copy(alpha = 0.15f), RoundedCornerShape(10.dp))
                    .background(Color(0xFF0C1322).copy(alpha = 0.5f))
                    .clickable { onCommandSubmitted(item.second) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    QuickActionIcon(actionType = item.third, tint = themeColor)
                    Spacer(modifier = Modifier.width(14.dp))
                    Text(
                        text = item.first,
                        color = Color.White.copy(alpha = 0.9f),
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                }
                
                Text(
                    text = "RUN",
                    color = themeColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

@Composable
fun SettingsPanel(
    activeAssistant: JarvisAgent.AssistantMode,
    redAlertMode: Boolean,
    onRedAlertToggled: (Boolean) -> Unit,
    themeColor: Color,
    onCommandSubmitted: (String) -> Unit,
    deviceController: DeviceController,
    onClearHistory: () -> Unit,
    weatherProvider: WeatherProvider,
    onShareConversation: () -> Unit
) {
    val context = LocalContext.current
    var isOverlayAuthorized by remember { mutableStateOf(android.provider.Settings.canDrawOverlays(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            isOverlayAuthorized = android.provider.Settings.canDrawOverlays(context)
            kotlinx.coroutines.delay(1500)
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, themeColor.copy(alpha = 0.15f), RoundedCornerShape(12.dp))
                .background(Color(0xFF0C1322).copy(alpha = 0.5f))
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "AMBIENT SYSTEM OVERLAY",
                    color = themeColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 1.sp
                )
                
                Text(
                    text = if (isOverlayAuthorized) "ACTIVE" else "AUTHORIZATION REQUIRED",
                    color = if (isOverlayAuthorized) Color(0xFF00E5FF) else Color(0xFFD50000),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .border(1.dp, if (isOverlayAuthorized) Color(0xFF00E5FF).copy(alpha = 0.5f) else Color(0xFFD50000).copy(alpha = 0.5f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (isOverlayAuthorized) 
                    "Hands-free continuous system-wide drawing is fully operational. Summon the assistant anytime from other apps!" 
                else 
                    "Allow J.A.R.V.I.S. & F.R.I.D.A.Y. to appear as a system-wide animated overlay above other apps.",
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                lineHeight = 14.sp
            )
            Spacer(modifier = Modifier.height(12.dp))
            
            Button(
                onClick = {
                    if (isOverlayAuthorized) {
                        val testIntent = Intent(context, JarvisService::class.java).apply {
                            action = "ACTION_SHOW_OVERLAY"
                        }
                        context.startService(testIntent)
                    } else {
                        try {
                            val intent = Intent(
                                android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                android.net.Uri.parse("package:${context.packageName}")
                            )
                            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(intent)
                        } catch (e: Exception) {
                            val intent = Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(intent)
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isOverlayAuthorized) Color.DarkGray else themeColor
                ),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (isOverlayAuthorized) "LAUNCH TEST OVERLAY" else "AUTHORIZE SYSTEM OVERLAY",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isOverlayAuthorized) Color.White else Color.Black
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, themeColor.copy(alpha = 0.15f), RoundedCornerShape(12.dp))
                .background(Color(0xFF0C1322).copy(alpha = 0.5f))
                .padding(14.dp)
        ) {
            Text(
                text = "ACTIVE CHARACTER PROFILE",
                color = themeColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 1.sp
            )
            Spacer(modifier = Modifier.height(10.dp))
            
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = { onCommandSubmitted("switch to jarvis") },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (activeAssistant == JarvisAgent.AssistantMode.JARVIS) Color(0xFF00E5FF) else Color.DarkGray
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("J.A.R.V.I.S.", fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
                Button(
                    onClick = { onCommandSubmitted("switch to friday") },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (activeAssistant == JarvisAgent.AssistantMode.FRIDAY) Color(0xFFFF8F00) else Color.DarkGray
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("F.R.I.D.A.Y.", fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, themeColor.copy(alpha = 0.15f), RoundedCornerShape(12.dp))
                .background(Color(0xFF0C1322).copy(alpha = 0.5f))
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "EMERGENCY PROTOCOL RED ALERT",
                    color = Color(0xFFD50000),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "Elevate voice node priority & visual overlays",
                    color = Color.White.copy(alpha = 0.6f),
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
            Switch(
                checked = redAlertMode,
                onCheckedChange = onRedAlertToggled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color(0xFFD50000),
                    checkedTrackColor = Color(0xFFD50000).copy(alpha = 0.3f),
                    uncheckedThumbColor = Color.Gray,
                    uncheckedTrackColor = Color.DarkGray
                )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, themeColor.copy(alpha = 0.15f), RoundedCornerShape(12.dp))
                .background(Color(0xFF0C1322).copy(alpha = 0.5f))
                .padding(14.dp)
        ) {
            Text(
                text = "SYSTEM TELEMETRY DIAGNOSTICS",
                color = themeColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 1.sp
            )
            Spacer(modifier = Modifier.height(10.dp))
            
            val info = listOf(
                "CPU core uptime" to deviceController.getUptime(),
                "Battery Core Temp" to "${deviceController.getBatteryTemperature()}°C",
                "JVM Memory Usage" to deviceController.getRamUsage(),
                "Internal Storage" to deviceController.getStorageUsage()
            )
            
            info.forEach { pair ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = pair.first,
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = pair.second,
                        color = themeColor,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        var weatherContext by remember { mutableStateOf("Fetching weather telemetry...") }
        LaunchedEffect(Unit) {
            weatherContext = weatherProvider.getLatestWeatherContext()
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, themeColor.copy(alpha = 0.15f), RoundedCornerShape(12.dp))
                .background(Color(0xFF0C1322).copy(alpha = 0.5f))
                .padding(14.dp)
        ) {
            Text(
                text = "WEATHER TELEMETRY REPORT",
                color = themeColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 1.sp
            )
            Spacer(modifier = Modifier.height(10.dp))
            
            Text(
                text = weatherContext,
                color = Color.White.copy(alpha = 0.9f),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                lineHeight = 16.sp
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, themeColor.copy(alpha = 0.15f), RoundedCornerShape(12.dp))
                .background(Color(0xFF0C1322).copy(alpha = 0.5f))
                .padding(14.dp)
        ) {
            Text(
                text = "CONVERSATION EXPORT PROTOCOLS",
                color = themeColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 1.sp
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Export conversation history as an encrypted text packet",
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
            Spacer(modifier = Modifier.height(12.dp))
            
            Button(
                onClick = onShareConversation,
                colors = ButtonDefaults.buttonColors(
                    containerColor = themeColor
                ),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "EXPORT CHAT TRANSCRIPT",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.Black
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Color(0xFFD50000).copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                .background(Color(0xFF0C1322).copy(alpha = 0.5f))
                .padding(14.dp)
        ) {
            Text(
                text = "SYSTEM MEMORY TRANSCRIPTS",
                color = Color(0xFFD50000),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 1.sp
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Completely purge conversation log cache",
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
            Spacer(modifier = Modifier.height(12.dp))
            
            Button(
                onClick = onClearHistory,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFD50000)
                ),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "PURGE LOG HISTORY",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
        }
    }
}

// ==========================================
// Animated Equalizer component
// ==========================================
@Composable
fun AnimatedEqualizer(tint: Color, isAnimating: Boolean, modifier: Modifier = Modifier) {
    val infiniteTransition = rememberInfiniteTransition(label = "eq")
    
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (i in 0..7) {
            val speed = when(i % 3) {
                0 -> 600
                1 -> 800
                else -> 400
            }
            val delay = i * 100
            val scale by infiniteTransition.animateFloat(
                initialValue = 0.2f,
                targetValue = if (isAnimating) 1.0f else 0.2f,
                animationSpec = infiniteRepeatable(
                    animation = tween(speed, delayMillis = delay, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "bar_$i"
            )
            
            Box(
                modifier = Modifier
                    .width(2.5.dp)
                    .height(18.dp)
                    .scale(scaleY = scale, scaleX = 1f)
                    .clip(RoundedCornerShape(1.dp))
                    .background(tint)
            )
        }
    }
}
