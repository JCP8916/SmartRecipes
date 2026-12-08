package com.local.smartrecipesbridge.core.recipe

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.nio.charset.StandardCharsets

sealed interface SanitizeResult {
    data class Success(val jsonString: String) : SanitizeResult

    sealed class Failure(val reason: String) : SanitizeResult {
        data object EmptyInput : Failure("Il testo incollato o condiviso è vuoto.")
        data class InputTooLarge(val actualBytes: Int, val maxBytes: Int) : Failure(
            "Input troppo grande ($actualBytes byte; limite massimo $maxBytes byte).",
        )

        data class NoValidJsonObject(val detail: String) : Failure(detail)
    }
}

/**
 * Extracts a valid top-level JSON object from conversational AI chat messages
 * (e.g. Gemini responses containing prose, Markdown fences, BOM, or NBSP).
 */
object JsonSanitizer {

    const val MAX_INPUT_BYTES: Int = 512 * 1024

    private val parser = Json {
        isLenient = false
    }

    private val fencedBlockRegex = Regex("```([^\\r\\n`]*)\\r?\\n([\\s\\S]*?)```")

    suspend fun sanitizeAsync(
        rawText: String,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): SanitizeResult = withContext(dispatcher) {
        sanitize(rawText)
    }

    fun sanitize(rawText: String): SanitizeResult {
        if (rawText.isBlank()) return SanitizeResult.Failure.EmptyInput

        val byteSize = rawText.toByteArray(StandardCharsets.UTF_8).size
        if (byteSize > MAX_INPUT_BYTES) {
            return SanitizeResult.Failure.InputTooLarge(byteSize, MAX_INPUT_BYTES)
        }

        val cleanedInput = stripBomAndOutsideNbsp(rawText).trim()
        if (cleanedInput.isEmpty()) return SanitizeResult.Failure.EmptyInput

        // 1. Prioritize explicit ```json fenced blocks, then bare ``` fenced blocks.
        val jsonTaggedBlocks = mutableListOf<String>()
        val bareBlocks = mutableListOf<String>()
        for (match in fencedBlockRegex.findAll(cleanedInput)) {
            val langTag = match.groupValues[1].trim().lowercase()
            val body = stripBomAndOutsideNbsp(match.groupValues[2]).trim()
            if (body.isEmpty()) continue
            if (langTag == "json") {
                jsonTaggedBlocks += body
            } else if (langTag.isEmpty()) {
                bareBlocks += body
            }
        }

        for (candidate in jsonTaggedBlocks + bareBlocks) {
            if (isValidJsonObject(candidate)) {
                return SanitizeResult.Success(candidate)
            }
            extractFirstValidBalancedObject(candidate)?.let {
                return SanitizeResult.Success(it)
            }
        }

        // 2. Direct full-input check.
        if (cleanedInput.startsWith("{") && isValidJsonObject(cleanedInput)) {
            return SanitizeResult.Success(cleanedInput)
        }

        // 3. Fallback: JSON-string-aware depth-0 balanced { ... } scanner.
        extractFirstValidBalancedObject(cleanedInput)?.let {
            return SanitizeResult.Success(it)
        }

        return SanitizeResult.Failure.NoValidJsonObject(
            "Nessun oggetto JSON valido trovato nel testo fornito.",
        )
    }

    private fun extractFirstValidBalancedObject(text: String): String? {
        var index = 0
        val length = text.length
        while (index < length) {
            val start = text.indexOf('{', index)
            if (start < 0) return null

            val end = findMatchingClosingBrace(text, start)
            if (end > start) {
                val candidate = stripBomAndOutsideNbsp(text.substring(start, end + 1)).trim()
                if (isValidJsonObject(candidate)) {
                    return candidate
                }
                index = end + 1
            } else {
                index = start + 1
            }
        }
        return null
    }

    private fun findMatchingClosingBrace(text: String, openIndex: Int): Int {
        var depth = 0
        var inString = false
        var escaped = false

        for (i in openIndex until text.length) {
            val ch = text[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
                continue
            }

            when (ch) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return -1
    }

    private fun isValidJsonObject(candidate: String): Boolean {
        if (!candidate.startsWith("{") || !candidate.endsWith("}")) return false
        return try {
            parser.parseToJsonElement(candidate) is JsonObject
        } catch (_: Exception) {
            false
        }
    }

    private fun stripBomAndOutsideNbsp(input: String): String {
        val sb = StringBuilder(input.length)
        var inString = false
        var escaped = false

        for (ch in input) {
            if (ch == '\uFEFF' && !inString) {
                continue
            }
            if (inString) {
                sb.append(ch)
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
                continue
            }
            when (ch) {
                '"' -> {
                    inString = true
                    sb.append(ch)
                }
                '\u00A0' -> sb.append(' ')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }
}
