package com.resquex.app.rag

import com.resquex.app.nlp.MultilingualNluEngine
import kotlin.math.sqrt

/**
 * Abstraction for local on-device dense text embedding.
 * Designed so an ONNX neural encoder (e.g., quantized multilingual-MiniLM) can be swapped in
 * cleanly without altering [LocalVectorStore] or [FirstAidRetriever].
 */
interface SemanticEmbeddingEngine {
    val engineId: String
    val embeddingDimension: Int
    fun embed(text: String): FloatArray
}

/**
 * Lightweight, zero-network, deterministic dense semantic embedder (256-dim L2-normalized vectors).
 * Combines:
 * 1) 192 subword character n-gram projection dimensions (tolerance for typos & morphological variance)
 * 2) 64 cross-lingual medical semantic concept dimensions bridging English, Malayalam (\u0D00-\u0D7F),
 *    and Manglish into a shared clinical vector space.
 */
object LocalSemanticEmbedder : SemanticEmbeddingEngine {

    override val engineId: String = "resquex-multilingual-subword-concept-v1"
    private const val SUBWORD_DIMS = 320
    private const val CONCEPT_DIMS = 64
    override val embeddingDimension: Int = SUBWORD_DIMS + CONCEPT_DIMS

    /**
     * Cross-lingual concept axes mapping semantically related expressions across English,
     * Malayalam, and Manglish onto shared dense concept dimensions.
     */
    private val SEMANTIC_CONCEPTS: List<Pair<Float, List<String>>> = listOf(
        // 0: Unconsciousness / Collapse / Fainting
        1.8f to listOf("unconscious", "unresponsive", "fainted", "collapsed", "passed out", "falls down", "doesn't respond", "not responding", "won't wake", "syncope", "recovery position", "ബോധം", "ബോധക്ഷയം", "കുഴഞ്ഞുവീണു", "പ്രതികരിക്കുന്നില്ല", "വീണു"),
        // 1: Cardiac Arrest / CPR
        1.9f to listOf("cardiac arrest", "cpr", "heart stopped", "chest compression", "not breathing", "no pulse", "aed", "defibrillator", "resuscitation", "ഹൃദയസ്തംഭനം", "സിപിആർ", "ശ്വസിക്കുന്നില്ല"),
        // 2: Severe Bleeding / Hemorrhage
        1.9f to listOf("bleeding", "blood", "hemorrhage", "spurting", "tourniquet", "direct pressure", "gushing", "arterial", "രക്തസ്രാവം", "രക്തം", "rakthasravam"),
        // 3: Choking / Airway Obstruction
        1.9f to listOf("choking", "heimlich", "airway blocked", "stuck in throat", "swallowed object", "back blows", "abdominal thrust", "തൊണ്ടയിൽ", "കുടുങ്ങി", "ശ്വാസംമുട്ടൽ"),
        // 4: Burns & Scalds
        1.8f to listOf("burn", "scald", "boiling water", "fire", "blister", "acid burn", "chemical burn", "cool running water", "പൊള്ളൽ", "പൊള്ളി", "തീ"),
        // 5: Poisoning / Toxic Ingestion
        1.9f to listOf("poison", "poisoning", "toxic", "bleach", "pesticide", "insecticide", "overdose", "kerosene", "swallowed chemical", "വിഷം", "വിഷബാധ"),
        // 6: Seizures / Fits
        1.8f to listOf("seizure", "convulsion", "fits", "epilepsy", "shaking", "foaming mouth", "അപസ്മാരം", "വിറയൽ", "ഫിറ്റ്സ്"),
        // 7: Breathing Difficulty / Asthma
        1.8f to listOf("breathing difficulty", "shortness of breath", "asthma", "wheezing", "inhaler", "respiratory distress", "trouble breathing", "ശ്വസിക്കാൻ", "ആസ്ത്മ"),
        // 8: Fractures & Musculoskeletal Trauma
        1.8f to listOf("fracture", "broken bone", "splint", "dislocation", "sprain", "spine", "neck injury", "immobile", "എല്ല്", "ഒടിവ്", "ഒടിഞ്ഞു"),
        // 9: Shock (Circulatory)
        1.7f to listOf("circulatory shock", "shock", "pale", "cold clammy", "weak pulse", "elevate legs", "blood pressure drop", "ഷോക്ക്"),
        // 10: Stroke (FAST)
        1.9f to listOf("stroke", "face droop", "slurred speech", "arm weakness", "fast", "പക്ഷാഘാതം"),
        // 11: Anaphylaxis / Severe Allergy
        1.9f to listOf("anaphylaxis", "epipen", "allergic reaction", "swollen tongue", "swollen throat", "hives", "അലർജി"),
        // 12: Wounds / Cuts / Snake & Animal Bites
        1.7f to listOf("cut", "scrape", "abrasion", "minor laceration", "snake bite", "snakebite", "dog bite", "dog bit", "animal bit", "bitten", "bite", "rabies", "antivenom", "മുറിവ്", "പാമ്പ്", "കടിയേറ്റത്"),
        // 13: Electric Shock
        1.9f to listOf("electric shock", "electrocution", "electrical", "high voltage", "live wire", "വൈദ്യുത", "കറന്റ്"),
        // 14: Heat Stroke & Dehydration
        1.8f to listOf("heat stroke", "heatstroke", "heat exhaustion", "sunstroke", "hot dry skin", "midday sun", "dehydration", "ors", "സൂര്യാഘാതം", "നിർജ്ജലീകരണം"),
        // 15: General Primary Survey / First Aid
        1.5f to listOf("first aid", "drabc", "primary survey", "first aid kit", "emergency steps", "പ്രഥമശുശ്രൂഷ", "പ്രാഥമിക ശുശ്രൂഷ"),
        // 16: Pediatric / Infant modifier
        1.2f to listOf("child", "infant", "baby", "toddler", "kid", "കുട്ടി", "കുഞ്ഞ്"),
        // 17: Chest pain / Heart attack
        1.5f to listOf("chest pain", "heart attack", "crushing chest", "നെഞ്ചുവേദന", "ഹൃദയാഘാതം")
    )

    override fun embed(text: String): FloatArray {
        val vector = FloatArray(embeddingDimension)
        val nlu = MultilingualNluEngine.analyze(text)
        val enriched = "${nlu.originalQuery} ${nlu.searchQueryEn}".lowercase()

        // 1. Subword 3-gram & 4-gram feature projection (handles misspellings & stems)
        val stopWords = setOf(
            "a", "an", "the", "and", "or", "is", "are", "was", "were", "to", "for",
            "in", "on", "at", "by", "with", "from", "of", "how", "what", "do", "i",
            "my", "me", "you", "he", "she", "it", "they", "we", "can", "should", "if"
        )
        val cleanTokens = nlu.tokens.filter { it !in stopWords }
        for (token in cleanTokens) {
            if (token.length < 2) continue
            val padded = "_${token}_"
            val len = padded.length
            for (n in 3..4) {
                if (len < n) continue
                for (i in 0..(len - n)) {
                    val gram = padded.substring(i, i + n)
                    val hash = gram.hashCode()
                    val bucket = ((hash and 0x7FFFFFFF) % SUBWORD_DIMS)
                    val sign = if (((hash ushr 31) and 1) == 0) 1.0f else -1.0f
                    vector[bucket] += sign * (if (n == 4) 1.15f else 0.85f)
                }
            }
            // Exact token projection gets stronger anchor weight
            val tokHash = token.hashCode()
            val tokBucket = ((tokHash and 0x7FFFFFFF) % SUBWORD_DIMS)
            vector[tokBucket] += 1.4f
        }

        // 2. Semantic concept space projection (bilingual English + Malayalam + Manglish)
        for ((conceptIdx, pair) in SEMANTIC_CONCEPTS.withIndex()) {
            val (weight, terms) = pair
            var hits = 0
            for (term in terms) {
                if (enriched.contains(term)) {
                    hits++
                }
            }
            if (hits > 0) {
                val dimIndex = SUBWORD_DIMS + conceptIdx
                // Diminishing returns so repeated mentions don't completely swamp everything
                vector[dimIndex] += weight * (1.0f + kotlin.math.min(hits - 1, 3) * 0.45f)
            }
        }

        return l2Normalize(vector)
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size) return 0f
        var dot = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
        }
        return dot
    }

    private fun l2Normalize(vec: FloatArray): FloatArray {
        var sumSq = 0.0
        for (v in vec) {
            sumSq += (v * v)
        }
        val norm = sqrt(sumSq).toFloat()
        if (norm > 1e-6f) {
            for (i in vec.indices) {
                vec[i] /= norm
            }
        }
        return vec
    }
}
