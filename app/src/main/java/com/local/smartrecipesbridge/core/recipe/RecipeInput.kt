package com.local.smartrecipesbridge.core.recipe

import com.local.smartrecipesbridge.core.mc.McCatalogs
import com.local.smartrecipesbridge.core.mc.SupportedLocale
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonClassDiscriminator
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

@Serializable
data class RecipeInput(
    val schemaVersion: Int = 1,
    val title: String,
    val description: String = "",
    val settings: RecipeSettings = RecipeSettings(),
    val status: String? = null,
    val categoryIds: List<Int> = emptyList(),
    val nutrients: List<RecipeNutrient> = emptyList(),
    val servingSize: RecipeServingSize,
)

/**
 * Accepts both the upstream numeric `complexityId` and the model-friendly `complexity`
 * ("easy" | "medium" | "hard" or integer), while preserving strict unknown-key rejection.
 */
@Serializable
data class RecipeSettings(
    val locale: String? = null,
    val complexity: JsonPrimitive? = null,
    val complexityId: Int? = null,
) {
    fun resolveLocale(defaultLocale: SupportedLocale): SupportedLocale? {
        if (locale.isNullOrBlank()) return defaultLocale
        return McCatalogs.normalizeSupportedLocale(locale)
    }

    fun resolveComplexityId(resolvedLocale: SupportedLocale): Int? {
        if (complexityId != null) {
            return complexityId.takeIf { it in resolvedLocale.validComplexityIds() }
        }
        val raw = complexity ?: return null
        if (raw is JsonNull) return null
        return if (raw.isString) {
            resolvedLocale.complexityIdForAlias(raw.content)
        } else {
            raw.intOrNull?.takeIf { it in resolvedLocale.validComplexityIds() }
        }
    }
}

@Serializable
data class RecipeNutrient(
    val name: String,
    val unit: String,
    val amount: Double,
)

@Serializable
data class RecipeServingSize(
    val amount: Int,
    val unit: String,
    val instruction: String = "",
    val preparationTime: Int,
    val readyInTime: Int,
    val ingredientGroups: List<RecipeIngredientGroup>,
    val steps: List<RecipeStep>,
)

@Serializable
data class RecipeIngredientGroup(
    val name: String = "",
    val ingredients: List<RecipeIngredient>,
)

@Serializable
data class RecipeIngredient(
    val name: String,
    val amount: JsonPrimitive,
    val unit: String = "",
    val isOptional: Boolean = false,
)

@Serializable
data class RecipeStep(
    val title: String,
    val description: String = "",
    val mode: StepMode,
)

/**
 * Discriminated union of all 19 Monsieur Cuisine Smart (MC3.0) step modes
 * (none + 18 SMART_MODE_TYPES from alexeibespalov/smart-recipe-for-claude@534ad61).
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("type")
sealed interface StepMode {

    val allowsDescription: Boolean
        get() = false

    @Serializable
    @SerialName("none")
    data object None : StepMode {
        override val allowsDescription: Boolean get() = true
    }

    @Serializable
    @SerialName("scale")
    data class Scale(
        val grams: Int,
    ) : StepMode {
        override val allowsDescription: Boolean get() = true
    }

    @Serializable
    @SerialName("turbo")
    data class Turbo(
        val seconds: Int,
    ) : StepMode {
        override val allowsDescription: Boolean get() = true
    }

    @Serializable
    @SerialName("manualCooking")
    data class ManualCooking(
        val temperature: Int,
        val minutes: Int,
        val seconds: Int,
        val speed: Int,
        val rotationDirection: String,
    ) : StepMode

    @Serializable
    @SerialName("roast")
    data class Roast(
        val temperature: Int,
        val minutes: Int,
        val seconds: Int,
    ) : StepMode

    @Serializable
    @SerialName("solidDoughKnead")
    data class SolidDoughKnead(
        val minutes: Int,
        val seconds: Int,
    ) : StepMode

    @Serializable
    @SerialName("softDoughKnead")
    data class SoftDoughKnead(
        val minutes: Int,
        val seconds: Int,
    ) : StepMode

    @Serializable
    @SerialName("liquidDoughKnead")
    data class LiquidDoughKnead(
        val minutes: Int,
        val seconds: Int,
    ) : StepMode

    @Serializable
    @SerialName("steam")
    data class Steam(
        val minutes: Int,
        val seconds: Int,
    ) : StepMode

    @Serializable
    @SerialName("sousVide")
    data class SousVide(
        val temperature: Int,
        val minutes: Int,
        val seconds: Int,
    ) : StepMode

    @Serializable
    @SerialName("slowCooking")
    data class SlowCooking(
        val temperature: Int,
        val minutes: Int,
        val seconds: Int,
    ) : StepMode

    @Serializable
    @SerialName("cookingEggs")
    data class CookingEggs(
        val size: String,
        val texture: String,
    ) : StepMode

    @Serializable
    @SerialName("precleaning")
    data class Precleaning(
        val duration: String,
    ) : StepMode

    @Serializable
    @SerialName("fermentation")
    data class Fermentation(
        val temperature: Int,
        val minutes: Int,
        val seconds: Int,
    ) : StepMode

    @Serializable
    @SerialName("riceCooking")
    data class RiceCooking(
        val minutes: Int,
        val seconds: Int,
    ) : StepMode

    @Serializable
    @SerialName("foodProcessor")
    data class FoodProcessor(
        val minutes: Int,
        val seconds: Int,
    ) : StepMode

    @Serializable
    @SerialName("puree")
    data class Puree(
        val minutes: Int,
        val seconds: Int,
    ) : StepMode

    @Serializable
    @SerialName("smoothie")
    data class Smoothie(
        val minutes: Int,
        val seconds: Int,
    ) : StepMode

    @Serializable
    @SerialName("heatWater")
    data class HeatWater(
        val temperature: Int,
    ) : StepMode
}

sealed interface RecipeParseResult {
    data class Success(val recipe: RecipeInput) : RecipeParseResult
    data class Failure(val message: String, val rawError: String) : RecipeParseResult
}

/**
 * Strict parser for Gemini / user JSON input (`ignoreUnknownKeys = false`) so hallucinated
 * fields fail fast instead of being silently dropped.
 */
object RecipeInputParser {

    private val strictJson = Json {
        ignoreUnknownKeys = false
        isLenient = false
        explicitNulls = false
    }

    fun parse(jsonString: String): RecipeParseResult {
        return try {
            val recipe = strictJson.decodeFromString(RecipeInput.serializer(), jsonString)
            RecipeParseResult.Success(recipe)
        } catch (err: SerializationException) {
            val detail = err.message ?: "Errore di decodifica JSON."
            RecipeParseResult.Failure(
                message = "JSON non conforme allo schema RecipeInput: $detail",
                rawError = detail,
            )
        } catch (err: IllegalArgumentException) {
            val detail = err.message ?: "Valore non valido nel JSON."
            RecipeParseResult.Failure(
                message = "JSON non valido: $detail",
                rawError = detail,
            )
        }
    }
}
