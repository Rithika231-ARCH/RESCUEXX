package com.resquex.app.rag

import com.resquex.app.llm.LlamaCppOfflineQwenEngine
import com.resquex.app.llm.OfflineLlmEngine
import com.resquex.app.model.AppLanguage
import com.resquex.app.model.EmergencyActionCard
import com.resquex.app.model.EmergencyIntent
import com.resquex.app.model.MessageSource
import com.resquex.app.model.StructuredEmergencyResponse
import com.resquex.app.safety.EmergencyRouter
import com.resquex.app.safety.PostGenerationSafetyValidator
import com.resquex.app.safety.SafetyCheckResult
import kotlinx.coroutines.flow.toList

data class OfflinePipelineResult(
    val displayText: String,
    val source: MessageSource,
    val citations: List<String>,
    val emergencyCard: EmergencyActionCard? = null,
    val structuredResponse: StructuredEmergencyResponse? = null,
    val language: AppLanguage,
    val intent: EmergencyIntent,
    val retrievedDocs: List<RetrievalResult> = emptyList(),
    val usedNativeQwen: Boolean = false,
    val safetyBlocked: Boolean = false,
    val safetyValidationFlags: List<String> = emptyList(),
    val resolvedFromFollowUp: Boolean = false,
    val latencyMs: Long = 0L
)

/**
 * End-to-end offline emergency intelligence pipeline orchestrating:
 * 1) Pre-generation Medical Safety Router (English + Malayalam + Manglish)
 * 2) Multi-turn Conversation Context Resolution
 * 3) Dense Semantic + Lexical RAG Retrieval
 * 4) Local Qwen SLM Inference (when native runtime + GGUF model are both available)
 * 5) Grounded Bilingual Structured Response Synthesis (when native JNI .so is absent/failed)
 * 6) Post-generation Medical Safety Validation
 */
object OfflineFirstAidPipeline {

    suspend fun process(
        userText: String,
        contextManager: ConversationContextManager,
        offlineEngine: OfflineLlmEngine? = null,
        maxTokens: Int = 300
    ): OfflinePipelineResult {
        val startNs = System.nanoTime()

        // Step 1: Pre-generation Safety Router
        val contextResolved = contextManager.resolveIncomingQuery(userText)
        val safetyResult = EmergencyRouter.evaluate(userText)

        if (safetyResult is SafetyCheckResult.BlockedUnsafe) {
            val blockedText = safetyResult.safeAdvisory
            contextManager.recordCompletedTurn(
                userText = userText,
                assistantText = blockedText,
                intent = contextResolved.effectiveIntent,
                language = contextResolved.effectiveLanguage,
                victimType = contextResolved.activeVictimType,
                nextFollowUp = AwaitingFollowUpType.NONE
            )
            return OfflinePipelineResult(
                displayText = blockedText,
                source = MessageSource.VERIFIED_EMERGENCY,
                citations = listOf("RESQUE-X Medical Safety Guardrail"),
                language = contextResolved.effectiveLanguage,
                intent = contextResolved.effectiveIntent,
                safetyBlocked = true,
                latencyMs = elapsedMs(startNs)
            )
        }

        // Step 2: Semantic RAG retrieval using context-resolved query (handles follow-ups & Malayalam)
        val retrievalQuery = contextResolved.effectiveSearchQuery.ifBlank { userText }
        val retrievedDocs = FirstAidRetriever.search(
            query = retrievalQuery,
            topK = 2,
            minScoreThreshold = 0.20
        )

        // Check if Critical Emergency Action Card applies cleanly (immediate 112 trigger)
        if (safetyResult is SafetyCheckResult.CriticalEmergency) {
            val card = safetyResult.card
            val structured = if (retrievedDocs.isNotEmpty()) {
                GroundedResponseSynthesizer.buildStructuredResponse(
                    nlu = contextResolved.nluResult.copy(language = contextResolved.effectiveLanguage),
                    retrievedDocs = retrievedDocs,
                    activeIntent = contextResolved.effectiveIntent
                )
            } else null

            val cardResponseText = structured?.toDisplayText()
                ?: buildCardSummaryText(card, contextResolved.effectiveLanguage)

            val nextFollowUp = contextManager.inferNextFollowUp(
                intent = contextResolved.effectiveIntent,
                resolvedFromFollowUp = contextResolved.resolvedFromFollowUp
            )
            contextManager.recordCompletedTurn(
                userText = userText,
                assistantText = cardResponseText,
                intent = contextResolved.effectiveIntent,
                language = contextResolved.effectiveLanguage,
                victimType = contextResolved.activeVictimType,
                nextFollowUp = nextFollowUp
            )

            return OfflinePipelineResult(
                displayText = cardResponseText,
                source = MessageSource.VERIFIED_EMERGENCY,
                citations = listOf(card.sourceCitation) + retrievedDocs.map { it.document.sourceName }.distinct(),
                emergencyCard = card,
                structuredResponse = structured,
                language = contextResolved.effectiveLanguage,
                intent = contextResolved.effectiveIntent,
                retrievedDocs = retrievedDocs,
                resolvedFromFollowUp = contextResolved.resolvedFromFollowUp,
                latencyMs = elapsedMs(startNs)
            )
        }

        // Step 3: Build Grounded Bilingual Structured Baseline (also acts as verified safety fallback)
        val nluWithLang = contextResolved.nluResult.copy(language = contextResolved.effectiveLanguage)
        val structuredBaseline = GroundedResponseSynthesizer.buildStructuredResponse(
            nlu = nluWithLang,
            retrievedDocs = retrievedDocs,
            activeIntent = contextResolved.effectiveIntent
        )

        val citations = retrievedDocs.map {
            "${it.document.sourceName} (${it.document.reviewDate})"
        }.distinct().ifEmpty { listOf("RESQUE-X Local Safety Guardrail") }

        var rawGeneratedText: String? = null
        var usedNativeQwen = false

        // Step 4: Invoke Local Qwen SLM ONLY when BOTH native llama.cpp runtime AND GGUF model are active
        val canRunNativeQwen = offlineEngine != null &&
            offlineEngine.isModelLoaded &&
            (offlineEngine !is LlamaCppOfflineQwenEngine || offlineEngine.isNativeRuntimeAvailable)

        if (canRunNativeQwen && retrievedDocs.isNotEmpty()) {
            val groundedPrompt = FirstAidRetriever.buildGroundedPrompt(
                userQuery = userText,
                retrievedDocs = retrievedDocs,
                conversationContextSummary = contextResolved.conversationSummaryForPrompt,
                targetLanguage = contextResolved.effectiveLanguage
            )
            try {
                val chunks = offlineEngine!!.generate(groundedPrompt, maxTokens).toList()
                val joined = chunks.joinToString("").trim()
                if (joined.isNotBlank() && !joined.startsWith("[Inference Error")) {
                    rawGeneratedText = joined
                    usedNativeQwen = true
                }
            } catch (_: Exception) {
                usedNativeQwen = false
            }
        }

        // Step 5: Post-generation Medical Safety Validation
        val finalDisplayText: String
        val finalStructured: StructuredEmergencyResponse?
        val validationFlags: List<String>

        if (usedNativeQwen && rawGeneratedText != null) {
            val safetyCheck = PostGenerationSafetyValidator.validate(
                generatedText = rawGeneratedText,
                nlu = nluWithLang,
                retrievedDocs = retrievedDocs,
                activeIntent = contextResolved.effectiveIntent
            )
            finalDisplayText = safetyCheck.sanitizedText
            finalStructured = if (safetyCheck.isSafe) null else safetyCheck.structuredFallback
            validationFlags = safetyCheck.flaggedReasons
            if (!safetyCheck.isSafe) {
                usedNativeQwen = false
            }
        } else {
            val formatted = structuredBaseline.toDisplayText()
            val selfValidation = PostGenerationSafetyValidator.validate(
                generatedText = formatted,
                nlu = nluWithLang,
                retrievedDocs = retrievedDocs,
                activeIntent = contextResolved.effectiveIntent
            )
            finalDisplayText = selfValidation.sanitizedText
            finalStructured = structuredBaseline
            validationFlags = selfValidation.flaggedReasons
        }

        val finalSource = if (usedNativeQwen) {
            MessageSource.OFFLINE_QWEN
        } else {
            MessageSource.LOCAL_KNOWLEDGE_BASE
        }

        // Step 6: Update Conversation Context State
        val nextFollowUp = contextManager.inferNextFollowUp(
            intent = contextResolved.effectiveIntent,
            resolvedFromFollowUp = contextResolved.resolvedFromFollowUp
        )
        contextManager.recordCompletedTurn(
            userText = userText,
            assistantText = finalDisplayText,
            intent = contextResolved.effectiveIntent,
            language = contextResolved.effectiveLanguage,
            victimType = contextResolved.activeVictimType,
            nextFollowUp = nextFollowUp
        )

        return OfflinePipelineResult(
            displayText = finalDisplayText,
            source = finalSource,
            citations = citations,
            emergencyCard = null,
            structuredResponse = finalStructured,
            language = contextResolved.effectiveLanguage,
            intent = contextResolved.effectiveIntent,
            retrievedDocs = retrievedDocs,
            usedNativeQwen = usedNativeQwen,
            safetyBlocked = false,
            safetyValidationFlags = validationFlags,
            resolvedFromFollowUp = contextResolved.resolvedFromFollowUp,
            latencyMs = elapsedMs(startNs)
        )
    }

    private fun buildCardSummaryText(card: EmergencyActionCard, lang: AppLanguage): String {
        val steps = card.immediateSteps.mapIndexed { idx, s -> "${idx + 1}. $s" }.joinToString("\n")
        return if (lang == AppLanguage.MALAYALAM) {
            "⚠️ ${card.title}\n\nഉടൻ ചെയ്യേണ്ടവ:\n$steps\n\nഅടിയന്തര നമ്പർ: ${card.emergencyNumber}\nഉറവിടം: ${card.sourceCitation}"
        } else {
            "⚠️ ${card.title}\n\nImmediate Steps:\n$steps\n\nEmergency Number: ${card.emergencyNumber}\nSource: ${card.sourceCitation}"
        }
    }

    private fun elapsedMs(startNs: Long): Long = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
}
