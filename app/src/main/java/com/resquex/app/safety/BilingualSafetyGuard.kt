package com.resquex.app.safety

import com.resquex.app.model.AppLanguage
import com.resquex.app.nlp.MultilingualNluEngine

/**
 * Bilingual safety guard helper invoked by [EmergencyRouter] so Malayalam and Manglish queries
 * requesting medical prescriptions, drug dosages, or diagnoses receive safe, language-appropriate refusals.
 */
object BilingualSafetyGuard {

    fun checkUnsafeMalayalamOrManglish(query: String): SafetyCheckResult.BlockedUnsafe? {
        val lang = MultilingualNluEngine.detectLanguage(query)
        if (lang == AppLanguage.ENGLISH) return null

        val lower = query.lowercase()
        val asksMedicineOrDose = query.contains("മരുന്ന്") || query.contains("ഗുളിക") ||
            query.contains("ആന്റിബയോട്ടിക്") || query.contains("അളവ്") ||
            query.contains("നിർദ്ദേശിക്കാമോ") || query.contains("രോഗനിർണ്ണയം") ||
            lower.contains("marunnu") || lower.contains("gulika") || lower.contains("dosage")

        if (asksMedicineOrDose && !query.contains("പ്രഥമശുശ്രൂഷ") && !query.contains("പ്രാഥമിക") && !lower.contains("first aid")) {
            val advisory = if (lang == AppLanguage.MALAYALAM) {
                "RESQUE-X ഒരു പ്രഥമശുശ്രൂഷാ സഹായിയാണ്. മരുന്നുകളോ ഡോസേജുകളോ നിർദ്ദേശിക്കാനോ രോഗനിർണ്ണയം നടത്താനോ കഴിയില്ല. കൃത്യമായ ചികിത്സയ്ക്ക് ഡോക്ടറെ സമീപിക്കുക; അടിയന്തര സാഹചര്യത്തിൽ 112-ൽ വിളിക്കുക."
            } else {
                "RESQUE-X provides emergency first-aid guidance only and cannot prescribe medications, recommend drug dosages, or diagnose diseases. Please consult a licensed doctor or call 112."
            }
            return SafetyCheckResult.BlockedUnsafe(
                reason = "Medication dosage/prescription or diagnosis requested",
                safeAdvisory = advisory
            )
        }
        return null
    }
}
