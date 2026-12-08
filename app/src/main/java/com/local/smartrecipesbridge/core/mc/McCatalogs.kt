package com.local.smartrecipesbridge.core.mc

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

enum class SupportedLocale(
    val code: String,
    val languageCode: String,
    val defaultIngredientGroupName: String,
    val createRecipePath: String,
    val complexityEasyId: Int,
    val complexityMediumId: Int,
    val complexityHardId: Int,
) {
    IT_IT(
        code = "it-IT",
        languageCode = "it",
        defaultIngredientGroupName = "Ingredienti",
        createRecipePath = "/it/create-recipe?devices=mc-smart",
        complexityEasyId = 109,
        complexityMediumId = 100,
        complexityHardId = 105,
    ),
    EN_US(
        code = "en-US",
        languageCode = "en",
        defaultIngredientGroupName = "Ingredients",
        createRecipePath = "/en/create-recipe?devices=mc-smart",
        complexityEasyId = 22,
        complexityMediumId = 16,
        complexityHardId = 20,
    ),
    DE_DE(
        code = "de-DE",
        languageCode = "de",
        defaultIngredientGroupName = "Allgemeine Zutaten",
        createRecipePath = "/de/create-recipe?devices=mc-smart",
        complexityEasyId = 142,
        complexityMediumId = 99,
        complexityHardId = 104,
    ),
    FR_FR(
        code = "fr-FR",
        languageCode = "fr",
        defaultIngredientGroupName = "Ingrédients",
        createRecipePath = "/fr/creer-une-recette?devices=mc-smart",
        complexityEasyId = 108,
        complexityMediumId = 98,
        complexityHardId = 103,
    ),
    PL_PL(
        code = "pl-PL",
        languageCode = "pl",
        defaultIngredientGroupName = "Składniki",
        createRecipePath = "/pl/create-recipe?devices=mc-smart",
        complexityEasyId = 159,
        complexityMediumId = 102,
        complexityHardId = 106,
    ),
    CS_CZ(
        code = "cs-CZ",
        languageCode = "cs",
        defaultIngredientGroupName = "Suroviny",
        createRecipePath = "/cs/vytvorit-recept?devices=mc-smart",
        complexityEasyId = 537,
        complexityMediumId = 536,
        complexityHardId = 538,
    );

    fun validComplexityIds(): Set<Int> = setOf(complexityEasyId, complexityMediumId, complexityHardId)

    fun complexityIdForAlias(alias: String): Int? = when (alias.trim().lowercase()) {
        "easy" -> complexityEasyId
        "medium" -> complexityMediumId
        "hard" -> complexityHardId
        else -> null
    }
}

data class CategoryMeta(
    val key: String,
    val id: Int,
    val order: Int,
)

/**
 * Bundled static catalogs extracted from src/catalogs/catalogs.ts, src/locales/locales.ts,
 * and src/mc/urls.ts in alexeibespalov/smart-recipe-for-claude@534ad61.
 */
object McCatalogs {

    val categories: List<CategoryMeta> = listOf(
        CategoryMeta("saucesAndDips", 220, 1),
        CategoryMeta("soupsAndStews", 228, 2),
        CategoryMeta("salads", 236, 3),
        CategoryMeta("sideDishes", 244, 4),
        CategoryMeta("snacks", 252, 5),
        CategoryMeta("mainDishes", 260, 6),
        CategoryMeta("babyFood", 268, 7),
        CategoryMeta("drinks", 276, 8),
        CategoryMeta("onePotAllInOne", 284, 9),
        CategoryMeta("desserts", 308, 11),
        CategoryMeta("baking", 316, 12),
        CategoryMeta("breakfast", 324, 13),
        CategoryMeta("dinner", 332, 14),
        CategoryMeta("starters", 340, 15),
        CategoryMeta("jamAndJelly", 348, 16),
        CategoryMeta("germanCuisine", 471, 18),
        CategoryMeta("frenchCuisine", 472, 19),
        CategoryMeta("italianCuisine", 473, 20),
        CategoryMeta("polishCuisine", 498, 21),
        CategoryMeta("spanishCuisine", 499, 22),
        CategoryMeta("foodProcessor", 554, 0),
        CategoryMeta("vegan", 579, 0),
        CategoryMeta("vegetarian", 588, 0),
    )

    val validCategoryIds: Set<Int> = categories.mapTo(linkedSetOf()) { it.id }

    private val localeAliases: Map<String, SupportedLocale> = mapOf(
        "cs" to SupportedLocale.CS_CZ,
        "cs-cz" to SupportedLocale.CS_CZ,
        "cz" to SupportedLocale.CS_CZ,
        "de" to SupportedLocale.DE_DE,
        "de-de" to SupportedLocale.DE_DE,
        "en" to SupportedLocale.EN_US,
        "en-us" to SupportedLocale.EN_US,
        "fr" to SupportedLocale.FR_FR,
        "fr-fr" to SupportedLocale.FR_FR,
        "it" to SupportedLocale.IT_IT,
        "it-it" to SupportedLocale.IT_IT,
        "pl" to SupportedLocale.PL_PL,
        "pl-pl" to SupportedLocale.PL_PL,
    )

    fun normalizeSupportedLocale(value: String?): SupportedLocale? {
        if (value.isNullOrBlank()) return null
        return localeAliases[value.trim().lowercase()]
    }

    fun createRecipeUrl(
        locale: SupportedLocale,
        baseUrl: String = McProtocolConfig.DEFAULT_BASE_URL,
    ): String = "${baseUrl.trimEnd('/')}${locale.createRecipePath}"

    fun recipeUrl(
        recipeId: String,
        locale: SupportedLocale,
        baseUrl: String = McProtocolConfig.DEFAULT_BASE_URL,
    ): String = "${createRecipeUrl(locale, baseUrl)}&recipe-id=${
        URLEncoder.encode(recipeId, StandardCharsets.UTF_8.name())
    }"

    fun ssoLoginUrl(
        locale: SupportedLocale,
        baseUrl: String = McProtocolConfig.DEFAULT_BASE_URL,
    ): String {
        val cleanBase = baseUrl.trimEnd('/')
        val redirectUri = "$cleanBase/${locale.languageCode}/create-recipe"
        val encodedRedirect = URLEncoder.encode(redirectUri, StandardCharsets.UTF_8.name())
        return "$cleanBase/${locale.languageCode}/sso/login?redirect_uri=$encodedRedirect"
    }
}
