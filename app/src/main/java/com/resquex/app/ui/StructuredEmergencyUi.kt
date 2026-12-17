package com.resquex.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.resquex.app.model.AppLanguage
import com.resquex.app.model.ChatMode
import com.resquex.app.model.ModelStatus
import com.resquex.app.model.RiskLevel
import com.resquex.app.model.StructuredEmergencyResponse

/**
 * Compact status strip displaying live connectivity, active routing mode,
 * and honest local Qwen runtime / Semantic RAG readiness.
 */
@Composable
fun ConnectivityAndAiStatusBanner(
    isOnline: Boolean,
    chatMode: ChatMode,
    modelStatus: ModelStatus,
    isNativeQwenAvailable: Boolean,
    onResetCase: () -> Unit
) {
    val effectiveOffline = !isOnline || chatMode == ChatMode.OFFLINE_ONLY
    val qwenActive = isNativeQwenAvailable && modelStatus is ModelStatus.Ready

    val bgColor = if (effectiveOffline) Color(0xFF102A43) else Color(0xFF0B3B2E)
    val dotColor = if (effectiveOffline) Color(0xFFF59F00) else Color(0xFF40C057)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(bgColor)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = buildString {
                    append(if (isOnline) "ONLINE" else "OFFLINE")
                    append(" • ")
                    append(
                        when {
                            chatMode == ChatMode.ONLINE_ONLY -> "Cloud Only"
                            qwenActive -> "Qwen SLM + RAG Ready"
                            else -> "Semantic RAG (Verified KB)"
                        }
                    )
                },
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!qwenActive && modelStatus is ModelStatus.Ready) {
                Text(
                    text = "GGUF OK (No JNI)",
                    color = Color(0xFFFFD43B),
                    fontSize = 10.sp
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(
                text = "New Case",
                color = Color(0xFF74C0FC),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { onResetCase() }
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}

/**
 * Clean emergency guidance card rendering [StructuredEmergencyResponse] visually
 * (never raw JSON) for stressed bystanders in English or Malayalam.
 */
@Composable
fun StructuredEmergencyResponseView(response: StructuredEmergencyResponse) {
    val isMl = response.language == AppLanguage.MALAYALAM
    val accent = when (response.riskLevel) {
        RiskLevel.HIGH -> Color(0xFFC92A2A)
        RiskLevel.MEDIUM -> Color(0xFFD9480F)
        RiskLevel.LOW -> Color(0xFF0C8599)
        RiskLevel.BLOCKED -> Color(0xFF495057)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFFF8F9FA))
            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (!response.emergencyAlert.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xFFFFF5F5))
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "⚠️ ${response.emergencyAlert}",
                    color = Color(0xFF861919),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        if (response.immediateActions.isNotEmpty()) {
            Text(
                text = if (isMl) "ഉടൻ ചെയ്യേണ്ടവ:" else "IMMEDIATE ACTIONS:",
                color = accent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
            response.immediateActions.forEachIndexed { idx, action ->
                Text(
                    text = "${idx + 1}. $action",
                    color = Color(0xFF212529),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 18.sp
                )
            }
        }

        if (response.steps.isNotEmpty()) {
            Text(
                text = if (isMl) "തുടർ നിർദ്ദേശങ്ങൾ:" else "STEP-BY-STEP:",
                color = Color(0xFF343A40),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
            response.steps.forEachIndexed { idx, step ->
                Text(
                    text = "${idx + 1}. $step",
                    color = Color(0xFF212529),
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            }
        }

        if (response.warnings.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xFFFFF9DB))
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = if (isMl) "പ്രധാന മുൻകരുതലുകൾ:" else "PRECAUTIONS:",
                    color = Color(0xFF9C4221),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                response.warnings.forEach { w ->
                    Text(
                        text = "• $w",
                        color = Color(0xFF5C2D16),
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                }
            }
        }

        if (!response.followUpPrompt.isNullOrBlank()) {
            Text(
                text = response.followUpPrompt,
                color = Color(0xFF0B7285),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xFFE3FAFC))
                    .padding(8.dp)
            )
        }
    }
}

/**
 * Bilingual (English + Malayalam) emergency quick-action shortcuts.
 */
@Composable
fun BilingualQuickPromptBar(onSelectPrompt: (String) -> Unit) {
    var showMalayalam by remember { mutableStateOf(false) }

    val prompts = if (showMalayalam) {
        listOf(
            "ബോധം നഷ്ടപ്പെട്ടാൽ?" to "ഒരു വ്യക്തി പെട്ടെന്ന് ബോധം നഷ്ടപ്പെട്ടാൽ എന്ത് ചെയ്യണം?",
            "അമിത രക്തസ്രാവം" to "ഒരാൾക്ക് അമിതമായി രക്തസ്രാവം ഉണ്ടായാൽ എന്ത് ചെയ്യണം?",
            "ശ്വാസംമുട്ടൽ / തൊണ്ടയിൽ തടസ്സം" to "ഒരാളുടെ തൊണ്ടയിൽ ഭക്ഷണം കുടുങ്ങി ശ്വാസംമുട്ടിയാൽ എന്ത് ചെയ്യണം?",
            "പൊള്ളൽ" to "പൊള്ളലേറ്റാൽ ഉടൻ ചെയ്യേണ്ട പ്രഥമശുശ്രൂഷ എന്താണ്?",
            "പാമ്പുകടി" to "പാമ്പ് കടിച്ചാൽ എന്ത് ചെയ്യണം?",
            "വിഷബാധ" to "ആരെങ്കിലും വിഷം കുടിച്ചാൽ എന്ത് ചെയ്യണം?"
        )
    } else {
        listOf(
            "Unresponsive / Collapsed" to "What should I do if someone suddenly falls down and doesn't respond?",
            "Severe Bleeding" to "How do I stop heavy bleeding from a deep wound?",
            "Choking Adult" to "Someone is choking on food and cannot cough",
            "CPR Steps" to "Adult cardiac arrest CPR steps",
            "Burns & Scalds" to "What is the first aid for boiling water burns?",
            "Seizure / Fits" to "What to do if someone is having a seizure?",
            "Poisoning" to "What should I do if a child swallowed a household cleaner?"
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FilterChip(
            selected = showMalayalam,
            onClick = { showMalayalam = !showMalayalam },
            label = {
                Text(
                    text = if (showMalayalam) "മലയാളം ✓" else "EN / മലയാളം",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        )
        prompts.forEach { (label, prompt) ->
            SuggestionChip(
                onClick = { onSelectPrompt(prompt) },
                label = { Text(text = label, fontSize = 11.sp) }
            )
        }
    }
}
