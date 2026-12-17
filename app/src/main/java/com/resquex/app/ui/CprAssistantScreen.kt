package com.resquex.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.resquex.app.cpr.CprConstants
import com.resquex.app.cpr.CprRhythmStatus
import com.resquex.app.cpr.CprSessionState
import com.resquex.app.viewmodel.CprViewModel

private val DarkBlue = Color(0xFF102A43)
private val EmergencyRed = Color(0xFFD62828)
private val BackgroundColor = Color(0xFFF3F6FA)
private val CardBlue = Color(0xFFE4EEFA)
private val ForestGreen = Color(0xFF2B8A3E)
private val AmberOrange = Color(0xFFD97706)

@Composable
fun CprAssistantScreen(
    onBack: () -> Unit,
    cprViewModel: CprViewModel = viewModel()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by cprViewModel.uiState.collectAsState()

    // Handle backgrounding safely while keeping ViewModel session across screen rotations
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                cprViewModel.onAppBackgrounded()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val beatScale by animateFloatAsState(
        targetValue = if (state.isBeatFlash && state.sessionState == CprSessionState.RUNNING) 1.18f else 1.0f,
        animationSpec = tween(durationMillis = 120),
        label = "cprBeatScale"
    )

    val statusColor by animateColorAsState(
        targetValue = when (state.analysis.rhythmStatus) {
            CprRhythmStatus.ON_TARGET -> ForestGreen
            CprRhythmStatus.TOO_SLOW, CprRhythmStatus.IRREGULAR -> AmberOrange
            CprRhythmStatus.TOO_FAST -> EmergencyRed
            CprRhythmStatus.PAUSED_DETECTED -> Color(0xFF991B1B)
            CprRhythmStatus.WAITING_FOR_COMPRESSIONS -> DarkBlue
        },
        label = "rhythmStatusColor"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BackgroundColor)
            .systemBarsPadding()
    ) {
        // --- Emergency Top Bar ---
        Surface(color = DarkBlue, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Button(
                        onClick = {
                            cprViewModel.stopSession()
                            onBack()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White.copy(alpha = 0.15f),
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text("← Back", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "CPR Assistant",
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Target: 100–120 CPM • Adult CPR & AED Guide",
                            color = Color(0xFFCBD5E1),
                            fontSize = 11.sp
                        )
                    }
                }

                Button(
                    onClick = {
                        val dialIntent = Intent(Intent.ACTION_DIAL).apply {
                            data = Uri.parse("tel:112")
                        }
                        context.startActivity(dialIntent)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = EmergencyRed),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text("CALL 112", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // --- Urgent Emergency & Safety Disclaimer Banner ---
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3CD)),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "CALL 112 / 911 FIRST — DO NOT DELAY EMERGENCY CARE",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 12.sp,
                        color = Color(0xFF7C2D12)
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = "CPR assistance tool only. Sensor feedback is not clinically validated, does not measure compression depth, and does not replace certified CPR training or emergency medical responders. Request an AED immediately.",
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = Color(0xFF856404)
                    )
                }
            }

            // --- Live Compression Rate, Beat Indicator & High-Contrast Status ---
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                shape = RoundedCornerShape(18.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Rhythm Status Pill
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(statusColor.copy(alpha = 0.14f))
                            .border(1.5.dp, statusColor, RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = state.analysis.rhythmStatus.title.uppercase(),
                                color = statusColor,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = state.analysis.rhythmStatus.guidance,
                                color = DarkBlue,
                                fontSize = 11.5.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // Animated Beat Ring + Live CPM Readout
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        // Animated Metronome Beat Circle
                        Box(
                            modifier = Modifier
                                .size(116.dp)
                                .scale(beatScale)
                                .clip(CircleShape)
                                .background(
                                    if (state.sessionState == CprSessionState.RUNNING) {
                                        if (state.isBeatFlash) EmergencyRed else DarkBlue
                                    } else {
                                        Color(0xFFE2E8F0)
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = if (state.sessionState == CprSessionState.RUNNING) "PUSH" else "BEAT",
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = if (state.sessionState == CprSessionState.RUNNING) Color.White else DarkBlue
                                )
                                Text(
                                    text = "${state.metronomeBpm} BPM",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (state.sessionState == CprSessionState.RUNNING) Color.White.copy(alpha = 0.9f) else Color.DarkGray
                                )
                            }
                        }

                        // Large Live Detected Rate (CPM)
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "DETECTED RATE",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.Gray
                            )
                            Text(
                                text = if (state.analysis.currentCpm > 0) "${state.analysis.currentCpm}" else "--",
                                fontSize = 52.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = statusColor
                            )
                            Text(
                                text = "CPM (Target 100–120)",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = DarkBlue
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Real-Time Signal Pulse Bar
                    LinearProgressIndicator(
                        progress = { state.analysis.signalStrength },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = statusColor,
                        trackColor = Color(0xFFE2E8F0)
                    )

                    state.analysis.gyroStabilityNote?.let { warning ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "⚠️ $warning",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AmberOrange,
                            textAlign = TextAlign.Center
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Metrics Row: Compressions, Session Timer, Rhythm Consistency
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CprMetricTile(
                            label = "COMPRESSIONS",
                            value = "${state.analysis.compressionCount}",
                            modifier = Modifier.weight(1f)
                        )
                        CprMetricTile(
                            label = "SESSION TIME",
                            value = formatDuration(state.elapsedSeconds),
                            modifier = Modifier.weight(1f)
                        )
                        CprMetricTile(
                            label = "CONSISTENCY",
                            value = if (state.analysis.currentCpm > 0) "${state.analysis.rhythmConsistencyPercent}%" else "--",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // --- Primary Session Controls ---
            when (state.sessionState) {
                CprSessionState.IDLE, CprSessionState.STOPPED -> {
                    Button(
                        onClick = { cprViewModel.startSession() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(60.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = EmergencyRed),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text(
                            text = if (state.sessionState == CprSessionState.STOPPED) "START NEW CPR SESSION" else "START CPR",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White
                        )
                    }
                }
                CprSessionState.RUNNING -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { cprViewModel.pauseSession() },
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AmberOrange),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("PAUSE", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                        Button(
                            onClick = { cprViewModel.stopSession() },
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = DarkBlue),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("STOP", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }
                }
                CprSessionState.PAUSED -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { cprViewModel.resumeSession() },
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("RESUME CPR", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                        OutlinedButton(
                            onClick = { cprViewModel.resetSession() },
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("STOP & RESET", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = DarkBlue)
                        }
                    }
                }
            }

            // --- Metronome & Sensor Controls ---
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Audio Metronome", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = DarkBlue)
                            Text(state.audioFocusStatus, fontSize = 11.sp, color = Color.Gray)
                        }
                        Switch(
                            checked = state.metronomeEnabled,
                            onCheckedChange = { cprViewModel.setMetronomeEnabled(it) }
                        )
                    }

                    Text(
                        text = "Metronome Tempo: ${state.metronomeBpm} BPM (Recommended 100–120)",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = DarkBlue
                    )
                    Slider(
                        value = state.metronomeBpm.toFloat(),
                        onValueChange = { cprViewModel.setMetronomeBpm(it.toInt()) },
                        valueRange = CprConstants.TARGET_CPM_MIN.toFloat()..CprConstants.TARGET_CPM_MAX.toFloat(),
                        steps = CprConstants.TARGET_CPM_MAX - CprConstants.TARGET_CPM_MIN - 1
                    )

                    HorizontalDivider()

                    Text(
                        text = "Sensor Status: ${state.sensorAvailability.statusMessage}",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (state.sensorAvailability.isSensorDetectionAvailable) ForestGreen else AmberOrange
                    )
                    Text(
                        text = "Tip: Place phone flat beside the chest or keep steady; avoid waving the phone in hand.",
                        fontSize = 11.sp,
                        color = Color.DarkGray
                    )
                }
            }

            // --- Step-by-Step Adult CPR & AED Protocol ---
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CardBlue),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "STEP-BY-STEP ADULT CPR & AED GUIDE",
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = DarkBlue
                    )
                    cprViewModel.adultCprSteps.forEachIndexed { idx, step ->
                        val selected = idx == state.currentStepIndex
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { cprViewModel.selectStep(idx) },
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) Color.White else Color.White.copy(alpha = 0.6f),
                            border = if (selected) androidx.compose.foundation.BorderStroke(1.5.dp, DarkBlue) else null
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    text = "${step.number}. ${step.title}",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = DarkBlue
                                )
                                if (selected) {
                                    Spacer(modifier = Modifier.height(3.dp))
                                    Text(
                                        text = step.detail,
                                        fontSize = 12.sp,
                                        color = Color.DarkGray,
                                        lineHeight = 16.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CprMetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = Color(0xFFF8FAFC)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = label,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
                color = Color.Gray
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value,
                fontSize = 20.sp,
                fontWeight = FontWeight.ExtraBold,
                color = DarkBlue
            )
        }
    }
}

private fun formatDuration(totalSeconds: Long): String {
    val mins = totalSeconds / 60
    val secs = totalSeconds % 60
    return "%02d:%02d".format(mins, secs)
}
