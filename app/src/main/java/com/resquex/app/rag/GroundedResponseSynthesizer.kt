package com.resquex.app.rag

import com.resquex.app.model.AppLanguage
import com.resquex.app.model.ConfidenceStatus
import com.resquex.app.model.EmergencyIntent
import com.resquex.app.model.RiskLevel
import com.resquex.app.model.StructuredEmergencyResponse
import com.resquex.app.nlp.FollowUpSignal
import com.resquex.app.nlp.MultilingualNluResult

/**
 * Phase 4, 5, 6, 7 Grounded Bilingual Response Synthesizer.
 * Builds structured, verified emergency guidance from retrieved offline documents
 * (AHA / WHO / IFRC / ERC) and active session context, preserving user language
 * (English or Malayalam) and clearly communicating context limits when unknown.
 */
object GroundedResponseSynthesizer {

    fun buildStructuredResponse(
        nlu: MultilingualNluResult,
        retrievedDocs: List<RetrievalResult>,
        activeIntent: EmergencyIntent = nlu.intent,
        followUpQuestionOverride: String? = null
    ): StructuredEmergencyResponse {
        val lang = if (nlu.language == AppLanguage.MALAYALAM) AppLanguage.MALAYALAM else AppLanguage.ENGLISH
        val isMl = lang == AppLanguage.MALAYALAM

        if (retrievedDocs.isEmpty()) {
            return buildInsufficientContextResponse(lang, activeIntent)
        }

        val primary = retrievedDocs.first().document
        val risk = when {
            activeIntent in setOf(
                EmergencyIntent.CARDIAC_ARREST,
                EmergencyIntent.SEVERE_BLEEDING,
                EmergencyIntent.CHOKING,
                EmergencyIntent.ANAPHYLAXIS,
                EmergencyIntent.STROKE,
                EmergencyIntent.POISONING,
                EmergencyIntent.ELECTRIC_SHOCK,
                EmergencyIntent.SHOCK
            ) -> RiskLevel.HIGH
            nlu.isUrgentOrCritical -> RiskLevel.MEDIUM
            else -> RiskLevel.LOW
        }

        val mlTranslation = if (isMl) MalayalamFirstAidTranslations.byDocId[primary.id] else null

        val sourceCitations = retrievedDocs.map { hit ->
            "${hit.document.sourceName} (${hit.document.id} v${hit.document.version}, rev. ${hit.document.reviewDate})"
        }.distinct()

        val followUpPrompt = followUpQuestionOverride ?: inferContextualFollowUp(activeIntent, nlu.followUpSignal, isMl)

        return if (isMl && mlTranslation != null) {
            StructuredEmergencyResponse(
                language = AppLanguage.MALAYALAM,
                emergencyCategory = primary.category,
                riskLevel = risk,
                emergencyAlert = mlTranslation.emergencyAlertMl,
                immediateActions = mlTranslation.immediateActionsMl,
                steps = mlTranslation.stepsMl,
                warnings = mlTranslation.warningsMl,
                whenToSeekHelp = mlTranslation.whenToSeekHelpMl,
                sources = sourceCitations,
                confidenceStatus = ConfidenceStatus.VERIFIED_CONTEXT_AVAILABLE,
                followUpPrompt = followUpPrompt
            )
        } else {
            val alert = if (risk == RiskLevel.HIGH) {
                "Potentially life-threatening ${primary.category}. Prioritize scene safety and call 112 immediately."
            } else {
                null
            }
            val immediate = primary.steps.take(2)
            val remainingSteps = if (primary.steps.size > 2) primary.steps.drop(2) else primary.steps

            StructuredEmergencyResponse(
                language = lang,
                emergencyCategory = primary.category,
                riskLevel = risk,
                emergencyAlert = alert,
                immediateActions = immediate,
                steps = remainingSteps,
                warnings = primary.warnings,
                whenToSeekHelp = primary.whenToCallAmbulance,
                sources = sourceCitations,
                confidenceStatus = ConfidenceStatus.VERIFIED_CONTEXT_AVAILABLE,
                followUpPrompt = followUpPrompt
            )
        }
    }

    fun buildFollowUpConfirmationPrompt(intent: EmergencyIntent, isMalayalam: Boolean): String? =
        inferContextualFollowUp(intent, FollowUpSignal.NONE, isMalayalam)

    private fun inferContextualFollowUp(
        intent: EmergencyIntent,
        signal: FollowUpSignal,
        isMl: Boolean
    ): String? {
        if (signal != FollowUpSignal.NONE) return null
        return when (intent) {
            EmergencyIntent.UNCONSCIOUSNESS -> if (isMl) {
                "തുടർപരിശോധന: വ്യക്തി ഇപ്പോൾ സാധാരണയായി ശ്വസിക്കുന്നുണ്ടോ? ('അതെ' അല്ലെങ്കിൽ 'അല്ല' എന്ന് മറുപടി നൽകുക)"
            } else {
                "Follow-up check: Is the person breathing normally right now? (Reply 'Yes' or 'No')"
            }
            EmergencyIntent.SEVERE_BLEEDING -> if (isMl) {
                "തുടർപരിശോധന: അമർത്തിപ്പിടിച്ചിട്ടും രക്തസ്രാവം തുടരുന്നുണ്ടോ?"
            } else {
                "Follow-up check: Is the bleeding still soaking through despite firm direct pressure?"
            }
            EmergencyIntent.CHOKING -> if (isMl) {
                "തുടർപരിശോധന: രോഗിക്ക് ചുമയ്ക്കാനോ സംസാരിക്കാനോ കഴിയുന്നുണ്ടോ? (അല്ലെങ്കിൽ കുഞ്ഞാണോ?)"
            } else {
                "Follow-up check: Can the person cough/speak, or is the casualty an infant under 1 year?"
            }
            else -> null
        }
    }

    private fun buildInsufficientContextResponse(
        language: AppLanguage,
        intent: EmergencyIntent
    ): StructuredEmergencyResponse {
        val isMl = language == AppLanguage.MALAYALAM
        return if (isMl) {
            StructuredEmergencyResponse(
                language = AppLanguage.MALAYALAM,
                emergencyCategory = intent.labelMl,
                riskLevel = RiskLevel.LOW,
                emergencyAlert = null,
                immediateActions = listOf(
                    "ഈ ചോദ്യത്തിന് കൃത്യമായി യോജിക്കുന്ന പ്രാദേശിക മെഡിക്കൽ രേഖകൾ ഇപ്പോൾ ഓഫ്‌ലൈൻ ഡാറ്റാബേസിൽ കണ്ടെത്തിയില്ല."
                ),
                steps = listOf(
                    "അപകടാവസ്ഥയാണെങ്കിൽ (ബോധക്ഷയം, അമിത രക്തസ്രാവം, ശ്വാസതടസ്സം, നെഞ്ചുവേദന) ഒട്ടും വൈകാതെ 112-ൽ വിളിക്കുക.",
                    "വ്യക്തമായ ലക്ഷണങ്ങൾ (ഉദാ: പൊള്ളൽ, അപസ്മാരം, പാമ്പുകടി, ശ്വാസംമുട്ടൽ) ഉൾപ്പെടുത്തി വീണ്ടും ചോദിക്കുക."
                ),
                warnings = listOf(
                    "സ്ഥിരീകരിക്കാത്ത വൈദ്യോപദേശങ്ങളോ മരുന്നുകളുടെ അളവുകളോ RESQUE-X സ്വന്തമായി നിർമ്മിക്കുന്നില്ല."
                ),
                whenToSeekHelp = listOf("അടിയന്തര ലക്ഷണങ്ങൾ കണ്ടാലുടൻ 112-ൽ ബന്ധപ്പെടുക."),
                sources = listOf("RESQUE-X Local Safety Guardrail (Insufficient Offline Match)"),
                confidenceStatus = ConfidenceStatus.INSUFFICIENT_CONTEXT
            )
        } else {
            StructuredEmergencyResponse(
                language = language,
                emergencyCategory = intent.labelEn,
                riskLevel = RiskLevel.LOW,
                emergencyAlert = null,
                immediateActions = listOf(
                    "I could not find a verified offline first-aid protocol that closely matches that query, so I will not invent medical instructions."
                ),
                steps = listOf(
                    "If anyone is unresponsive, bleeding heavily, struggling to breathe, or having chest pain, call 112 immediately.",
                    "Try rephrasing with key symptoms (for example: unconscious, choking, severe bleeding, burn, poisoning, seizure, or snake bite)."
                ),
                warnings = listOf(
                    "RESQUE-X never guesses unverified medical guidance or medication dosages."
                ),
                whenToSeekHelp = listOf("Call 112 whenever life-threatening symptoms are present."),
                sources = listOf("RESQUE-X Local Safety Guardrail (Insufficient Offline Match)"),
                confidenceStatus = ConfidenceStatus.INSUFFICIENT_CONTEXT
            )
        }
    }
}
