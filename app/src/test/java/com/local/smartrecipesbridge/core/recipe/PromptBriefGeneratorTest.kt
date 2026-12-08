package com.local.smartrecipesbridge.core.recipe

import com.local.smartrecipesbridge.core.mc.SupportedLocale
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptBriefGeneratorTest {

    @Test
    fun buildPrompt_excludesFoodProcessorWhenDisabledAndIncludesWhenEnabled() {
        val disabledPrompt = PromptBriefGenerator.buildPrompt(
            locale = SupportedLocale.IT_IT,
            hasFoodProcessor = false,
        )
        assertTrue(disabledPrompt.contains("lingua it-IT"))
        assertTrue(disabledPrompt.contains("NON usare foodProcessor"))
        assertTrue(disabledPrompt.contains("heatWater"))
        assertTrue(disabledPrompt.contains("Split Instruction & Cooking Steps"))
        assertTrue(disabledPrompt.contains("file \".json\" scaricabile"))
        assertTrue(disabledPrompt.contains("```json"))
        assertTrue(disabledPrompt.contains("Regole di scelta della modalità"))
        assertTrue(disabledPrompt.contains("Rosolare, soffriggere, dorare"))
        assertTrue(disabledPrompt.contains("-> \"roast\""))
        assertTrue(disabledPrompt.contains("-> \"manualCooking\""))
        assertTrue(disabledPrompt.contains("-> \"steam\""))
        assertTrue(disabledPrompt.contains("accessorio affettaverdure NON posseduto"))

        val enabledPrompt = PromptBriefGenerator.buildPrompt(
            locale = SupportedLocale.DE_DE,
            hasFoodProcessor = true,
        )
        assertTrue(enabledPrompt.contains("lingua de-DE"))
        assertTrue(enabledPrompt.contains("Allgemeine Zutaten"))
        assertFalse(enabledPrompt.contains("NON usare foodProcessor"))
        assertTrue(enabledPrompt.contains("\"type\": \"foodProcessor\""))
        assertTrue(enabledPrompt.contains("-> \"foodProcessor\""))
    }

    @Test
    fun formatErrorsForGemini_includesOneBasedStepFieldPathAndMessage() {
        val issues = listOf(
            ValidationIssue(
                code = "HEATED_SPEED_EXCEEDED",
                stepIndex = 2,
                fieldPath = "/servingSize/steps/2/mode/speed",
                message = "manualCooking.speed deve essere <= 3 quando temperature > 0 °C.",
            ),
            ValidationIssue(
                code = "INVALID_TITLE",
                stepIndex = null,
                fieldPath = "/title",
                message = "title deve avere tra 1 e 120 caratteri.",
            ),
        )

        val formatted = PromptBriefGenerator.formatErrorsForGemini(issues)
        assertTrue(formatted.contains("- Step 3 (/servingSize/steps/2/mode/speed):"))
        assertTrue(formatted.contains("- (/title):"))
        assertTrue(formatted.contains("schemaVersion: 1"))
    }
}
