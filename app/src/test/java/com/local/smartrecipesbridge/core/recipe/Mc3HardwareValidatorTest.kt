package com.local.smartrecipesbridge.core.recipe

import com.local.smartrecipesbridge.core.mc.SupportedLocale
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Mc3HardwareValidatorTest {

    private fun loadValidSoup(): RecipeInput {
        val raw = javaClass.classLoader!!.getResource("upstream_valid_soup_input.json")!!.readText()
        val parsed = RecipeInputParser.parse(raw)
        assertTrue("Fixture validSoup deve parsare: $parsed", parsed is RecipeParseResult.Success)
        return (parsed as RecipeParseResult.Success).recipe
    }

    private fun soupWithStep6Mode(
        mode: StepMode,
        description: String = "",
    ): RecipeInput {
        val base = loadValidSoup()
        val updatedSteps = base.servingSize.steps.toMutableList()
        updatedSteps[6] = updatedSteps[6].copy(description = description, mode = mode)
        return base.copy(servingSize = base.servingSize.copy(steps = updatedSteps))
    }

    @Test
    fun validUpstreamSoup_passesValidation() {
        val result = Mc3HardwareValidator.validate(loadValidSoup(), defaultLocale = SupportedLocale.EN_US)
        assertTrue("Atteso valido, errori: ${result.errors}", result.isValid)
    }

    @Test
    fun manualCooking_rejectsSpeedZero() {
        val recipe = soupWithStep6Mode(
            StepMode.ManualCooking(
                temperature = 100,
                minutes = 5,
                seconds = 0,
                speed = 0,
                rotationDirection = "left",
            ),
        )
        val result = Mc3HardwareValidator.validate(recipe)
        assertFalse(result.isValid)
        assertTrue(result.errors.any { it.code == "MANUAL_SPEED_OUT_OF_RANGE" && it.stepIndex == 6 })
    }

    @Test
    fun manualCooking_rejectsHeatedSpeedAbove3() {
        val recipe = soupWithStep6Mode(
            StepMode.ManualCooking(
                temperature = 100,
                minutes = 5,
                seconds = 0,
                speed = 5,
                rotationDirection = "right",
            ),
        )
        val result = Mc3HardwareValidator.validate(recipe)
        assertFalse(result.isValid)
        assertTrue(result.errors.any { it.code == "HEATED_SPEED_EXCEEDED" && it.fieldPath == "/servingSize/steps/6/mode/speed" })
    }

    @Test
    fun manualCooking_rejectsReverseLeftRotationAboveSpeed3EvenAtZeroTemp() {
        val recipe = soupWithStep6Mode(
            StepMode.ManualCooking(
                temperature = 0,
                minutes = 1,
                seconds = 0,
                speed = 5,
                rotationDirection = "left",
            ),
        )
        val result = Mc3HardwareValidator.validate(recipe)
        assertFalse(result.isValid)
        assertTrue(result.errors.any { it.code == "REVERSE_SPEED_EXCEEDED" && it.fieldPath == "/servingSize/steps/6/mode/speed" })
    }

    @Test
    fun manualCooking_fastSpeed7To10_allows600SecondsAndRejects601Seconds() {
        val atLimit = soupWithStep6Mode(
            StepMode.ManualCooking(
                temperature = 0,
                minutes = 10,
                seconds = 0,
                speed = 8,
                rotationDirection = "right",
            ),
        )
        assertTrue(Mc3HardwareValidator.validate(atLimit).isValid)

        val overLimit = soupWithStep6Mode(
            StepMode.ManualCooking(
                temperature = 0,
                minutes = 10,
                seconds = 1,
                speed = 8,
                rotationDirection = "right",
            ),
        )
        val result = Mc3HardwareValidator.validate(overLimit)
        assertFalse(result.isValid)
        assertTrue(result.errors.any { it.code == "FAST_SPEED_DURATION_EXCEEDED" })
    }

    @Test
    fun automaticModeWithNonEmptyDescription_isRejected() {
        val recipe = soupWithStep6Mode(
            mode = StepMode.ManualCooking(
                temperature = 100,
                minutes = 5,
                seconds = 0,
                speed = 1,
                rotationDirection = "right",
            ),
            description = "Descrizione non consentita su modalità automatica",
        )
        val result = Mc3HardwareValidator.validate(recipe)
        assertFalse(result.isValid)
        assertTrue(result.errors.any { it.code == "AUTOMATIC_MODE_DESCRIPTION_FORBIDDEN" })
    }

    @Test
    fun foodProcessor_blockedWhenDisabledAndAllowedWhenEnabled() {
        val recipe = soupWithStep6Mode(StepMode.FoodProcessor(minutes = 0, seconds = 30))

        val disabledResult = Mc3HardwareValidator.validate(recipe, hasFoodProcessor = false)
        assertFalse(disabledResult.isValid)
        assertTrue(disabledResult.errors.any { it.code == "FOOD_PROCESSOR_DISABLED" })

        val enabledResult = Mc3HardwareValidator.validate(recipe, hasFoodProcessor = true)
        assertTrue(enabledResult.isValid)
    }

    @Test
    fun heatWater_accepts100AndRejects97() {
        val valid = soupWithStep6Mode(StepMode.HeatWater(temperature = 100))
        assertTrue(Mc3HardwareValidator.validate(valid).isValid)

        val invalid = soupWithStep6Mode(StepMode.HeatWater(temperature = 97))
        val result = Mc3HardwareValidator.validate(invalid)
        assertFalse(result.isValid)
        assertTrue(result.errors.any { it.code == "INVALID_TEMPERATURE_STEP" })
    }

    @Test
    fun parser_rejectsUnknownKeysAndExtraModeFields() {
        val extraScaleField = """
            {
              "title": "Test",
              "settings": { "locale": "it-IT", "complexity": "easy" },
              "servingSize": {
                "amount": 2,
                "unit": "porzioni",
                "preparationTime": 5,
                "readyInTime": 10,
                "ingredientGroups": [{ "name": "Base", "ingredients": [{ "name": "Acqua", "amount": "100", "unit": "g" }] }],
                "steps": [{ "title": "Pesa", "description": "Pesa acqua", "mode": { "type": "scale", "grams": 100, "seconds": 5 } }]
              }
            }
        """.trimIndent()
        assertTrue(RecipeInputParser.parse(extraScaleField) is RecipeParseResult.Failure)

        val extraHeatWaterField = extraScaleField.replace(
            """{ "type": "scale", "grams": 100, "seconds": 5 }""",
            """{ "type": "heatWater", "temperature": 100, "minutes": 5 }""",
        )
        assertTrue(RecipeInputParser.parse(extraHeatWaterField) is RecipeParseResult.Failure)

        val hallucinatedTempField = extraScaleField.replace(
            """{ "type": "scale", "grams": 100, "seconds": 5 }""",
            """{ "type": "none", "measuringCup": true }""",
        )
        assertTrue(RecipeInputParser.parse(hallucinatedTempField) is RecipeParseResult.Failure)
    }

    @Test
    fun all19Modes_validBoundaryCasesPassAndInvalidBoundsFail() {
        val validModes: List<Pair<StepMode, String>> = listOf(
            StepMode.None to "Azione manuale",
            StepMode.Scale(grams = 5) to "Pesa 5 g",
            StepMode.Scale(grams = 5000) to "Pesa 5000 g",
            StepMode.Turbo(seconds = 1) to "Impulso",
            StepMode.Turbo(seconds = 20) to "Impulso max",
            StepMode.ManualCooking(0, 0, 1, 1, "right") to "",
            StepMode.ManualCooking(130, 99, 0, 3, "left") to "",
            StepMode.Roast(120, 14, 0) to "",
            StepMode.SolidDoughKnead(4, 0) to "",
            StepMode.SoftDoughKnead(0, 45) to "",
            StepMode.LiquidDoughKnead(6, 0) to "",
            StepMode.Steam(60, 0) to "",
            StepMode.SousVide(40, 15, 0) to "",
            StepMode.SousVide(85, 720, 0) to "",
            StepMode.SlowCooking(95, 480, 0) to "",
            StepMode.CookingEggs("large", "waxy_soft") to "",
            StepMode.Precleaning("long") to "",
            StepMode.Fermentation(37, 30, 0) to "",
            StepMode.RiceCooking(20, 0) to "",
            StepMode.FoodProcessor(5, 0) to "",
            StepMode.Puree(2, 0) to "",
            StepMode.Smoothie(0, 30) to "",
            StepMode.HeatWater(37) to "",
        )
        for ((mode, desc) in validModes) {
            val res = Mc3HardwareValidator.validate(soupWithStep6Mode(mode, desc), hasFoodProcessor = true)
            assertTrue("Mode valido fallito: $mode -> ${res.errors}", res.isValid)
        }

        val invalidModes: List<StepMode> = listOf(
            StepMode.Scale(grams = 4),
            StepMode.Scale(grams = 5001),
            StepMode.Turbo(seconds = 0),
            StepMode.Turbo(seconds = 21),
            StepMode.Roast(temperature = 135, minutes = 1, seconds = 0),
            StepMode.Roast(temperature = 120, minutes = 14, seconds = 1),
            StepMode.SolidDoughKnead(minutes = 0, seconds = 44),
            StepMode.SoftDoughKnead(minutes = 4, seconds = 1),
            StepMode.LiquidDoughKnead(minutes = 6, seconds = 1),
            StepMode.Steam(minutes = 60, seconds = 1),
            StepMode.SousVide(temperature = 39, minutes = 30, seconds = 0),
            StepMode.SousVide(temperature = 60, minutes = 14, seconds = 59),
            StepMode.SlowCooking(temperature = 100, minutes = 60, seconds = 0),
            StepMode.CookingEggs(size = "xl", texture = "hard"),
            StepMode.Precleaning(duration = "medium"),
            StepMode.Fermentation(temperature = 70, minutes = 60, seconds = 0),
            StepMode.RiceCooking(minutes = 19, seconds = 59),
            StepMode.FoodProcessor(minutes = 5, seconds = 1),
            StepMode.Puree(minutes = 0, seconds = 29),
            StepMode.Smoothie(minutes = 2, seconds = 1),
            StepMode.HeatWater(temperature = 105),
        )
        for (mode in invalidModes) {
            val res = Mc3HardwareValidator.validate(soupWithStep6Mode(mode), hasFoodProcessor = true)
            assertFalse("Mode invalido accettato: $mode", res.isValid)
        }
    }

    @Test
    fun localeComplexityAndSchemaVersion_areCheckedDeterministically() {
        val base = loadValidSoup()
        val wrongVersion = base.copy(schemaVersion = 2)
        assertFalse(Mc3HardwareValidator.validate(wrongVersion).isValid)

        val mismatchedComplexity = base.copy(
            settings = RecipeSettings(locale = "it-IT", complexityId = 22), // 22 is en-US, not it-IT
        )
        assertFalse(Mc3HardwareValidator.validate(mismatchedComplexity).isValid)

        val italianAlias = base.copy(
            settings = RecipeSettings(locale = "it-IT", complexity = JsonPrimitive("easy")),
        )
        assertTrue(Mc3HardwareValidator.validate(italianAlias).isValid)
    }
}
