package com.local.smartrecipesbridge.core.recipe

import com.local.smartrecipesbridge.core.mc.McCatalogs
import com.local.smartrecipesbridge.core.mc.SupportedLocale
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * Pure-Kotlin deterministic hardware and schema constraint validator for Monsieur Cuisine Smart (MC3.0),
 * aligned 1:1 with src/recipes/constants.ts, src/recipes/modes.ts, src/recipes/schema.ts,
 * and src/pipeline/recipe-checks.ts in alexeibespalov/smart-recipe-for-claude@534ad61.
 */
object Mc3HardwareValidator {

    val HEATING_TEMPERATURE_STEPS: Set<Int> = setOf(
        0, 37, 40, 45, 50, 55, 60, 65, 70, 75, 80, 85, 90, 95, 100, 105, 110, 115, 120, 125, 130,
    )
    val LOW_TEMPERATURE_STEPS: Set<Int> = setOf(
        37, 40, 45, 50, 55, 60, 65, 70, 75, 80, 85, 90, 95,
    )
    val FERMENTATION_TEMPERATURE_STEPS: Set<Int> = setOf(
        37, 40, 45, 50, 55, 60, 65,
    )
    val HEAT_WATER_TEMPERATURE_STEPS: Set<Int> = setOf(
        37, 40, 45, 50, 55, 60, 65, 70, 75, 80, 85, 90, 95, 100,
    )

    private val VALID_NUTRIENT_NAMES: Set<String> = setOf("calories", "carbohydrate", "fat", "protein")
    private val VALID_ROTATIONS: Set<String> = setOf("right", "left")
    private val VALID_EGG_SIZES: Set<String> = setOf("small", "medium", "large")
    private val VALID_EGG_TEXTURES: Set<String> = setOf("soft", "waxy_soft", "hard")
    private val VALID_PRECLEANING_DURATIONS: Set<String> = setOf("short", "long")
    private val VALID_STATUSES: Set<String> = setOf("draft", "private-publish")

    fun validate(
        recipe: RecipeInput,
        defaultLocale: SupportedLocale = SupportedLocale.IT_IT,
        hasFoodProcessor: Boolean = false,
    ): ValidationResult {
        val issues = mutableListOf<ValidationIssue>()

        if (recipe.schemaVersion != 1) {
            issues += ValidationIssue(
                code = "UNSUPPORTED_SCHEMA_VERSION",
                fieldPath = "/schemaVersion",
                message = "schemaVersion deve essere 1 (ricevuto ${recipe.schemaVersion}).",
            )
        }

        val trimmedTitle = recipe.title.trim()
        if (trimmedTitle.isEmpty() || trimmedTitle.length > 120) {
            issues += ValidationIssue(
                code = "INVALID_TITLE",
                fieldPath = "/title",
                message = "title deve avere tra 1 e 120 caratteri.",
            )
        }

        if (recipe.description.length > 2000) {
            issues += ValidationIssue(
                code = "INVALID_DESCRIPTION",
                fieldPath = "/description",
                message = "description non può superare 2000 caratteri.",
            )
        }

        if (recipe.status != null && recipe.status !in VALID_STATUSES) {
            issues += ValidationIssue(
                code = "INVALID_STATUS",
                fieldPath = "/status",
                message = "status può essere solo 'draft' o 'private-publish'.",
            )
        }

        val resolvedLocale = recipe.settings.resolveLocale(defaultLocale)
        if (resolvedLocale == null) {
            issues += ValidationIssue(
                code = "UNSUPPORTED_LOCALE",
                fieldPath = "/settings/locale",
                message = "Locale '${recipe.settings.locale}' non supportato. Valori ammessi: ${
                    SupportedLocale.entries.joinToString(", ") { it.code }
                }.",
            )
        } else {
            val complexityId = recipe.settings.resolveComplexityId(resolvedLocale)
            if (complexityId == null) {
                issues += ValidationIssue(
                    code = "INVALID_COMPLEXITY",
                    fieldPath = "/settings/complexity",
                    message = "Complessità non valida per locale ${resolvedLocale.code}. Usa 'easy', 'medium', 'hard' o uno tra ${
                        resolvedLocale.validComplexityIds().sorted().joinToString(", ")
                    }.",
                )
            }
        }

        if (recipe.categoryIds.size > 8) {
            issues += ValidationIssue(
                code = "TOO_MANY_CATEGORIES",
                fieldPath = "/categoryIds",
                message = "categoryIds può contenere al massimo 8 elementi.",
            )
        }
        if (recipe.categoryIds.size != recipe.categoryIds.toSet().size) {
            issues += ValidationIssue(
                code = "DUPLICATE_CATEGORIES",
                fieldPath = "/categoryIds",
                message = "categoryIds non può contenere duplicati.",
            )
        }
        recipe.categoryIds.forEachIndexed { idx, categoryId ->
            if (categoryId !in McCatalogs.validCategoryIds) {
                issues += ValidationIssue(
                    code = "UNKNOWN_CATEGORY_ID",
                    fieldPath = "/categoryIds/$idx",
                    message = "categoryId $categoryId non presente nel catalogo MC3.0.",
                )
            }
        }

        recipe.nutrients.forEachIndexed { idx, nutrient ->
            if (nutrient.name !in VALID_NUTRIENT_NAMES) {
                issues += ValidationIssue(
                    code = "INVALID_NUTRIENT_NAME",
                    fieldPath = "/nutrients/$idx/name",
                    message = "Nutriente '${nutrient.name}' non ammesso (usa calories, carbohydrate, fat, protein).",
                )
            }
            if (!nutrient.amount.isFinite() || nutrient.amount < 0.0) {
                issues += ValidationIssue(
                    code = "INVALID_NUTRIENT_AMOUNT",
                    fieldPath = "/nutrients/$idx/amount",
                    message = "Quantità nutriente deve essere >= 0.",
                )
            }
            if (nutrient.unit.isBlank()) {
                issues += ValidationIssue(
                    code = "INVALID_NUTRIENT_UNIT",
                    fieldPath = "/nutrients/$idx/unit",
                    message = "Unità nutriente non può essere vuota.",
                )
            }
        }

        val serving = recipe.servingSize
        if (serving.amount !in 1..24) {
            issues += ValidationIssue(
                code = "INVALID_SERVING_AMOUNT",
                fieldPath = "/servingSize/amount",
                message = "servingSize.amount deve essere tra 1 e 24.",
            )
        }
        val trimmedUnit = serving.unit.trim()
        if (trimmedUnit.isEmpty() || trimmedUnit.length > 40) {
            issues += ValidationIssue(
                code = "INVALID_SERVING_UNIT",
                fieldPath = "/servingSize/unit",
                message = "servingSize.unit deve avere tra 1 e 40 caratteri.",
            )
        }
        if (serving.instruction.length > 4000) {
            issues += ValidationIssue(
                code = "INVALID_SERVING_INSTRUCTION",
                fieldPath = "/servingSize/instruction",
                message = "servingSize.instruction non può superare 4000 caratteri.",
            )
        }
        if (serving.preparationTime !in 1..1440) {
            issues += ValidationIssue(
                code = "INVALID_PREPARATION_TIME",
                fieldPath = "/servingSize/preparationTime",
                message = "servingSize.preparationTime deve essere tra 1 e 1440 minuti.",
            )
        }
        if (serving.readyInTime !in 1..2880) {
            issues += ValidationIssue(
                code = "INVALID_READY_IN_TIME",
                fieldPath = "/servingSize/readyInTime",
                message = "servingSize.readyInTime deve essere tra 1 e 2880 minuti.",
            )
        }

        if (serving.ingredientGroups.isEmpty()) {
            issues += ValidationIssue(
                code = "EMPTY_INGREDIENT_GROUPS",
                fieldPath = "/servingSize/ingredientGroups",
                message = "La ricetta deve contenere almeno un gruppo ingredienti.",
            )
        } else {
            serving.ingredientGroups.forEachIndexed { gIdx, group ->
                if (group.name.length > 80) {
                    issues += ValidationIssue(
                        code = "INVALID_GROUP_NAME",
                        fieldPath = "/servingSize/ingredientGroups/$gIdx/name",
                        message = "Il nome del gruppo ingredienti non può superare 80 caratteri.",
                    )
                }
                if (group.ingredients.isEmpty()) {
                    issues += ValidationIssue(
                        code = "EMPTY_INGREDIENTS",
                        fieldPath = "/servingSize/ingredientGroups/$gIdx/ingredients",
                        message = "Ogni gruppo ingredienti deve contenere almeno un ingrediente.",
                    )
                }
                group.ingredients.forEachIndexed { iIdx, ing ->
                    val ingPath = "/servingSize/ingredientGroups/$gIdx/ingredients/$iIdx"
                    if (ing.name.trim().isEmpty() || ing.name.trim().length > 120) {
                        issues += ValidationIssue(
                            code = "INVALID_INGREDIENT_NAME",
                            fieldPath = "$ingPath/name",
                            message = "Nome ingrediente deve avere tra 1 e 120 caratteri.",
                        )
                    }
                    if (ing.unit.length > 30) {
                        issues += ValidationIssue(
                            code = "INVALID_INGREDIENT_UNIT",
                            fieldPath = "$ingPath/unit",
                            message = "Unità ingrediente non può superare 30 caratteri.",
                        )
                    }
                    val amountInvalid = ing.amount is JsonNull ||
                        (!ing.amount.isString && ing.amount.booleanOrNull != null) ||
                        (!ing.amount.isString && ing.amount.doubleOrNull?.isFinite() != true) ||
                        ing.amount.content.isBlank()
                    if (amountInvalid) {
                        issues += ValidationIssue(
                            code = "INVALID_INGREDIENT_AMOUNT",
                            fieldPath = "$ingPath/amount",
                            message = "Quantità ingrediente deve essere un numero valido o una stringa non vuota.",
                        )
                    }
                }
            }
        }

        if (serving.steps.isEmpty()) {
            issues += ValidationIssue(
                code = "EMPTY_STEPS",
                fieldPath = "/servingSize/steps",
                message = "La ricetta deve contenere almeno un passaggio.",
            )
        } else {
            serving.steps.forEachIndexed { index, step ->
                validateStep(step, index, hasFoodProcessor, issues)
            }
        }

        return ValidationResult(issues)
    }

    private fun validateStep(
        step: RecipeStep,
        stepIndex: Int,
        hasFoodProcessor: Boolean,
        issues: MutableList<ValidationIssue>,
    ) {
        val basePath = "/servingSize/steps/$stepIndex"
        val trimmedTitle = step.title.trim()
        if (trimmedTitle.isEmpty() || trimmedTitle.length > 80) {
            issues += ValidationIssue(
                code = "INVALID_STEP_TITLE",
                stepIndex = stepIndex,
                fieldPath = "$basePath/title",
                message = "step.title deve avere tra 1 e 80 caratteri.",
            )
        }

        if (step.mode.allowsDescription) {
            if (step.description.length > 240) {
                issues += ValidationIssue(
                    code = "STEP_DESCRIPTION_TOO_LONG",
                    stepIndex = stepIndex,
                    fieldPath = "$basePath/description",
                    message = "step.description non può superare 240 caratteri.",
                )
            }
        } else if (step.description.isNotEmpty()) {
            issues += ValidationIssue(
                code = "AUTOMATIC_MODE_DESCRIPTION_FORBIDDEN",
                stepIndex = stepIndex,
                fieldPath = "$basePath/description",
                message = "step.description deve essere vuota (\"\") per modalità automatiche; usare uno step 'none' o 'scale' separato.",
            )
        }

        val modePath = "$basePath/mode"
        when (val mode = step.mode) {
            StepMode.None -> Unit

            is StepMode.Scale -> {
                if (mode.grams !in 5..5000) {
                    issues += ValidationIssue(
                        code = "SCALE_WEIGHT_OUT_OF_RANGE",
                        stepIndex = stepIndex,
                        fieldPath = "$modePath/grams",
                        message = "scale.grams deve essere tra 5 e 5000 g (ricevuto ${mode.grams}).",
                    )
                }
            }

            is StepMode.Turbo -> {
                if (mode.seconds !in 1..20) {
                    issues += ValidationIssue(
                        code = "TURBO_DURATION_OUT_OF_RANGE",
                        stepIndex = stepIndex,
                        fieldPath = "$modePath/seconds",
                        message = "turbo.seconds deve essere tra 1 e 20 s (ricevuto ${mode.seconds}).",
                    )
                }
            }

            is StepMode.ManualCooking -> {
                if (mode.temperature !in HEATING_TEMPERATURE_STEPS) {
                    issues += ValidationIssue(
                        code = "INVALID_TEMPERATURE_STEP",
                        stepIndex = stepIndex,
                        fieldPath = "$modePath/temperature",
                        message = "manualCooking.temperature (${mode.temperature} °C) non è tra gli step ammessi (0, 37, 40..130 a passi di 5).",
                    )
                }
                val totalSeconds = validateTimeParts(
                    mode.minutes,
                    mode.seconds,
                    minSeconds = 1,
                    maxSeconds = 5940,
                    maxMinutesField = 99,
                    stepIndex = stepIndex,
                    modePath = modePath,
                    modeLabel = "manualCooking",
                    issues = issues,
                )
                if (mode.speed !in 1..10) {
                    issues += ValidationIssue(
                        code = "MANUAL_SPEED_OUT_OF_RANGE",
                        stepIndex = stepIndex,
                        fieldPath = "$modePath/speed",
                        message = "manualCooking.speed deve essere tra 1 e 10 (ricevuto ${mode.speed}).",
                    )
                }
                if (mode.rotationDirection !in VALID_ROTATIONS) {
                    issues += ValidationIssue(
                        code = "INVALID_ROTATION_DIRECTION",
                        stepIndex = stepIndex,
                        fieldPath = "$modePath/rotationDirection",
                        message = "manualCooking.rotationDirection deve essere 'right' o 'left'.",
                    )
                }
                if (mode.temperature > 0 && mode.speed > 3) {
                    issues += ValidationIssue(
                        code = "HEATED_SPEED_EXCEEDED",
                        stepIndex = stepIndex,
                        fieldPath = "$modePath/speed",
                        message = "manualCooking.speed deve essere <= 3 quando temperature > 0 °C (ricevuto speed=${mode.speed}, temperature=${mode.temperature} °C).",
                    )
                }
                if (mode.rotationDirection == "left" && mode.speed > 3) {
                    issues += ValidationIssue(
                        code = "REVERSE_SPEED_EXCEEDED",
                        stepIndex = stepIndex,
                        fieldPath = "$modePath/speed",
                        message = "manualCooking.speed deve essere <= 3 quando rotationDirection è 'left' (ricevuto speed=${mode.speed}).",
                    )
                }
                if (mode.speed in 7..10 && totalSeconds != null && totalSeconds > 600) {
                    issues += ValidationIssue(
                        code = "FAST_SPEED_DURATION_EXCEEDED",
                        stepIndex = stepIndex,
                        fieldPath = "$modePath/minutes",
                        message = "A velocità 7-10 la durata massima è 600 secondi (10 minuti) per step (ricevuto ${totalSeconds} s).",
                    )
                }
            }

            is StepMode.Roast -> {
                if (mode.temperature !in HEATING_TEMPERATURE_STEPS) {
                    issues += ValidationIssue(
                        code = "INVALID_TEMPERATURE_STEP",
                        stepIndex = stepIndex,
                        fieldPath = "$modePath/temperature",
                        message = "roast.temperature (${mode.temperature} °C) non è tra gli step ammessi.",
                    )
                }
                validateTimeParts(mode.minutes, mode.seconds, 0, 840, 14, stepIndex, modePath, "roast", issues)
            }

            is StepMode.SolidDoughKnead -> {
                validateTimeParts(mode.minutes, mode.seconds, 45, 240, 4, stepIndex, modePath, "solidDoughKnead", issues)
            }

            is StepMode.SoftDoughKnead -> {
                validateTimeParts(mode.minutes, mode.seconds, 45, 240, 4, stepIndex, modePath, "softDoughKnead", issues)
            }

            is StepMode.LiquidDoughKnead -> {
                validateTimeParts(mode.minutes, mode.seconds, 45, 360, 6, stepIndex, modePath, "liquidDoughKnead", issues)
            }

            is StepMode.Steam -> {
                validateTimeParts(mode.minutes, mode.seconds, 0, 3600, 60, stepIndex, modePath, "steam", issues)
            }

            is StepMode.SousVide -> {
                if (mode.temperature !in 40..85) {
                    issues += ValidationIssue(
                        code = "SOUS_VIDE_TEMP_OUT_OF_RANGE",
                        stepIndex = stepIndex,
                        fieldPath = "$modePath/temperature",
                        message = "sousVide.temperature deve essere tra 40 e 85 °C (ricevuto ${mode.temperature}).",
                    )
                }
                validateTimeParts(mode.minutes, mode.seconds, 15 * 60, 720 * 60, 720, stepIndex, modePath, "sousVide", issues)
            }

            is StepMode.SlowCooking -> {
                if (mode.temperature !in LOW_TEMPERATURE_STEPS) {
                    issues += ValidationIssue(
                        code = "INVALID_TEMPERATURE_STEP",
                        stepIndex = stepIndex,
                        fieldPath = "$modePath/temperature",
                        message = "slowCooking.temperature (${mode.temperature} °C) deve essere tra 37 e 95 °C a passi di 5.",
                    )
                }
                validateTimeParts(mode.minutes, mode.seconds, 15 * 60, 480 * 60, 480, stepIndex, modePath, "slowCooking", issues)
            }

            is StepMode.CookingEggs -> {
                if (mode.size !in VALID_EGG_SIZES) {
                    issues += ValidationIssue(
                        code = "INVALID_EGG_SIZE",
                        stepIndex = stepIndex,
                        fieldPath = "$modePath/size",
                        message = "cookingEggs.size deve essere 'small', 'medium' o 'large'.",
                    )
                }
                if (mode.texture !in VALID_EGG_TEXTURES) {
                    issues += ValidationIssue(
                        code = "INVALID_EGG_TEXTURE",
                        stepIndex = stepIndex,
                        fieldPath = "$modePath/texture",
                        message = "cookingEggs.texture deve essere 'soft', 'waxy_soft' o 'hard'.",
                    )
                }
            }

            is StepMode.Precleaning -> {
                if (mode.duration !in VALID_PRECLEANING_DURATIONS) {
                    issues += ValidationIssue(
                        code = "INVALID_PRECLEANING_DURATION",
                        stepIndex = stepIndex,
                        fieldPath = "$modePath/duration",
                        message = "precleaning.duration deve essere 'short' o 'long'.",
                    )
                }
            }

            is StepMode.Fermentation -> {
                if (mode.temperature !in FERMENTATION_TEMPERATURE_STEPS) {
                    issues += ValidationIssue(
                        code = "INVALID_TEMPERATURE_STEP",
                        stepIndex = stepIndex,
                        fieldPath = "$modePath/temperature",
                        message = "fermentation.temperature (${mode.temperature} °C) deve essere tra 37 e 65 °C a passi di 5.",
                    )
                }
                validateTimeParts(mode.minutes, mode.seconds, 30 * 60, 720 * 60, 720, stepIndex, modePath, "fermentation", issues)
            }

            is StepMode.RiceCooking -> {
                validateTimeParts(mode.minutes, mode.seconds, 1200, 2400, 40, stepIndex, modePath, "riceCooking", issues)
            }

            is StepMode.FoodProcessor -> {
                if (!hasFoodProcessor) {
                    issues += ValidationIssue(
                        code = "FOOD_PROCESSOR_DISABLED",
                        stepIndex = stepIndex,
                        fieldPath = "$modePath/type",
                        message = "La modalità foodProcessor non è consentita: l'accessorio affettaverdure è disabilitato nelle Impostazioni.",
                    )
                }
                validateTimeParts(mode.minutes, mode.seconds, 1, 300, 5, stepIndex, modePath, "foodProcessor", issues)
            }

            is StepMode.Puree -> {
                validateTimeParts(mode.minutes, mode.seconds, 30, 120, 2, stepIndex, modePath, "puree", issues)
            }

            is StepMode.Smoothie -> {
                validateTimeParts(mode.minutes, mode.seconds, 30, 120, 2, stepIndex, modePath, "smoothie", issues)
            }

            is StepMode.HeatWater -> {
                if (mode.temperature !in HEAT_WATER_TEMPERATURE_STEPS) {
                    issues += ValidationIssue(
                        code = "INVALID_TEMPERATURE_STEP",
                        stepIndex = stepIndex,
                        fieldPath = "$modePath/temperature",
                        message = "heatWater.temperature (${mode.temperature} °C) deve essere tra 37 e 100 °C a passi di 5.",
                    )
                }
            }
        }
    }

    private fun validateTimeParts(
        minutes: Int,
        seconds: Int,
        minSeconds: Int,
        maxSeconds: Int,
        maxMinutesField: Int,
        stepIndex: Int,
        modePath: String,
        modeLabel: String,
        issues: MutableList<ValidationIssue>,
    ): Int? {
        var validParts = true
        if (minutes < 0 || minutes > maxMinutesField) {
            validParts = false
            issues += ValidationIssue(
                code = "TIME_MINUTES_OUT_OF_RANGE",
                stepIndex = stepIndex,
                fieldPath = "$modePath/minutes",
                message = "$modeLabel.minutes deve essere tra 0 e $maxMinutesField (ricevuto $minutes).",
            )
        }
        if (seconds !in 0..59) {
            validParts = false
            issues += ValidationIssue(
                code = "TIME_SECONDS_OUT_OF_RANGE",
                stepIndex = stepIndex,
                fieldPath = "$modePath/seconds",
                message = "$modeLabel.seconds deve essere tra 0 e 59 (ricevuto $seconds).",
            )
        }
        if (!validParts) return null

        val totalSeconds = minutes * 60 + seconds
        if (totalSeconds !in minSeconds..maxSeconds) {
            issues += ValidationIssue(
                code = "DURATION_OUT_OF_RANGE",
                stepIndex = stepIndex,
                fieldPath = "$modePath/minutes",
                message = "$modeLabel richiede una durata totale tra $minSeconds e $maxSeconds secondi (ricevuto $totalSeconds s).",
            )
        }
        return totalSeconds
    }
}
