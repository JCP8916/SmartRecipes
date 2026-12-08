package com.local.smartrecipesbridge.core.recipe

import com.local.smartrecipesbridge.core.mc.McProtocolConfig
import com.local.smartrecipesbridge.core.mc.SupportedLocale
import kotlin.math.roundToInt

/**
 * Deterministic mapper from validated `RecipeInput` to the exact `SmartRecipePayload`
 * consumed by POST /proxy-api -> api/v3/auth/user/recipes/.
 */
object MonsieurCuisineMapper {

    fun map(
        input: RecipeInput,
        defaultLocale: SupportedLocale = SupportedLocale.IT_IT,
        thumbnailMediaId: Int? = null,
        detailsImageMediaId: Int? = null,
    ): SmartRecipePayload {
        val locale = input.settings.resolveLocale(defaultLocale)
            ?: throw IllegalArgumentException("Locale non supportato: ${input.settings.locale}")
        val complexityId = input.settings.resolveComplexityId(locale)
            ?: throw IllegalArgumentException("Complessità non valida per locale ${locale.code}")

        val mappedGroups = input.servingSize.ingredientGroups.mapIndexed { groupIndex, group ->
            val groupName = group.name.trim().ifEmpty {
                if (groupIndex == 0) {
                    locale.defaultIngredientGroupName
                } else {
                    "${locale.defaultIngredientGroupName} ${groupIndex + 1}"
                }
            }
            RawIngredientGroup(
                name = groupName,
                isDefault = groupIndex == 0,
                order = groupIndex,
                ingredients = group.ingredients.mapIndexed { ingredientIndex, ing ->
                    RawIngredient(
                        name = ing.name,
                        isOptional = ing.isOptional,
                        unit = ing.unit,
                        amount = ing.amount.content,
                        systemIngredientId = null,
                        order = ingredientIndex + 1,
                        ingredientCategory = null,
                        iconUrl = null,
                    )
                },
            )
        }

        val mappedSteps = input.servingSize.steps.mapIndexed { index, step ->
            val description = if (step.mode.allowsDescription) {
                step.description.take(240)
            } else {
                ""
            }
            RawStep(
                title = step.title.take(80),
                description = description,
                duration = null,
                mode = mapMode(step.mode),
                videoMedia = null,
                order = index,
            )
        }

        return SmartRecipePayload(
            status = input.status ?: "draft",
            source = "member",
            languageLocale = locale.code,
            deviceTypeIds = listOf(McProtocolConfig.MONSIEUR_CUISINE_SMART_DEVICE_TYPE_ID),
            title = input.title,
            description = input.description,
            thumbnail = RawMediaRef(
                portraitMediaId = thumbnailMediaId,
                landscapeMediaId = thumbnailMediaId,
            ),
            detailsImage = RawMediaRef(
                portraitMediaId = detailsImageMediaId,
                landscapeMediaId = detailsImageMediaId,
            ),
            complexityId = complexityId,
            allowSocialSharing = false,
            categoryIds = input.categoryIds,
            nutrients = input.nutrients.map { nutrient ->
                RawNutrient(
                    name = nutrient.name,
                    unit = nutrient.unit,
                    amount = nutrient.amount.roundToInt(),
                )
            },
            servingSizes = listOf(
                RawServingSize(
                    amount = input.servingSize.amount,
                    maxServing = null,
                    instruction = input.servingSize.instruction,
                    unit = input.servingSize.unit,
                    isDefault = true,
                    preparationTime = input.servingSize.preparationTime,
                    readyInTime = input.servingSize.readyInTime,
                    ingredientGroups = mappedGroups,
                    steps = mappedSteps,
                    order = 0,
                ),
            ),
        )
    }

    fun mapMode(mode: StepMode): RawSmartMode? = when (mode) {
        StepMode.None -> null

        is StepMode.ManualCooking -> RawSmartMode.DeviceMode(
            type = "customized",
            deviceSettings = listOf(
                RawDeviceSetting(
                    order = 0,
                    temperature = mode.temperature,
                    time = mode.minutes * 60 + mode.seconds,
                    speed = mode.speed,
                    clockwise = mode.rotationDirection == "right",
                ),
            ),
        )

        is StepMode.Turbo -> RawSmartMode.DeviceMode(
            type = "turbo",
            deviceSettings = listOf(
                RawDeviceSetting(order = 0, time = mode.seconds),
            ),
        )

        is StepMode.Scale -> RawSmartMode.DeviceMode(
            type = "scale",
            deviceSettings = listOf(
                RawDeviceSetting(order = 0, weight = mode.grams),
            ),
        )

        is StepMode.Roast -> RawSmartMode.DeviceMode(
            type = "roasting",
            deviceSettings = listOf(
                RawDeviceSetting(
                    order = 0,
                    temperature = mode.temperature,
                    time = mode.minutes * 60 + mode.seconds,
                ),
            ),
        )

        is StepMode.SolidDoughKnead -> timeDeviceMode("kneading_solid_dough", mode.minutes, mode.seconds)
        is StepMode.SoftDoughKnead -> timeDeviceMode("kneading_soft_dough", mode.minutes, mode.seconds)
        is StepMode.LiquidDoughKnead -> timeDeviceMode("kneading_liquid_dough", mode.minutes, mode.seconds)
        is StepMode.Steam -> timeDeviceMode("steaming", mode.minutes, mode.seconds)

        is StepMode.SousVide -> RawSmartMode.DeviceMode(
            type = "sous_vide",
            deviceSettings = listOf(
                RawDeviceSetting(
                    order = 0,
                    temperature = mode.temperature,
                    time = mode.minutes * 60 + mode.seconds,
                ),
            ),
        )

        is StepMode.SlowCooking -> RawSmartMode.DeviceMode(
            type = "slow_cooking",
            deviceSettings = listOf(
                RawDeviceSetting(
                    order = 0,
                    temperature = mode.temperature,
                    time = mode.minutes * 60 + mode.seconds,
                ),
            ),
        )

        is StepMode.CookingEggs -> RawSmartMode.CookingEggsMode(
            size = mode.size,
            texture = mode.texture,
        )

        is StepMode.Precleaning -> RawSmartMode.PrecleaningMode(
            duration = mode.duration,
        )

        is StepMode.Fermentation -> RawSmartMode.DeviceMode(
            type = "fermentation",
            deviceSettings = listOf(
                RawDeviceSetting(
                    order = 0,
                    temperature = mode.temperature,
                    time = mode.minutes * 60 + mode.seconds,
                ),
            ),
        )

        is StepMode.RiceCooking -> timeDeviceMode("rice_cooking", mode.minutes, mode.seconds)
        is StepMode.FoodProcessor -> timeDeviceMode("food_processor", mode.minutes, mode.seconds)
        is StepMode.Puree -> timeDeviceMode("puree", mode.minutes, mode.seconds)
        is StepMode.Smoothie -> timeDeviceMode("smoothie", mode.minutes, mode.seconds)

        is StepMode.HeatWater -> RawSmartMode.DeviceMode(
            type = "heat_water",
            deviceSettings = listOf(
                RawDeviceSetting(order = 0, temperature = mode.temperature),
            ),
        )
    }

    private fun timeDeviceMode(type: String, minutes: Int, seconds: Int): RawSmartMode.DeviceMode =
        RawSmartMode.DeviceMode(
            type = type,
            deviceSettings = listOf(
                RawDeviceSetting(order = 0, time = minutes * 60 + seconds),
            ),
        )
}
