package com.local.smartrecipesbridge.core.recipe

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

@Serializable
data class SmartRecipePayload(
    val status: String = "draft",
    val source: String = "member",
    val languageLocale: String,
    val deviceTypeIds: List<Int> = listOf(13),
    val title: String,
    val description: String,
    val thumbnail: RawMediaRef,
    val detailsImage: RawMediaRef,
    val complexityId: Int,
    val allowSocialSharing: Boolean = false,
    val categoryIds: List<Int>,
    val nutrients: List<RawNutrient>,
    val servingSizes: List<RawServingSize>,
)

@Serializable
data class RawMediaRef(
    val portraitMediaId: Int? = null,
    val landscapeMediaId: Int? = null,
)

@Serializable
data class RawNutrient(
    val name: String,
    val unit: String,
    val amount: Int,
)

@Serializable
data class RawServingSize(
    val amount: Int,
    val maxServing: Int? = null,
    val instruction: String,
    val unit: String,
    val isDefault: Boolean = true,
    val preparationTime: Int,
    val readyInTime: Int,
    val ingredientGroups: List<RawIngredientGroup>,
    val steps: List<RawStep>,
    val order: Int = 0,
)

@Serializable
data class RawIngredientGroup(
    val name: String,
    val isDefault: Boolean,
    val order: Int,
    val ingredients: List<RawIngredient>,
)

@Serializable
data class RawIngredient(
    val name: String,
    val isOptional: Boolean,
    val unit: String,
    val amount: String,
    val systemIngredientId: Int? = null,
    val order: Int,
    val ingredientCategory: String? = null,
    val iconUrl: String? = null,
)

@Serializable
data class RawStep(
    val title: String,
    val description: String,
    val duration: Int? = null,
    val mode: RawSmartMode?,
    val videoMedia: String? = null,
    val order: Int,
)

@Serializable(with = RawDeviceSettingSerializer::class)
data class RawDeviceSetting(
    val order: Int = 0,
    val time: Int? = null,
    val temperature: Int? = null,
    val speed: Int? = null,
    val clockwise: Boolean? = null,
    val weight: Int? = null,
)

@Serializable(with = RawSmartModeSerializer::class)
sealed interface RawSmartMode {
    val type: String

    data class DeviceMode(
        override val type: String,
        val deviceSettings: List<RawDeviceSetting>,
    ) : RawSmartMode

    data class CookingEggsMode(
        val size: String,
        val texture: String,
    ) : RawSmartMode {
        override val type: String = "cooking_eggs"
    }

    data class PrecleaningMode(
        val duration: String,
    ) : RawSmartMode {
        override val type: String = "precleaning"
    }
}

object RawDeviceSettingSerializer : KSerializer<RawDeviceSetting> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("RawDeviceSetting")

    override fun serialize(encoder: Encoder, value: RawDeviceSetting) {
        val jsonEncoder = encoder as? JsonEncoder
            ?: error("RawDeviceSettingSerializer supports JSON encoding only.")
        val obj = buildJsonObject {
            put("order", value.order)
            value.temperature?.let { put("temperature", it) }
            value.time?.let { put("time", it) }
            value.speed?.let { put("speed", it) }
            value.clockwise?.let { put("clockwise", it) }
            value.weight?.let { put("weight", it) }
        }
        jsonEncoder.encodeJsonElement(obj)
    }

    override fun deserialize(decoder: Decoder): RawDeviceSetting {
        throw UnsupportedOperationException("RawDeviceSetting is outbound-only.")
    }
}

object RawSmartModeSerializer : KSerializer<RawSmartMode> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("RawSmartMode")

    override fun serialize(encoder: Encoder, value: RawSmartMode) {
        val jsonEncoder = encoder as? JsonEncoder
            ?: error("RawSmartModeSerializer supports JSON encoding only.")
        val obj = when (value) {
            is RawSmartMode.DeviceMode -> buildJsonObject {
                put("type", value.type)
                put("modeSetting", JsonNull)
                put(
                    "deviceSettings",
                    JsonArray(
                        value.deviceSettings.map { setting ->
                            jsonEncoder.json.encodeToJsonElement(RawDeviceSettingSerializer, setting)
                        },
                    ),
                )
            }

            is RawSmartMode.CookingEggsMode -> buildJsonObject {
                put("type", value.type)
                put(
                    "modeSetting",
                    buildJsonObject {
                        put("size", value.size)
                        put("texture", value.texture)
                    },
                )
            }

            is RawSmartMode.PrecleaningMode -> buildJsonObject {
                put("type", value.type)
                put(
                    "modeSetting",
                    buildJsonObject {
                        put("duration", value.duration)
                    },
                )
            }
        }
        jsonEncoder.encodeJsonElement(obj)
    }

    override fun deserialize(decoder: Decoder): RawSmartMode {
        throw UnsupportedOperationException("RawSmartMode is outbound-only.")
    }
}

object SmartRecipePayloadJson {
    @OptIn(ExperimentalSerializationApi::class)
    val json: Json = Json {
        encodeDefaults = true
        explicitNulls = true
    }

    fun toJsonObject(payload: SmartRecipePayload): JsonObject =
        json.encodeToJsonElement(SmartRecipePayload.serializer(), payload).jsonObject

    fun toJsonString(payload: SmartRecipePayload): String =
        json.encodeToString(SmartRecipePayload.serializer(), payload)
}
