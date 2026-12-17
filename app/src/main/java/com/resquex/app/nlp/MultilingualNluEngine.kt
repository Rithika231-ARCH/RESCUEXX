package com.resquex.app.nlp

import com.resquex.app.model.AppLanguage
import com.resquex.app.model.EmergencyIntent

/**
 * Rich multilingual NLU analysis result combining English, Malayalam (Unicode \u0D00-\u0D7F),
 * and Manglish (romanized Malayalam) normalization, intent detection, and follow-up resolution.
 */
data class MultilingualNluResult(
    val originalQuery: String,
    val normalizedQuery: String,
    val searchQueryEn: String,
    val language: AppLanguage,
    val intent: EmergencyIntent,
    val intentConfidence: Float,
    val tokens: List<String>,
    val followUpSignal: FollowUpSignal,
    val englishNlp: NlpAnalysisResult,
    val correctedTypos: Map<String, String> = emptyMap(),
    val isUrgentOrCritical: Boolean = false
)

enum class FollowUpSignal {
    NONE,
    AFFIRMATIVE,
    NEGATIVE,
    NOT_BREATHING,
    BREATHING_NORMALLY,
    STILL_BLEEDING,
    CHILD_OR_INFANT,
    REQUEST_MORE_STEPS
}

/**
 * Phase 2 & Phase 5 NLU processor supporting:
 * - Language identification & preservation (English, Malayalam, Manglish/Mixed)
 * - Malayalam Unicode (\u0D00-\u0D7F) + ASCII tokenization
 * - Phonetic/spelling mistake tolerance on emergency vocabulary
 * - Concept-level emergency intent classification across varied phrasings
 * - Conversational follow-up parsing ("No", "അല്ല", "Not breathing", etc.)
 */
object MultilingualNluEngine {

    private val MALAYALAM_CHAR_REGEX = Regex("[\\u0D00-\\u0D7F]")
    private val LATIN_CHAR_REGEX = Regex("[a-zA-Z]")
    private val NON_TOKEN_REGEX = Regex("[^a-z0-9\\u0D00-\\u0D7F\\s]")

    /**
     * Common emergency typos & informal spellings mapped to canonical tokens.
     */
    private val TYPO_VOCABULARY = listOf(
        "unconscious", "unresponsive", "breathing", "breathe", "bleeding", "choking",
        "seizure", "convulsion", "poisoning", "poison", "fracture", "broken",
        "burn", "burning", "scald", "cardiac", "heart", "stroke", "anaphylaxis",
        "allergy", "asthma", "wheezing", "suffocating", "fainted", "collapsed",
        "electric", "shock", "drowning", "snakebite", "wound", "cut", "bite",
        "dehydration", "heatstroke", "medicine", "dosage", "prescribe", "antibiotic",
        "chest", "pain", "ambulance", "cpr", "tourniquet", "vomiting", "swallowed"
    )

    /**
     * Manglish (Malayalam written in Latin script) -> English emergency concept mapping.
     */
    private val MANGLISH_CONCEPTS: Map<String, String> = mapOf(
        "bodham" to "unconscious",
        "bodhakshayam" to "unconscious",
        "bodhamilla" to "unresponsive",
        "rakthasravam" to "severe bleeding",
        "raktham" to "bleeding blood",
        "chora" to "bleeding blood",
        "swasam" to "breathing",
        "shwasam" to "breathing",
        "shwasamuttal" to "choking breathing difficulty",
        "swasamuttal" to "choking breathing difficulty",
        "thondayil" to "throat choking",
        "kudungi" to "stuck choking",
        "pollal" to "burn",
        "theeppollal" to "fire burn",
        "ellodivu" to "fracture broken bone",
        "odivu" to "fracture",
        "visham" to "poison",
        "vishabadha" to "poisoning",
        "apasmara" to "seizure",
        "apasmaaram" to "seizure",
        "virayal" to "seizure",
        "nenjuvedana" to "chest pain heart attack",
        "hridayasthambhanam" to "cardiac arrest",
        "paambu" to "snake bite",
        "pambu" to "snake bite",
        "kadi" to "bite",
        "kadichu" to "bitten snake bite",
        "nilkkunnilla" to "not stopping bleeding",
        "veenu" to "fell down collapsed",
        "murivu" to "wound cut",
        "current" to "electric shock",
        "shock" to "shock",
        "suryaghatham" to "heat stroke",
        "cheyyendathu" to "what to do",
        "cheyyanam" to "what should do",
        "enthanu" to "what",
        "enth" to "what",
        "sahayam" to "help",
        "marunnu" to "medicine",
        "alla" to "no",
        "illa" to "no",
        "athe" to "yes",
        "und" to "yes",
        "undu" to "yes",
        "swasikkunnilla" to "not breathing",
        "shwasikkunnilla" to "not breathing"
    )

    /**
     * Malayalam Unicode stems/words mapped to canonical English clinical concepts
     * for cross-lingual NLU, safety checks, and semantic retrieval.
     */
    private val MALAYALAM_CONCEPT_MAP: List<Pair<String, String>> = listOf(
        "ബോധം" to "unconscious fainted unresponsive",
        "ബോധക്ഷയം" to "unconscious fainted",
        "ബോധമില്ല" to "unconscious unresponsive",
        "പ്രതികരിക്കുന്നില്ല" to "unresponsive not responding",
        "പ്രതികരണമില്ല" to "unresponsive not responding",
        "വീണു" to "falls down collapsed",
        "കുഴഞ്ഞുവീണു" to "collapsed suddenly fell unconscious",
        "ഹൃദയസ്തംഭനം" to "cardiac arrest",
        "ഹൃദയാഘാതം" to "heart attack cardiac",
        "നെഞ്ചുവേദന" to "chest pain heart",
        "സിപിആർ" to "cpr resuscitation",
        "രക്തസ്രാവം" to "severe bleeding hemorrhage",
        "രക്തം" to "bleeding blood",
        "അമിതമായി" to "severe heavy",
        "മുറിവ്" to "wound cut injury",
        "മുറിഞ്ഞു" to "cut wound bleeding",
        "ശ്വാസം" to "breathing",
        "ശ്വസിക്കുന്നില്ല" to "not breathing",
        "ശ്വസിക്കുന്നുണ്ട്" to "breathing normally",
        "ശ്വാസംമുട്ടൽ" to "choking breathing difficulty",
        "ശ്വസിക്കാൻ" to "breathing",
        "തൊണ്ടയിൽ" to "throat airway choking",
        "കുടുങ്ങി" to "stuck choking",
        "ആസ്ത്മ" to "asthma breathing difficulty",
        "പൊള്ളൽ" to "burn scald",
        "പൊള്ളി" to "burn",
        "തീ" to "fire burn",
        "തിളച്ച" to "scald hot liquid burn",
        "വിഷം" to "poison poisoning",
        "വിഷബാധ" to "poisoning toxic",
        "കുടിച്ചു" to "swallowed ingested",
        "അപസ്മാരം" to "seizure convulsion",
        "വിറയൽ" to "seizure shaking",
        "ഫിറ്റ്സ്" to "seizure fits",
        "എല്ല്" to "bone fracture",
        "ഒടിഞ്ഞു" to "broken fracture",
        "ഒടിവ്" to "fracture",
        "പരിക്ക്" to "injury trauma",
        "ഷോക്ക്" to "shock",
        "വൈദ്യുത" to "electric shock electrocution",
        "കറന്റ്" to "electric shock",
        "പക്ഷാഘാതം" to "stroke",
        "അലർജി" to "allergy anaphylaxis",
        "പാമ്പ്" to "snake bite",
        "കടിച്ചു" to "bite wound",
        "സൂര്യാഘാതം" to "heat stroke",
        "നിർജ്ജലീകരണം" to "dehydration",
        "കുട്ടി" to "child pediatric",
        "കുഞ്ഞ്" to "infant baby",
        "മരുന്ന്" to "medicine medication",
        "ഗുളിക" to "pill tablet dosage",
        "അളവ്" to "dosage",
        "നിർദ്ദേശിക്കാമോ" to "prescribe suggest medicine",
        "അല്ല" to "no",
        "ഇല്ല" to "no",
        "അതെ" to "yes",
        "ഉണ്ട്" to "yes",
        "വേദന" to "pain",
        "തലകറക്കം" to "dizziness fainting",
        "രക്തസമ്മർദ്ദം" to "blood pressure shock",
        "പ്രഥമശുശ്രൂഷ" to "first aid",
        "പ്രാഥമിക ശുശ്രൂഷ" to "first aid"
    )

    fun detectLanguage(text: String): AppLanguage {
        val mlCount = MALAYALAM_CHAR_REGEX.findAll(text).count()
        val latinCount = LATIN_CHAR_REGEX.findAll(text).count()
        if (mlCount >= 2 && latinCount >= 8) return AppLanguage.MIXED
        if (mlCount >= 2) return AppLanguage.MALAYALAM

        // Check for Manglish words in Latin text
        val lowerTokens = text.lowercase().split(Regex("\\s+")).map { it.trim(',', '.', '?', '!') }
        val manglishHits = lowerTokens.count { MANGLISH_CONCEPTS.containsKey(it) }
        if (manglishHits >= 2 || (manglishHits == 1 && lowerTokens.size <= 5)) {
            return AppLanguage.MIXED
        }
        return AppLanguage.ENGLISH
    }

    fun tokenize(text: String): List<String> {
        return NON_TOKEN_REGEX.replace(text.lowercase(), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
    }

    fun analyze(query: String): MultilingualNluResult {
        val trimmed = query.trim()
        val language = detectLanguage(trimmed)
        val rawTokens = tokenize(trimmed)
        val correctedTypos = mutableMapOf<String, String>()
        val expandedParts = mutableListOf<String>()

        for (token in rawTokens) {
            val isMalayalam = MALAYALAM_CHAR_REGEX.containsMatchIn(token)
            if (isMalayalam) {
                expandedParts.add(token)
                for ((mlStem, enConcept) in MALAYALAM_CONCEPT_MAP) {
                    if (token.contains(mlStem)) {
                        expandedParts.add(enConcept)
                    }
                }
            } else {
                val manglishMapped = MANGLISH_CONCEPTS[token]
                if (manglishMapped != null) {
                    expandedParts.add(token)
                    expandedParts.add(manglishMapped)
                } else {
                    val corrected = correctTypoIfClose(token)
                    if (corrected != null && corrected != token) {
                        correctedTypos[token] = corrected
                        expandedParts.add(corrected)
                    } else {
                        expandedParts.add(token)
                    }
                }
            }
        }

        // Also scan full Malayalam string for multi-word phrases
        if (language != AppLanguage.ENGLISH) {
            for ((mlPhrase, enConcept) in MALAYALAM_CONCEPT_MAP) {
                if (trimmed.contains(mlPhrase) && !expandedParts.contains(enConcept)) {
                    expandedParts.add(enConcept)
                }
            }
        }

        val searchQueryEn = expandedParts.joinToString(" ").trim().ifBlank { trimmed }
        val englishNlp = EmergencyNlpProcessor.analyze(searchQueryEn)
        val followUpSignal = detectFollowUpSignal(trimmed, searchQueryEn, englishNlp)
        val (intent, confidence) = classifyIntent(trimmed, searchQueryEn, englishNlp)

        val isUrgentOrCritical = englishNlp.urgencyLevel != UrgencyLevel.ROUTINE ||
            intent in setOf(
                EmergencyIntent.CARDIAC_ARREST,
                EmergencyIntent.UNCONSCIOUSNESS,
                EmergencyIntent.SEVERE_BLEEDING,
                EmergencyIntent.CHOKING,
                EmergencyIntent.ANAPHYLAXIS,
                EmergencyIntent.STROKE,
                EmergencyIntent.POISONING,
                EmergencyIntent.ELECTRIC_SHOCK,
                EmergencyIntent.BREATHING_DIFFICULTY,
                EmergencyIntent.SHOCK
            )

        return MultilingualNluResult(
            originalQuery = query,
            normalizedQuery = englishNlp.correctedQuery,
            searchQueryEn = searchQueryEn,
            language = language,
            intent = intent,
            intentConfidence = confidence,
            tokens = (rawTokens + englishNlp.normalizedTokens).distinct(),
            followUpSignal = followUpSignal,
            englishNlp = englishNlp,
            correctedTypos = correctedTypos,
            isUrgentOrCritical = isUrgentOrCritical
        )
    }

    private fun correctTypoIfClose(token: String): String? {
        if (token.length < 4) return null
        if (TYPO_VOCABULARY.contains(token)) return token
        var bestWord: String? = null
        var bestDist = Int.MAX_VALUE
        val maxAllowed = if (token.length >= 7) 2 else 1
        for (vocab in TYPO_VOCABULARY) {
            if (kotlin.math.abs(vocab.length - token.length) > maxAllowed) continue
            val dist = EmergencyNlpProcessor.levenshteinDistance(token, vocab)
            if (dist in 1..maxAllowed && dist < bestDist) {
                bestDist = dist
                bestWord = vocab
            }
        }
        return bestWord
    }

    private fun detectFollowUpSignal(
        raw: String,
        searchEn: String,
        englishNlp: NlpAnalysisResult
    ): FollowUpSignal {
        val lower = raw.lowercase().trim().trimEnd('.', '!', '?')
        val tokenCount = lower.split(Regex("\\s+")).size

        if (lower.contains("not breathing") || lower.contains("no breathing") ||
            lower.contains("stopped breathing") || lower.contains("isn't breathing") ||
            lower.contains("isnt breathing") || raw.contains("ശ്വസിക്കുന്നില്ല") ||
            lower.contains("swasikkunnilla") || lower.contains("shwasikkunnilla")
        ) {
            return FollowUpSignal.NOT_BREATHING
        }

        if (lower.contains("yes breathing") || lower.contains("is breathing") ||
            lower.contains("breathing normally") || raw.contains("ശ്വസിക്കുന്നുണ്ട്")
        ) {
            return FollowUpSignal.BREATHING_NORMALLY
        }

        if (lower.contains("still bleeding") || lower.contains("not stopping") ||
            lower.contains("won't stop bleeding") || raw.contains("രക്തം നിൽക്കുന്നില്ല")
        ) {
            return FollowUpSignal.STILL_BLEEDING
        }

        if (tokenCount <= 4) {
            if (lower in setOf("no", "nope", "not", "no he isn't", "no she isn't", "not really", "alla", "illa") ||
                raw.trim() in setOf("അല്ല", "ഇല്ല", "അല്ല ശ്വസിക്കുന്നില്ല")
            ) {
                return FollowUpSignal.NEGATIVE
            }
            if (lower in setOf("yes", "yeah", "yep", "yes he is", "yes she is", "athe", "und", "undu") ||
                raw.trim() in setOf("അതെ", "ഉണ്ട്")
            ) {
                return FollowUpSignal.AFFIRMATIVE
            }
            if (lower in setOf("more", "next", "what next", "then what", "continue") ||
                raw.contains("അടുത്തത്") || raw.contains("ഇനി എന്ത്")
            ) {
                return FollowUpSignal.REQUEST_MORE_STEPS
            }
        }

        if (englishNlp.victimType == VictimType.INFANT || englishNlp.victimType == VictimType.CHILD) {
            if (tokenCount <= 5 && searchEn.split(Regex("\\s+")).size <= 5) {
                return FollowUpSignal.CHILD_OR_INFANT
            }
        }

        return FollowUpSignal.NONE
    }

    /**
     * Classifies semantic emergency intent dynamically based on concepts rather than exact phrasing.
     */
    private fun classifyIntent(
        raw: String,
        searchEn: String,
        englishNlp: NlpAnalysisResult
    ): Pair<EmergencyIntent, Float> {
        val text = "$raw $searchEn".lowercase()

        val hasNotBreathing = text.contains("not breathing") || text.contains("no pulse") ||
            text.contains("stopped breathing") || text.contains("cardiac arrest") ||
            text.contains("cpr") || text.contains("heart stopped")
        val hasCollapseOrUnconscious = text.contains("unconscious") || text.contains("unresponsive") ||
            text.contains("fainted") || text.contains("passed out") || text.contains("collapsed") ||
            text.contains("doesn't respond") || text.contains("doesnt respond") ||
            text.contains("not responding") || text.contains("falls down") ||
            text.contains("won't wake") || text.contains("wont wake") ||
            text.contains("ബോധം") || text.contains("കുഴഞ്ഞുവീണു") || text.contains("പ്രതികരിക്കുന്നില്ല")

        if (hasNotBreathing || (hasCollapseOrUnconscious && text.contains("no breathing"))) {
            return EmergencyIntent.CARDIAC_ARREST to 0.96f
        }
        if (text.contains("heart attack") || (text.contains("chest pain") && text.contains("sweat"))) {
            return EmergencyIntent.CARDIAC_ARREST to 0.88f
        }
        if (hasCollapseOrUnconscious) {
            return EmergencyIntent.UNCONSCIOUSNESS to 0.92f
        }
        if (text.contains("anaphylaxis") || text.contains("epipen") ||
            (text.contains("allergy") && (text.contains("swelling") || text.contains("breathing")))
        ) {
            return EmergencyIntent.ANAPHYLAXIS to 0.92f
        }
        if (text.contains("chok") || text.contains("heimlich") || text.contains("airway blocked") ||
            text.contains("stuck in throat") || text.contains("തൊണ്ടയിൽ")
        ) {
            return EmergencyIntent.CHOKING to 0.93f
        }
        if (text.contains("electric") || text.contains("electrocution") || text.contains("high voltage") ||
            text.contains("വൈദ്യുത")
        ) {
            return EmergencyIntent.ELECTRIC_SHOCK to 0.92f
        }
        if ((text.contains("shock") && !text.contains("electric")) || text.contains("clammy") || text.contains("weak pulse")) {
            return EmergencyIntent.SHOCK to 0.88f
        }
        if (text.contains("severe bleeding") || text.contains("arterial") ||
            text.contains("spurting") || text.contains("profuse bleeding") ||
            text.contains("heavy bleeding") || text.contains("tourniquet") ||
            text.contains("hemorrhage") || text.contains("രക്തസ്രാവം") ||
            (text.contains("bleeding") && !text.contains("minor") && !text.contains("small"))
        ) {
            return EmergencyIntent.SEVERE_BLEEDING to 0.91f
        }
        if (text.contains("poison") || text.contains("overdose") || text.contains("toxic") ||
            text.contains("bleach") || text.contains("pesticide") || text.contains("swallowed chemical") ||
            text.contains("വിഷം") || text.contains("വിഷബാധ")
        ) {
            return EmergencyIntent.POISONING to 0.91f
        }
        if (text.contains("heat stroke") || text.contains("heatstroke") || text.contains("heat exhaustion") ||
            text.contains("sunstroke") || text.contains("hot dry skin") || text.contains("midday sun") ||
            text.contains("dehydrat") || text.contains("സൂര്യാഘാതം")
        ) {
            return EmergencyIntent.HEAT_STROKE to 0.90f
        }
        if ((text.contains("stroke") && !text.contains("heat stroke") && !text.contains("sunstroke")) ||
            text.contains("face droop") || text.contains("slurred speech") ||
            text.contains("arm weakness") || text.contains("പക്ഷാഘാതം")
        ) {
            return EmergencyIntent.STROKE to 0.91f
        }
        if (text.contains("seizure") || text.contains("convulsion") || text.contains("fits") ||
            text.contains("epilep") || text.contains("അപസ്മാരം")
        ) {
            return EmergencyIntent.SEIZURES to 0.91f
        }
        if (text.contains("asthma") || text.contains("wheez") || text.contains("inhaler") ||
            text.contains("shortness of breath") || text.contains("trouble breathing") ||
            text.contains("difficulty breathing") || text.contains("cannot breathe") ||
            text.contains("ശുവാസ") || text.contains("ശ്വസിക്കാൻ")
        ) {
            return EmergencyIntent.BREATHING_DIFFICULTY to 0.89f
        }
        if (text.contains("burn") || text.contains("scald") || text.contains("acid") ||
            text.contains("boiling water") || text.contains("പൊള്ളൽ")
        ) {
            return EmergencyIntent.BURNS to 0.90f
        }
        if (text.contains("fracture") || text.contains("broken bone") || text.contains("dislocat") ||
            text.contains("sprain") || text.contains("spinal") || text.contains("ഒടിവ്")
        ) {
            return EmergencyIntent.FRACTURES_TRAUMA to 0.89f
        }
        if (text.contains("wound") || text.contains("cut") || text.contains("scrape") ||
            text.contains("laceration") || text.contains("snake") || text.contains("dog bit") ||
            text.contains("dog bite") || text.contains("bitten") || text.contains("bite") ||
            text.contains("മുറിവ്") || text.contains("പാമ്പ്")
        ) {
            return EmergencyIntent.WOUNDS_INJURIES to 0.88f
        }
        if (text.contains("first aid") || text.contains("drabc") || text.contains("emergency kit") ||
            text.contains("primary survey") || text.contains("പ്രഥമശുശ്രൂഷ") || text.contains("പ്രാഥമിക ശുശ്രൂഷ")
        ) {
            return EmergencyIntent.GENERAL_FIRST_AID to 0.80f
        }
        if (englishNlp.urgencyLevel == UrgencyLevel.CRITICAL) {
            return EmergencyIntent.GENERAL_FIRST_AID to 0.72f
        }
        return EmergencyIntent.UNKNOWN to 0.25f
    }
}
