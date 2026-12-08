package com.local.smartrecipesbridge.core.recipe

import com.local.smartrecipesbridge.core.mc.McCatalogs
import com.local.smartrecipesbridge.core.mc.SupportedLocale

/**
 * Generates the self-contained Gemini export prompt parameterized on the active
 * locale and foodProcessor accessory toggle, plus the error feedback template.
 */
object PromptBriefGenerator {

    fun buildPrompt(
        locale: SupportedLocale = SupportedLocale.IT_IT,
        hasFoodProcessor: Boolean = false,
    ): String {
        val categoryIdsCsv = McCatalogs.validCategoryIds.joinToString(",")
        val foodProcessorLine = if (hasFoodProcessor) {
            "- foodProcessor: { \"type\": \"foodProcessor\", \"minutes\": 0..5, \"seconds\": 0..59 } (1..300 s; accessorio abilitato)"
        } else {
            "- NON usare foodProcessor (l'accessorio affettaverdure non è posseduto dall'utente)"
        }
        val foodProcessorMappingLine = if (hasFoodProcessor) {
            "- Affettare o grattugiare verdure/formaggi con accessorio affettaverdure -> \"foodProcessor\""
        } else {
            "- Affettare o grattugiare (accessorio affettaverdure NON posseduto) -> usa \"manualCooking\" a freddo (temperature: 0) oppure preparazione manuale con \"none\""
        }

        return """
Converti la ricetta definita sopra in formato JSON RFC 8259 valido conforme allo schema RecipeInput (schemaVersion: 1) per Monsieur Cuisine Smart (MC3.0), lingua ${locale.code}.

Formato di risposta obbligatorio (per importazione diretta nell'app SmartRecipes):
- Se l'ambiente supporta la creazione di file scaricabili (es. Code Execution / allegato), genera un file ".json" scaricabile (es. "ricetta.json") contenente esclusivamente il singolo oggetto JSON valido, così da poterlo condividere direttamente con SmartRecipes.
- Restituisci comunque il JSON esclusivamente dentro un singolo blocco di codice delimitato da ```json e ```, SENZA alcun testo introduttivo, elenco puntato o commento prima o dopo il blocco.

Struttura obbligatoria (nessuna chiave extra ammessa):
{
  "schemaVersion": 1,
  "title": "max 120 char",
  "description": "max 2000 char",
  "settings": { "locale": "${locale.code}", "complexity": "easy | medium | hard" },
  "categoryIds": [/* opzionale, max 8 ID da: $categoryIdsCsv */],
  "nutrients": [
    { "name": "calories", "unit": "kCal", "amount": 0 },
    { "name": "carbohydrate", "unit": "g", "amount": 0 },
    { "name": "fat", "unit": "g", "amount": 0 },
    { "name": "protein", "unit": "g", "amount": 0 }
  ],
  "servingSize": {
    "amount": 1..24,
    "unit": "porzioni",
    "instruction": "riassunto continuo max 4000 char",
    "preparationTime": 1..1440,
    "readyInTime": 1..2880,
    "ingredientGroups": [
      {
        "name": "${locale.defaultIngredientGroupName}",
        "ingredients": [
          { "name": "max 120 char", "amount": "stringa", "unit": "g|kg|ml|pezzi|...", "isOptional": false }
        ]
      }
    ],
    "steps": [
      { "title": "max 80 char", "description": "max 240 char solo per none/scale/turbo, altrimenti \"\"", "mode": { "type": "..." } }
    ]
  }
}

Valori ammessi per mode (campi esatti per ciascun type):
- none: { "type": "none" }
- scale: { "type": "scale", "grams": 5..5000 }
- turbo: { "type": "turbo", "seconds": 1..20 }
- manualCooking: { "type": "manualCooking", "temperature": 0|37|40|45|...|130, "minutes": 0..99, "seconds": 0..59, "speed": 1..10, "rotationDirection": "right"|"left" }
- roast: { "type": "roast", "temperature": 0|37|40|...|130, "minutes": 0..14, "seconds": 0..59 } (max 840 s)
- solidDoughKnead: { "type": "solidDoughKnead", "minutes": 0..4, "seconds": 0..59 } (45..240 s)
- softDoughKnead: { "type": "softDoughKnead", "minutes": 0..4, "seconds": 0..59 } (45..240 s)
- liquidDoughKnead: { "type": "liquidDoughKnead", "minutes": 0..6, "seconds": 0..59 } (45..360 s)
- steam: { "type": "steam", "minutes": 0..60, "seconds": 0..59 } (0..3600 s)
- sousVide: { "type": "sousVide", "temperature": 40..85, "minutes": 15..720, "seconds": 0..59 }
- slowCooking: { "type": "slowCooking", "temperature": 37|40|...|95, "minutes": 15..480, "seconds": 0..59 }
- cookingEggs: { "type": "cookingEggs", "size": "small"|"medium"|"large", "texture": "soft"|"waxy_soft"|"hard" }
- precleaning: { "type": "precleaning", "duration": "short"|"long" }
- fermentation: { "type": "fermentation", "temperature": 37|40|...|65, "minutes": 30..720, "seconds": 0..59 }
- riceCooking: { "type": "riceCooking", "minutes": 20..40, "seconds": 0..59 } (1200..2400 s)
$foodProcessorLine
- puree: { "type": "puree", "minutes": 0..2, "seconds": 0..59 } (30..120 s)
- smoothie: { "type": "smoothie", "minutes": 0..2, "seconds": 0..59 } (30..120 s)
- heatWater: { "type": "heatWater", "temperature": 37|40|...|100 }

Regole di scelta della modalità (OBBLIGATORIO: mappa ogni azione culinaria al programma MC3.0 dedicato invece di usare sempre manualCooking):
- Aggiungere ingredienti senza pesatura specifica, montare/rimuovere accessori (farfalla, cestello, spatola), azioni manuali o riposo -> "none"
- Pesare un ingrediente direttamente nel boccale (5..5000 g) -> "scale"
- Rosolare, soffriggere, dorare, appassire o scottare (es. cipolla, aglio, carne, verdure; max 14 min e max 500 g solidi) -> "roast"
- Cuocere, sobbollire, mantecare, mescolare, emulsionare, montare o tritare a tempo/velocità controllata (cottura personalizzata) -> "manualCooking" (usa rotationDirection "left" / antiorario per risotti, pasta, legumi o pezzi delicati da non tritare; usa temperature: 0 per tritare/mescolare a freddo)
- Tritare a impulsi rapidi a freddo (sotto i 60 °C, 1..20 s) -> "turbo"
- Impastare pane, pizza, focaccia o pasta fresca soda -> "solidDoughKnead"
- Impastare brioche, lievitati morbidi o impasti soffici -> "softDoughKnead"
- Impastare pastelle, crêpes, pancake o torte liquide -> "liquidDoughKnead"
- Cuocere al vapore (cestello o vaporiera, almeno 500 ml di liquido) -> "steam"
- Cuocere a bassa temperatura, stufare lentamente o brasare (15..480 min, 37..95 °C) -> "slowCooking"
- Cuocere sottovuoto (15..720 min, 40..85 °C) -> "sousVide"
- Cuocere riso per assorbimento (20..40 min) -> "riceCooking"
- Cuocere uova (alla coque, barzotte o sode) -> "cookingEggs"
- Frullare in crema, vellutata, passato o purea (30..120 s) -> "puree"
- Preparare frullati, frappè o smoothie (30..120 s) -> "smoothie"
- Scaldare o portare a bollore acqua (fino a 1,5 L, 37..100 °C) -> "heatWater"
- Lievitare impasti o fermentare / preparare yogurt (30..720 min, 37..65 °C) -> "fermentation"
$foodProcessorMappingLine
- Lavaggio preliminare del boccale (solo se previsto dalla ricetta) -> "precleaning"

Regole obbligatorie MC3.0:
- In manualCooking: speed max 3 se temperature > 0 °C oppure se rotationDirection è "left"; speed 7..10 per max 600 secondi (10 minuti) per step; tempo totale 1..5940 s; temperature solo negli step discreti indicati.
- Split Instruction & Cooking Steps: sugli step con modalità automatiche (tutti eccetto none, scale, turbo) il display MC3.0 non mostra la description (che deve essere ""). Inserisci sempre uno step separato con mode "none" o "scale" per ogni aggiunta ingredienti, montaggio accessori o azione manuale prima dello step di cottura.
- Limiti culinari di carico MC3.0: capacità utile boccale max 3 L (2,5 L con liquidi caldi); modalità roast max 500 g di ingredienti solidi; modalità steam almeno 500 ml di acqua/liquido nel boccale; modalità heatWater max 1,5 L di acqua; dopo un impasto attendere 30 minuti prima di un secondo impasto; turbo solo sotto i 60 °C.
        """.trimIndent()
    }

    fun formatErrorsForGemini(issues: List<ValidationIssue>): String {
        val lines = issues.joinToString("\n") { issue ->
            val stepPrefix = issue.stepIndex?.let { "Step ${it + 1} " } ?: ""
            "- $stepPrefix(${issue.fieldPath}): ${issue.message}"
        }
        return """
Il JSON generato viola i seguenti vincoli di Monsieur Cuisine Smart (MC3.0):
$lines

Correggi solo i campi indicati rispettando lo schema RecipeInput (schemaVersion: 1). Genera il file ".json" scaricabile (se supportato) e restituisci il risultato esclusivamente dentro un singolo blocco di codice ```json ... ``` senza testo aggiuntivo.
        """.trimIndent()
    }
}
