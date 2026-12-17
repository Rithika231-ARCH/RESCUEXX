package com.resquex.app.rag

import com.resquex.app.model.AppLanguage
import com.resquex.app.model.EmergencyIntent
import com.resquex.app.nlp.FollowUpSignal
import com.resquex.app.nlp.MultilingualNluEngine
import com.resquex.app.nlp.MultilingualNluResult
import com.resquex.app.nlp.VictimType

enum class AwaitingFollowUpType {
    NONE,
    BREATHING_CHECK,
    BLEEDING_PERSISTENCE,
    CHOKING_AGE_OR_COUGH
}

data class ConversationTurn(
    val userText: String,
    val assistantSummary: String,
    val intent: EmergencyIntent,
    val language: AppLanguage,
    val timestampMs: Long = System.currentTimeMillis()
)

data class ResolvedQueryContext(
    val originalUserText: String,
    val nluResult: MultilingualNluResult,
    val effectiveSearchQuery: String,
    val effectiveIntent: EmergencyIntent,
    val effectiveLanguage: AppLanguage,
    val activeVictimType: VictimType,
    val resolvedFromFollowUp: Boolean,
    val conversationSummaryForPrompt: String,
    val recentTurnsForChatMl: List<ConversationTurn>
)

/**
 * Phase 6 Conversation Intelligence & Case-Isolation Manager.
 * - Preserves session-specific emergency details (e.g., "A person is unconscious" -> "No" -> CPR)
 * - Prevents unrelated older emergencies from contaminating new queries
 * - Keeps multi-turn context bounded to fit local Qwen 2048-token budget cleanly
 */
class ConversationContextManager {

    companion object {
        private const val MAX_STORED_TURNS = 6
        private const val MAX_SUMMARY_CHARS = 900
        private const val SESSION_STALE_MS = 10 * 60 * 1000L // 10 minutes
    }

    private val turns = mutableListOf<ConversationTurn>()
    var activeIntent: EmergencyIntent = EmergencyIntent.UNKNOWN
        private set
    var activeLanguage: AppLanguage = AppLanguage.ENGLISH
        private set
    var awaitingFollowUp: AwaitingFollowUpType = AwaitingFollowUpType.NONE
        private set
    var activeVictimType: VictimType = VictimType.UNKNOWN
        private set
    private var lastUpdatedMs: Long = 0L

    @Synchronized
    fun resetSession() {
        turns.clear()
        activeIntent = EmergencyIntent.UNKNOWN
        activeLanguage = AppLanguage.ENGLISH
        awaitingFollowUp = AwaitingFollowUpType.NONE
        activeVictimType = VictimType.UNKNOWN
        lastUpdatedMs = 0L
    }

    @Synchronized
    fun resolveIncomingQuery(userText: String): ResolvedQueryContext {
        val now = System.currentTimeMillis()
        if (lastUpdatedMs > 0 && (now - lastUpdatedMs) > SESSION_STALE_MS) {
            resetSession()
        }

        val nlu = MultilingualNluEngine.analyze(userText)

        // Short follow-ups preserve previous session language when script is ambiguous
        val resolvedLang = if (nlu.followUpSignal != FollowUpSignal.NONE &&
            nlu.language == AppLanguage.ENGLISH &&
            activeLanguage == AppLanguage.MALAYALAM &&
            !userText.any { it in 'a'..'z' || it in 'A'..'Z' }
        ) {
            AppLanguage.MALAYALAM
        } else {
            nlu.language
        }

        var effectiveIntent = nlu.intent
        var effectiveSearchQuery = nlu.searchQueryEn
        var resolvedFromFollowUp = false

        // 1. Handle direct follow-up replies ("No", "അല്ല", "Yes", "Not breathing", "Infant")
        val signal = nlu.followUpSignal
        if (signal != FollowUpSignal.NONE && activeIntent != EmergencyIntent.UNKNOWN) {
            when (awaitingFollowUp) {
                AwaitingFollowUpType.BREATHING_CHECK -> {
                    when (signal) {
                        FollowUpSignal.NEGATIVE, FollowUpSignal.NOT_BREATHING -> {
                            effectiveIntent = EmergencyIntent.CARDIAC_ARREST
                            effectiveSearchQuery = "unconscious unresponsive person not breathing call 112 start CPR chest compressions AED"
                            resolvedFromFollowUp = true
                        }
                        FollowUpSignal.AFFIRMATIVE, FollowUpSignal.BREATHING_NORMALLY -> {
                            effectiveIntent = EmergencyIntent.UNCONSCIOUSNESS
                            effectiveSearchQuery = "unconscious person breathing normally place in recovery position monitor airway"
                            resolvedFromFollowUp = true
                        }
                        else -> {}
                    }
                }
                AwaitingFollowUpType.BLEEDING_PERSISTENCE -> {
                    when (signal) {
                        FollowUpSignal.AFFIRMATIVE, FollowUpSignal.STILL_BLEEDING -> {
                            effectiveIntent = EmergencyIntent.SEVERE_BLEEDING
                            effectiveSearchQuery = "severe bleeding arterial hemorrhage not stopping firm direct pressure stack gauze tourniquet 112"
                            resolvedFromFollowUp = true
                        }
                        FollowUpSignal.NEGATIVE -> {
                            effectiveIntent = EmergencyIntent.SEVERE_BLEEDING
                            effectiveSearchQuery = "bleeding controlled keep sterile bandage clean check for shock monitor"
                            resolvedFromFollowUp = true
                        }
                        else -> {}
                    }
                }
                AwaitingFollowUpType.CHOKING_AGE_OR_COUGH -> {
                    when (signal) {
                        FollowUpSignal.NEGATIVE -> {
                            effectiveIntent = EmergencyIntent.CHOKING
                            effectiveSearchQuery = "choking victim cannot cough or speak back blows abdominal thrusts Heimlich 112"
                            resolvedFromFollowUp = true
                        }
                        FollowUpSignal.CHILD_OR_INFANT -> {
                            effectiveIntent = EmergencyIntent.CHOKING
                            effectiveSearchQuery = "choking infant baby under 1 year 5 back slaps 5 chest thrusts no abdominal thrusts"
                            resolvedFromFollowUp = true
                        }
                        FollowUpSignal.AFFIRMATIVE -> {
                            effectiveIntent = EmergencyIntent.CHOKING
                            effectiveSearchQuery = "mild airway obstruction person coughing encourage strong coughing stay close"
                            resolvedFromFollowUp = true
                        }
                        else -> {}
                    }
                }
                AwaitingFollowUpType.NONE -> {
                    if (signal == FollowUpSignal.NOT_BREATHING) {
                        effectiveIntent = EmergencyIntent.CARDIAC_ARREST
                        effectiveSearchQuery = "stopped breathing unresponsive call 112 start CPR chest compressions"
                        resolvedFromFollowUp = true
                    } else if (signal == FollowUpSignal.REQUEST_MORE_STEPS || signal == FollowUpSignal.CHILD_OR_INFANT) {
                        effectiveIntent = activeIntent
                        effectiveSearchQuery = "${activeIntent.labelEn} ${nlu.searchQueryEn}".trim()
                        resolvedFromFollowUp = true
                    }
                }
            }
        } else if (nlu.intent == EmergencyIntent.UNKNOWN && activeIntent != EmergencyIntent.UNKNOWN && nlu.tokens.size <= 6) {
            // Short follow-up refinement inside active emergency (e.g., "what about for a child?")
            effectiveIntent = activeIntent
            effectiveSearchQuery = "${activeIntent.labelEn} ${nlu.searchQueryEn}".trim()
            resolvedFromFollowUp = true
        } else if (nlu.intent != EmergencyIntent.UNKNOWN &&
            activeIntent != EmergencyIntent.UNKNOWN &&
            nlu.intent != activeIntent &&
            !(activeIntent == EmergencyIntent.UNCONSCIOUSNESS && nlu.intent == EmergencyIntent.CARDIAC_ARREST)
        ) {
            // Cleanly switch context when user introduces a distinct emergency case
            turns.clear()
            awaitingFollowUp = AwaitingFollowUpType.NONE
            activeVictimType = VictimType.UNKNOWN
        }

        val resolvedVictim = if (nlu.englishNlp.victimType != VictimType.UNKNOWN) {
            nlu.englishNlp.victimType
        } else {
            activeVictimType
        }

        return ResolvedQueryContext(
            originalUserText = userText,
            nluResult = nlu,
            effectiveSearchQuery = effectiveSearchQuery,
            effectiveIntent = effectiveIntent,
            effectiveLanguage = resolvedLang,
            activeVictimType = resolvedVictim,
            resolvedFromFollowUp = resolvedFromFollowUp,
            conversationSummaryForPrompt = buildBoundedContextSummary(effectiveIntent, resolvedVictim),
            recentTurnsForChatMl = turns.takeLast(3)
        )
    }

    @Synchronized
    fun recordCompletedTurn(
        userText: String,
        assistantText: String,
        intent: EmergencyIntent,
        language: AppLanguage,
        victimType: VictimType,
        nextFollowUp: AwaitingFollowUpType
    ) {
        if (intent != EmergencyIntent.UNKNOWN) {
            activeIntent = intent
        }
        activeLanguage = language
        if (victimType != VictimType.UNKNOWN) {
            activeVictimType = victimType
        }
        awaitingFollowUp = nextFollowUp
        lastUpdatedMs = System.currentTimeMillis()

        val condensedAssistant = assistantText
            .lineSequence()
            .filter { it.isNotBlank() }
            .take(4)
            .joinToString(" ")
            .take(220)

        turns.add(
            ConversationTurn(
                userText = userText.take(180),
                assistantSummary = condensedAssistant,
                intent = intent,
                language = language
            )
        )
        while (turns.size > MAX_STORED_TURNS) {
            turns.removeAt(0)
        }
    }

    fun inferNextFollowUp(intent: EmergencyIntent, resolvedFromFollowUp: Boolean): AwaitingFollowUpType {
        if (resolvedFromFollowUp && intent == EmergencyIntent.CARDIAC_ARREST) {
            return AwaitingFollowUpType.NONE
        }
        return when (intent) {
            EmergencyIntent.UNCONSCIOUSNESS -> if (resolvedFromFollowUp) AwaitingFollowUpType.NONE else AwaitingFollowUpType.BREATHING_CHECK
            EmergencyIntent.SEVERE_BLEEDING -> if (resolvedFromFollowUp) AwaitingFollowUpType.NONE else AwaitingFollowUpType.BLEEDING_PERSISTENCE
            EmergencyIntent.CHOKING -> if (resolvedFromFollowUp) AwaitingFollowUpType.NONE else AwaitingFollowUpType.CHOKING_AGE_OR_COUGH
            else -> AwaitingFollowUpType.NONE
        }
    }

    private fun buildBoundedContextSummary(intent: EmergencyIntent, victim: VictimType): String {
        if (turns.isEmpty() && intent == EmergencyIntent.UNKNOWN) return ""
        val sb = StringBuilder()
        if (intent != EmergencyIntent.UNKNOWN) {
            sb.appendLine("Active Emergency Category: ${intent.labelEn}")
        }
        if (victim != VictimType.UNKNOWN) {
            sb.appendLine("Patient Group: ${victim.name}")
        }
        if (turns.isNotEmpty()) {
            sb.appendLine("Recent Turns:")
            for (t in turns.takeLast(2)) {
                sb.appendLine("- User: ${t.userText}")
                sb.appendLine("- Assistant: ${t.assistantSummary}")
            }
        }
        return sb.toString().trim().take(MAX_SUMMARY_CHARS)
    }
}
