package com.local.smartrecipesbridge.core.recipe

import com.local.smartrecipesbridge.core.mc.SupportedLocale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MonsieurCuisineMapperTest {

    private val json = Json { ignoreUnknownKeys = false }

    @Test
    fun mapItalianRisotto_matchesGoldenPayloadJsonByteForByteStructurally() {
        val input = RecipeInput(
            schemaVersion = 1,
            title = "Risotto allo zafferano (Carnaroli)",
            description = "Risotto allo zafferano senza vino per 2 persone.",
            settings = RecipeSettings(locale = "it-IT", complexity = JsonPrimitive("easy")),
            categoryIds = listOf(260, 473),
            nutrients = listOf(
                RecipeNutrient("calories", "kCal", 480.0),
                RecipeNutrient("fat", "g", 24.9), // Must round to 25
            ),
            servingSize = RecipeServingSize(
                amount = 2,
                unit = "porzioni",
                instruction = "Tritare la cipolla, rosolare e cuocere il riso con brodo e zafferano.",
                preparationTime = 5,
                readyInTime = 25,
                ingredientGroups = listOf(
                    RecipeIngredientGroup(
                        name = "", // Empty name must fall back to "Ingredienti"
                        ingredients = listOf(
                            RecipeIngredient("Cipolla bionda", JsonPrimitive(40), "g", false),
                            RecipeIngredient("Riso Carnaroli", JsonPrimitive("200"), "g", false),
                        ),
                    ),
                ),
                steps = listOf(
                    RecipeStep(
                        title = "Inserire la cipolla",
                        description = "Inserire 40 g di cipolla a pezzi nel boccale.",
                        mode = StepMode.None,
                    ),
                    RecipeStep(
                        title = "Tritare la cipolla",
                        description = "",
                        mode = StepMode.ManualCooking(0, 0, 5, 5, "right"),
                    ),
                    RecipeStep(
                        title = "Cuocere il risotto",
                        description = "",
                        mode = StepMode.ManualCooking(100, 16, 0, 1, "left"),
                    ),
                ),
            ),
        )

        val validation = Mc3HardwareValidator.validate(input)
        assertTrue("Input risotto deve essere valido: ${validation.errors}", validation.isValid)

        val payload = MonsieurCuisineMapper.map(input)
        val actualJson = SmartRecipePayloadJson.toJsonObject(payload)

        val goldenText = javaClass.classLoader!!.getResource("golden_risotto_payload.json")!!.readText()
        val expectedJson = json.parseToJsonElement(goldenText).jsonObject

        assertEquals(expectedJson, actualJson)
    }

    @Test
    fun mapUpstreamValidSoup_appliesLocalizedDefaultGroupNameAndOrderIndices() {
        val raw = javaClass.classLoader!!.getResource("upstream_valid_soup_input.json")!!.readText()
        val input = (RecipeInputParser.parse(raw) as RecipeParseResult.Success).recipe

        val payload = MonsieurCuisineMapper.map(input, defaultLocale = SupportedLocale.EN_US)
        val obj = SmartRecipePayloadJson.toJsonObject(payload)

        assertEquals("member", obj["source"]?.jsonPrimitive?.content)
        assertEquals(false, obj["allowSocialSharing"]?.jsonPrimitive?.content?.toBooleanStrict())
        assertEquals(13, obj["deviceTypeIds"]!!.jsonArray[0].jsonPrimitive.content.toInt())
        assertEquals(22, obj["complexityId"]!!.jsonPrimitive.content.toInt())

        val serving = obj["servingSizes"]!!.jsonArray[0].jsonObject
        val group0 = serving["ingredientGroups"]!!.jsonArray[0].jsonObject
        assertEquals("Ingredients", group0["name"]!!.jsonPrimitive.content)
        assertEquals(0, group0["order"]!!.jsonPrimitive.content.toInt())

        val ingredients = group0["ingredients"]!!.jsonArray
        assertEquals("1", ingredients[0].jsonObject["amount"]!!.jsonPrimitive.content)
        assertEquals(1, ingredients[0].jsonObject["order"]!!.jsonPrimitive.content.toInt())
        assertEquals(5, ingredients[4].jsonObject["order"]!!.jsonPrimitive.content.toInt())
        assertEquals(JsonNull, ingredients[0].jsonObject["systemIngredientId"])

        val steps = serving["steps"]!!.jsonArray
        assertEquals(JsonNull, steps[0].jsonObject["mode"])
        assertEquals(0, steps[0].jsonObject["order"]!!.jsonPrimitive.content.toInt())
        assertEquals("customized", steps[6].jsonObject["mode"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(
            false,
            steps[6].jsonObject["mode"]!!.jsonObject["deviceSettings"]!!.jsonArray[0].jsonObject["clockwise"]!!.jsonPrimitive.content.toBooleanStrict(),
        )
    }

    @Test
    fun mapSpecialModes_cookingEggsPrecleaningAndHeatWaterMatchUpstreamWireShape() {
        val eggsRaw = MonsieurCuisineMapper.mapMode(StepMode.CookingEggs("medium", "waxy_soft"))!!
        val eggsObj = SmartRecipePayloadJson.json.encodeToJsonElement(RawSmartModeSerializer, eggsRaw).jsonObject
        assertEquals("cooking_eggs", eggsObj["type"]!!.jsonPrimitive.content)
        assertEquals("waxy_soft", eggsObj["modeSetting"]!!.jsonObject["texture"]!!.jsonPrimitive.content)
        assertFalse(eggsObj.containsKey("deviceSettings"))

        val cleanRaw = MonsieurCuisineMapper.mapMode(StepMode.Precleaning("short"))!!
        val cleanObj = SmartRecipePayloadJson.json.encodeToJsonElement(RawSmartModeSerializer, cleanRaw).jsonObject
        assertEquals("precleaning", cleanObj["type"]!!.jsonPrimitive.content)
        assertEquals("short", cleanObj["modeSetting"]!!.jsonObject["duration"]!!.jsonPrimitive.content)
        assertFalse(cleanObj.containsKey("deviceSettings"))

        val heatWaterRaw = MonsieurCuisineMapper.mapMode(StepMode.HeatWater(100))!!
        val heatWaterObj = SmartRecipePayloadJson.json.encodeToJsonElement(RawSmartModeSerializer, heatWaterRaw).jsonObject
        assertEquals("heat_water", heatWaterObj["type"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, heatWaterObj["modeSetting"])
        val setting = heatWaterObj["deviceSettings"]!!.jsonArray[0].jsonObject
        assertEquals(setOf("order", "temperature"), setting.keys)
        assertEquals(100, setting["temperature"]!!.jsonPrimitive.content.toInt())

        assertNull(MonsieurCuisineMapper.mapMode(StepMode.None))
    }

    @Test
    fun defaultIngredientGroupFallback_worksAcrossAll6SupportedLocales() {
        for (locale in SupportedLocale.entries) {
            val input = RecipeInput(
                title = "Test ${locale.code}",
                settings = RecipeSettings(locale = locale.code, complexity = JsonPrimitive("medium")),
                servingSize = RecipeServingSize(
                    amount = 2,
                    unit = "portions",
                    preparationTime = 5,
                    readyInTime = 10,
                    ingredientGroups = listOf(
                        RecipeIngredientGroup(
                            name = "   ",
                            ingredients = listOf(RecipeIngredient("Water", JsonPrimitive(100), "g")),
                        ),
                        RecipeIngredientGroup(
                            name = "",
                            ingredients = listOf(RecipeIngredient("Salt", JsonPrimitive(2), "g")),
                        ),
                    ),
                    steps = listOf(RecipeStep("Step", "Add", StepMode.None)),
                ),
            )
            val payload = MonsieurCuisineMapper.map(input)
            assertEquals(locale.complexityMediumId, payload.complexityId)
            val groups = payload.servingSizes.first().ingredientGroups
            assertEquals(locale.defaultIngredientGroupName, groups[0].name)
            assertEquals("${locale.defaultIngredientGroupName} 2", groups[1].name)
        }
    }
}
