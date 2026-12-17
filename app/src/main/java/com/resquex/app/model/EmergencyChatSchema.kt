package com.resquex.app.model

/**
 * Supported conversation and response languages in RESQUE-X.
 */
enum class AppLanguage(val code: String, val displayName: String) {
    ENGLISH("en", "English"),
    MALAYALAM("ml", "Malayalam"),
    MIXED("ml-en", "Malayalam + English")
}

/**
 * Normalized emergency intent categories independent of exact user phrasing.
 */
enum class EmergencyIntent(val categoryKey: String, val labelEn: String, val labelMl: String) {
    CARDIAC_ARREST("cardiac_arrest", "Cardiac Arrest / Unresponsive Not Breathing", "ഹൃദയസ്തംഭനം / പ്രതികരണമില്ലായ്മ"),
    UNCONSCIOUSNESS("unconsciousness", "Unconsciousness / Fainting", "ബോധക്ഷയം"),
    SEVERE_BLEEDING("severe_bleeding", "Severe Bleeding", "അമിത രക്തസ്രാവം"),
    CHOKING("choking", "Choking / Airway Obstruction", "ശ്വാസംമുട്ടൽ / തൊണ്ടയിൽ തടസ്സം"),
    BURNS("burns", "Burns & Scalds", "പൊള്ളൽ"),
    WOUNDS_INJURIES("wounds_injuries", "Wounds, Cuts & Bites", "മുറിവുകൾ / കടിയേറ്റത്"),
    FRACTURES_TRAUMA("fractures_trauma", "Fractures & Suspected Trauma", "എല്ലൊടിവ് / പരിക്കുകൾ"),
    POISONING("poisoning", "Poisoning & Chemical Exposure", "വിഷബാധ"),
    SEIZURES("seizures", "Seizures / Fits", "അപസ്മാരം / വിറയൽ"),
    BREATHING_DIFFICULTY("breathing_difficulty", "Breathing Difficulty / Asthma", "ശ്വസിക്കാൻ ബുദ്ധിമുട്ട്"),
    SHOCK("shock", "Circulatory Shock", "ഷോക്ക് അവസ്ഥ"),
    ELECTRIC_SHOCK("electric_shock", "Electrical Injury", "വൈദ്യുതാഘാതം"),
    STROKE("stroke", "Suspected Stroke", "പക്ഷാഘാത ലക്ഷണങ്ങൾ"),
    ANAPHYLAXIS("anaphylaxis", "Severe Allergic Reaction (Anaphylaxis)", "അതിതീവ്ര അലർജി"),
    HEAT_STROKE("heat_stroke", "Heat Stroke & Dehydration", "സൂര്യാഘാതം"),
    GENERAL_FIRST_AID("general_first_aid", "General Primary Survey (DRABC)", "പ്രാഥമിക ശുശ്രൂഷ"),
    UNKNOWN("unknown", "Unclassified / General Query", "വ്യക്തമല്ലാത്ത ചോദ്യം")
}

enum class RiskLevel(val wireValue: String, val labelEn: String, val labelMl: String) {
    HIGH("high", "CRITICAL EMERGENCY", "അടിയന്തര അപകടാവസ്ഥ"),
    MEDIUM("medium", "URGENT FIRST AID", "അടിയന്തര പ്രാഥമിക ശുശ്രൂഷ"),
    LOW("low", "GUIDANCE / INFO", "മാർഗ്ഗനിർദ്ദേശം"),
    BLOCKED("blocked", "SAFETY GUARDRAIL", "സുരക്ഷാ മുന്നറിയിപ്പ്")
}

enum class ConfidenceStatus(val wireValue: String) {
    VERIFIED_CONTEXT_AVAILABLE("verified_context_available"),
    LIMITED_CONTEXT("limited_context"),
    INSUFFICIENT_CONTEXT("insufficient_context"),
    UNSAFE_REQUEST_BLOCKED("unsafe_request_blocked")
}

/**
 * Internal structured emergency response (Phase 7).
 * Never displayed as raw JSON to stressed users; rendered cleanly via [toDisplayText].
 */
data class StructuredEmergencyResponse(
    val language: AppLanguage,
    val emergencyCategory: String,
    val riskLevel: RiskLevel,
    val emergencyAlert: String? = null,
    val immediateActions: List<String> = emptyList(),
    val steps: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val whenToSeekHelp: List<String> = emptyList(),
    val sources: List<String> = emptyList(),
    val confidenceStatus: ConfidenceStatus = ConfidenceStatus.VERIFIED_CONTEXT_AVAILABLE,
    val followUpPrompt: String? = null
) {
    /**
     * Converts the structured medical guidance into clean, scannable plain text sections.
     */
    fun toDisplayText(): String {
        val isMl = language == AppLanguage.MALAYALAM
        return buildString {
            if (!emergencyAlert.isNullOrBlank()) {
                appendLine(if (isMl) "⚠️ അടിയന്തര മുന്നറിയിപ്പ്: $emergencyAlert" else "⚠️ Emergency Alert: $emergencyAlert")
                appendLine()
            }
            if (immediateActions.isNotEmpty()) {
                appendLine(if (isMl) "ഉടൻ ചെയ്യേണ്ടവ:" else "Immediate Actions:")
                immediateActions.forEachIndexed { idx, action ->
                    appendLine("${idx + 1}. $action")
                }
                appendLine()
            }
            if (steps.isNotEmpty()) {
                appendLine(if (isMl) "ഘട്ടം ഘട്ടമായുള്ള നിർദ്ദേശങ്ങൾ:" else "Step-by-Step Instructions:")
                steps.forEachIndexed { idx, step ->
                    appendLine("${idx + 1}. $step")
                }
                appendLine()
            }
            if (warnings.isNotEmpty()) {
                appendLine(if (isMl) "പ്രധാന മുൻകരുതലുകൾ:" else "Important Precautions:")
                warnings.forEach { warning ->
                    appendLine("• $warning")
                }
                appendLine()
            }
            if (whenToSeekHelp.isNotEmpty()) {
                appendLine(if (isMl) "എപ്പോൾ അടിയന്തര സഹായം തേടണം (112):" else "When to Seek Emergency Assistance (112):")
                whenToSeekHelp.forEach { cond ->
                    appendLine("• $cond")
                }
                appendLine()
            }
            if (!followUpPrompt.isNullOrBlank()) {
                appendLine(followUpPrompt)
                appendLine()
            }
            if (sources.isNotEmpty()) {
                append(if (isMl) "അറിവിന്റെ ഉറവിടം: ${sources.joinToString("; ")}" else "Knowledge Source: ${sources.joinToString("; ")}")
            }
        }.trim()
    }
}
