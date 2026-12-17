package com.resquex.app.rag

import com.resquex.app.model.FirstAidDocument

/**
 * Verified additional first-aid protocols completing full coverage across all 12 core domains:
 * Unconsciousness, Poisoning, Breathing Difficulties, Circulatory Shock, Wounds/Bites, and General Primary Survey.
 */
object AdditionalFirstAidDocuments {

    val documents: List<FirstAidDocument> = listOf(
        FirstAidDocument(
            id = "DOC-UNCONSCIOUS-01",
            category = "Unconsciousness",
            title = "Unresponsive Person & Recovery Position",
            keywords = listOf(
                "unconscious", "unresponsive", "fainted", "collapsed", "passed out",
                "falls down", "doesn't respond", "not responding", "recovery position",
                "syncope", "not waking up", "ബോധം", "ബോധക്ഷയം", "കുഴഞ്ഞുവീണു", "പ്രതികരിക്കുന്നില്ല"
            ),
            steps = listOf(
                "Ensure the scene is safe before approaching the collapsed or unresponsive person.",
                "Tap their shoulders firmly and shout loudly: 'Are you okay?' to check responsiveness.",
                "Check for normal breathing for no more than 10 seconds by looking at chest rise and listening near the mouth.",
                "If NOT breathing normally or only gasping: call emergency services (112) immediately and start CPR (push hard and fast in the center of the chest).",
                "If breathing normally: place the person gently on their side in the Recovery Position with the head tilted back slightly to keep the airway clear.",
                "Loosen tight clothing around the neck and monitor breathing continuously until emergency help arrives."
            ),
            warnings = listOf(
                "Do NOT give food, water, or oral fluids to an unconscious or drowsy person.",
                "Do NOT splash cold water on their face or slap them to wake them up.",
                "Do NOT move the head or neck unnecessarily if trauma, fall from height, or neck injury is suspected; maintain spinal alignment."
            ),
            whenToCallAmbulance = listOf(
                "Call 112 immediately if the person does not regain full responsiveness within 1 minute.",
                "Call 112 urgently if breathing becomes irregular, noisy, or stops at any time."
            ),
            sourceName = "IFRC / European Resuscitation Council (ERC)",
            sourceReference = "International First Aid Guidelines (Unresponsive Casualty & Recovery Position)",
            reviewDate = "2024-11-01",
            version = 2
        ),
        FirstAidDocument(
            id = "DOC-POISON-01",
            category = "Poisoning",
            title = "Suspected Poisoning & Chemical Ingestion",
            keywords = listOf(
                "poison", "poisoning", "toxic", "swallowed chemical", "bleach", "pesticide",
                "insecticide", "cleaning liquid", "overdose", "kerosene", "ingested",
                "വിഷം", "വിഷബാധ", "കുടിച്ചു"
            ),
            steps = listOf(
                "Ensure your own safety first; wear gloves or avoid touching spilled chemicals or toxic fumes.",
                "Call emergency services (112) or your local Poison Control center immediately.",
                "If safe, identify the substance swallowed (keep the container, label, or pill bottle to show paramedics).",
                "If the person is conscious and alert, rinse their mouth gently with clean water without swallowing.",
                "If poison is on the skin or eyes, flush the affected area continuously with clean running water for 15-20 minutes while removing contaminated clothing carefully.",
                "If the person becomes unconscious but is breathing normally, place them in the recovery position and monitor airway."
            ),
            warnings = listOf(
                "Do NOT induce vomiting unless explicitly instructed by a poison control specialist or physician.",
                "Do NOT force the person to drink milk, salt water, raw eggs, oil, or home antidotes — this can worsen chemical burns.",
                "Never use mouth-to-mouth resuscitation if toxic chemical residue is around the lips."
            ),
            whenToCallAmbulance = listOf(
                "Call 112 immediately for ANY suspected ingestion of pesticides, cleaners, unknown pills, or chemicals.",
                "Call urgently if vomiting, seizures, drowsiness, chemical burns around the mouth, or breathing difficulty appear."
            ),
            sourceName = "WHO / IFRC First Aid Reference",
            sourceReference = "WHO Guidelines on Poisoning Prevention & Initial First Aid Stabilization",
            reviewDate = "2024-11-01",
            version = 2
        ),
        FirstAidDocument(
            id = "DOC-BREATHING-01",
            category = "Breathing Difficulties",
            title = "Acute Breathing Difficulty & Asthma Attack",
            keywords = listOf(
                "breathing difficulty", "shortness of breath", "asthma", "wheezing", "inhaler",
                "cannot breathe", "trouble breathing", "hyperventilation", "respiratory distress",
                "ശ്വാസം", "ആസ്ത്മ", "ശ്വസിക്കാൻ ബുദ്ധിമുട്ട്"
            ),
            steps = listOf(
                "Help the person sit upright in a comfortable resting position (leaning slightly forward); do NOT lay them flat.",
                "Loosen any tight collar, belt, or restrictive clothing.",
                "Reassure the person calmly to slow down panic and reduce oxygen demand.",
                "If they have their own prescribed reliever inhaler (e.g., blue bronchodilator), help them take it according to their doctor's action plan.",
                "Ensure fresh air circulation and move away from smoke, dust, or allergen triggers.",
                "Monitor closely for blue lips/fingernails, exhaustion, or inability to speak full sentences."
            ),
            warnings = listOf(
                "Do NOT leave a person in respiratory distress alone.",
                "Do NOT use another person's inhaler or guess drug dosages.",
                "If the person collapses and stops breathing normally, begin CPR immediately."
            ),
            whenToCallAmbulance = listOf(
                "Call 112 immediately if the person cannot speak full sentences, lips turn bluish/grey, or reliever inhaler gives no relief.",
                "Call 112 urgently if accompanied by chest pain, severe swelling, or drowning/smoke inhalation."
            ),
            sourceName = "IFRC / WHO Emergency Care",
            sourceReference = "International First Aid & Resuscitation Guidelines (Respiratory Distress & Asthma)",
            reviewDate = "2024-11-01",
            version = 2
        ),
        FirstAidDocument(
            id = "DOC-SHOCK-01",
            category = "Shock",
            title = "Circulatory Shock Management",
            keywords = listOf(
                "shock", "circulatory shock", "pale", "cold clammy", "rapid weak pulse",
                "low blood pressure", "dizzy after injury", "ഷോക്ക്"
            ),
            steps = listOf(
                "Call emergency services (112) immediately — shock is a life-threatening lack of blood flow.",
                "Treat any visible cause immediately, such as applying firm direct pressure to severe bleeding.",
                "Lay the person flat on their back on a safe surface unless vomiting, breathing difficulty, or spinal injury prevents it.",
                "If there is no leg fracture, pelvic trauma, or spinal injury, gently elevate the legs about 15-30 cm (6-12 inches) to support blood return to vital organs.",
                "Keep the person warm by covering them lightly with a blanket or jacket to prevent heat loss.",
                "Monitor consciousness and breathing continuously until paramedics arrive."
            ),
            warnings = listOf(
                "Do NOT give anything to eat or drink, even if the person complains of thirst (wet lips gently if alert).",
                "Do NOT raise the legs if head, neck, spine, or leg fractures are suspected, or if it makes breathing harder.",
                "Do NOT overheat the patient with hot water bottles or direct heat."
            ),
            whenToCallAmbulance = listOf(
                "Call 112 immediately whenever shock signs appear: pale/cold/clammy skin, confusion, fast shallow breathing, or faintness after trauma or blood loss."
            ),
            sourceName = "IFRC / American Red Cross",
            sourceReference = "First Aid Protocol for Hypovolemic & Distributive Shock",
            reviewDate = "2024-11-01",
            version = 2
        ),
        FirstAidDocument(
            id = "DOC-WOUND-01",
            category = "Wounds & Bites",
            title = "Minor Cuts, Lacerations & Snake/Animal Bites",
            keywords = listOf(
                "cut finger", "scrape", "abrasion", "minor laceration", "cleaning cut",
                "snake bite", "snakebite", "dog bite", "animal bite", "rabies risk",
                "മുറിവ്", "പാമ്പ്", "കടിയേറ്റത്"
            ),
            steps = listOf(
                "Wash your hands thoroughly or wear clean disposable gloves before touching any injury.",
                "For minor cuts/animal bites: gently rinse under cool clean running water for several minutes; wash animal bites thoroughly with soap and running water for at least 15 minutes.",
                "Apply gentle direct pressure with clean sterile gauze to stop mild oozing.",
                "Cover with a clean sterile dressing or adhesive bandage to protect from contamination.",
                "For SUSPECTED SNAKE BITE: keep the victim calm and completely still, immobilize the bitten limb at or slightly below heart level with a loose splint, remove rings/watches near swelling, and transport urgently to hospital for antivenom."
            ),
            warnings = listOf(
                "For snake bites: Do NOT cut the wound, suck out venom, apply a tight tourniquet, or apply ice/herbal pastes.",
                "Do NOT apply turmeric, toothpaste, ash, or soil to open cuts or bite wounds.",
                "Do NOT remove an embedded object stuck deeply inside a wound — stabilize around it."
            ),
            whenToCallAmbulance = listOf(
                "Call 112 immediately for ANY snake bite, deep/gaping cut, animal bite on the face/neck, or uncontrolled bleeding.",
                "Seek prompt medical care after dog/animal bites for rabies post-exposure prophylaxis and tetanus assessment."
            ),
            sourceName = "WHO Guidelines / IFRC",
            sourceReference = "WHO Management of Snakebites & Dog/Cat Bites First Aid (SEARO / IFRC)",
            reviewDate = "2024-11-01",
            version = 2
        ),
        FirstAidDocument(
            id = "DOC-GENERAL-01",
            category = "General First Aid",
            title = "Primary Survey (DRABC) & Emergency Kit Readiness",
            keywords = listOf(
                "first aid", "drabc", "primary survey", "first aid kit", "emergency supplies",
                "assess victim", "emergency steps", "general emergency", "പ്രഥമശുശ്രൂഷ", "പ്രാഥമിക ശുശ്രൂഷ"
            ),
            steps = listOf(
                "D - Danger: Check for traffic, fire, electricity, gas, or falling objects before approaching.",
                "R - Response: Tap shoulders firmly and ask loudly if the person can hear you.",
                "A - Airway: Check if the airway is clear; if unresponsive, gently tilt the head back and lift the chin.",
                "B - Breathing: Look, listen, and feel for normal breathing for up to 10 seconds.",
                "C - Circulation & Call 112: Control heavy bleeding immediately and call emergency services (112) early; start CPR if unresponsive and not breathing normally.",
                "Essential Home First-Aid Kit: sterile gauze pads, roller bandages, adhesive tape, disposable gloves, antiseptic wipes, blunt scissors, oral rehydration salts (ORS), digital thermometer, and emergency contact numbers."
            ),
            warnings = listOf(
                "Never put yourself in danger to rescue someone — an injured rescuer cannot help.",
                "Do not leave an unstable casualty unattended while looking for supplies unless calling for urgent help.",
                "Keep kit items checked periodically for expiry and store away from children."
            ),
            whenToCallAmbulance = listOf(
                "Call 112 anytime there is unresponsiveness, chest pain, breathing distress, severe bleeding, trauma, stroke signs, or poisoning."
            ),
            sourceName = "IFRC / WHO Primary Survey Standard",
            sourceReference = "International First Aid DRABC Primary Survey & Preparedness Guidelines",
            reviewDate = "2024-11-01",
            version = 2
        )
    )
}
