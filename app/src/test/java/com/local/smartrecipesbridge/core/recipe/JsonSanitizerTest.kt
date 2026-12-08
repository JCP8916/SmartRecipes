package com.local.smartrecipesbridge.core.recipe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonSanitizerTest {

    @Test
    fun sanitize_pureJsonObject_returnsJson() {
        val raw = """{"title":"Risotto","schemaVersion":1}"""
        val result = JsonSanitizer.sanitize(raw)
        assertTrue(result is SanitizeResult.Success)
        assertEquals(raw, (result as SanitizeResult.Success).jsonString)
    }

    @Test
    fun sanitize_jsonMarkdownFenceWithChatter_extractsInnerJson() {
        val raw = """
            Ecco la ricetta pronta per Monsieur Cuisine Smart!
            ```json
            {"title":"Risotto allo zafferano","schemaVersion":1}
            ```
            Buon appetito!
        """.trimIndent()
        val result = JsonSanitizer.sanitize(raw)
        assertTrue(result is SanitizeResult.Success)
        assertEquals(
            """{"title":"Risotto allo zafferano","schemaVersion":1}""",
            (result as SanitizeResult.Success).jsonString,
        )
    }

    @Test
    fun sanitize_bareMarkdownFence_extractsInnerJson() {
        val raw = """
            Ecco il blocco:
            ```
            {"title":"Zuppa","schemaVersion":1}
            ```
        """.trimIndent()
        val result = JsonSanitizer.sanitize(raw)
        assertTrue(result is SanitizeResult.Success)
        assertEquals(
            """{"title":"Zuppa","schemaVersion":1}""",
            (result as SanitizeResult.Success).jsonString,
        )
    }

    @Test
    fun sanitize_conversationalBracesAndEscapedBracesInsideStrings_succeeds() {
        val raw = """Nota iniziale {non è json} seguita dal payload reale: {"title":"Pasta {al \"sugo\"}","note":"chiusura } interna"} e testo {finale}"""
        val result = JsonSanitizer.sanitize(raw)
        assertTrue(result is SanitizeResult.Success)
        assertEquals(
            """{"title":"Pasta {al \"sugo\"}","note":"chiusura } interna"}""",
            (result as SanitizeResult.Success).jsonString,
        )
    }

    @Test
    fun sanitize_multipleFencedBlocks_prefersFirstValidJsonTaggedBlock() {
        val raw = """
            ```text
            not json
            ```
            ```json
            {"title":"Primo blocco JSON"}
            ```
            ```json
            {"title":"Secondo blocco JSON"}
            ```
        """.trimIndent()
        val result = JsonSanitizer.sanitize(raw)
        assertTrue(result is SanitizeResult.Success)
        assertEquals(
            """{"title":"Primo blocco JSON"}""",
            (result as SanitizeResult.Success).jsonString,
        )
    }

    @Test
    fun sanitize_stripsUtf8BomAndOutsideNbsp() {
        val raw = "\uFEFF{\u00A0\"title\":\u00A0\"Risotto\u00A0cremoso\"\u00A0}"
        val result = JsonSanitizer.sanitize(raw)
        assertTrue(result is SanitizeResult.Success)
        assertEquals(
            "{ \"title\": \"Risotto\u00A0cremoso\" }",
            (result as SanitizeResult.Success).jsonString,
        )
    }

    @Test
    fun sanitize_inputOver512Kb_returnsInputTooLarge() {
        val oversized = "{\"title\":\"" + "a".repeat(JsonSanitizer.MAX_INPUT_BYTES + 100) + "\"}"
        val result = JsonSanitizer.sanitize(oversized)
        assertTrue(result is SanitizeResult.Failure.InputTooLarge)
    }

    @Test
    fun sanitize_malformedOrEmpty_returnsFailure() {
        assertTrue(JsonSanitizer.sanitize("   ") is SanitizeResult.Failure.EmptyInput)
        assertTrue(
            JsonSanitizer.sanitize("Testo senza JSON { rotto") is SanitizeResult.Failure.NoValidJsonObject,
        )
    }
}
