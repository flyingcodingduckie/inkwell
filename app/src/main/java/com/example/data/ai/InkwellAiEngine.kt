package com.example.data.ai

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "InkwellAiEngine"
private const val PRIMARY_MODEL = "gemini-4-hydrogen"
private const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val KEYBOARD_TIMEOUT_MS = 18_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

class InkwellAiEngine {

    private val analysisSchema = Schema.obj(
        properties = mapOf(
            "correctedText" to Schema.string(
                description = "The full input text with all recommended grammar, spelling, clarity, and tone fixes applied."
            ),
            "score" to Schema.integer(
                description = "Overall writing quality score from 0 to 100."
            ),
            "readabilityLevel" to Schema.string(
                description = "Short readability label such as 'Crisp', 'Easy', 'Clear', 'Standard', or 'Dense'."
            ),
            "detectedLanguageCode" to Schema.string(
                description = "Two-letter ISO 639-1 language code of the input text, e.g. en, es, fr, de, it, pt, nl, ja, ko, zh."
            ),
            "detectedLanguageName" to Schema.string(
                description = "English display name of the detected language, e.g. English, Spanish, French."
            ),
            "detectedTones" to Schema.array(
                items = Schema.string(),
                description = "Up to 3 short tone adjectives describing the text, e.g. Friendly, Direct, Polite."
            ),
            "summary" to Schema.string(
                description = "One short, encouraging sentence summarizing the feedback in English or matching the text's language."
            ),
            "issues" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "category" to Schema.enumeration(
                            values = listOf("grammar", "spelling", "clarity", "engagement", "tone"),
                            description = "The type of writing issue."
                        ),
                        "original" to Schema.string(
                            description = "Exact verbatim substring copied from the user's input text that needs changing."
                        ),
                        "replacement" to Schema.string(
                            description = "The suggested replacement substring."
                        ),
                        "explanation" to Schema.string(
                            description = "A crisp 1-sentence reason for this change."
                        )
                    )
                ),
                description = "List of concrete, non-overlapping edits ordered from first to last occurrence."
            )
        )
    )

    private val analysisSystemInstruction = content {
        text(
            "You are Inkwell, an expert multilingual copy editor and writing assistant. " +
                "Analyze the user's text carefully for grammar, spelling, accents/diacritics, punctuation, clarity, word choice, and tone. " +
                "Rules:\n" +
                "1. Every issue's 'original' field MUST be an exact verbatim substring from the input text.\n" +
                "2. Keep edits minimal, natural, and faithful to the writer's voice and language.\n" +
                "3. Never flag words listed under 'Ignore words'.\n" +
                "4. If the text has no errors, return an empty issues list and a score of 96-100.\n" +
                "5. Keep explanations concise (under 14 words) and helpful.\n" +
                "6. Always report detectedLanguageCode (ISO 639-1) and detectedLanguageName accurately."
        )
    }

    private fun analysisConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = analysisSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private fun rewriteConfig(level: ThinkingLevel) = generationConfig {
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryAnalysisModel by lazy {
        Firebase.ai.generativeModel(
            modelName = PRIMARY_MODEL,
            generationConfig = analysisConfig(ThinkingLevel.LOW),
            systemInstruction = analysisSystemInstruction
        )
    }

    private val fallbackAnalysisModel by lazy {
        Firebase.ai.generativeModel(
            modelName = FALLBACK_MODEL,
            generationConfig = analysisConfig(ThinkingLevel.MINIMAL),
            systemInstruction = analysisSystemInstruction
        )
    }

    private val primaryRewriteModel by lazy {
        Firebase.ai.generativeModel(
            modelName = PRIMARY_MODEL,
            generationConfig = rewriteConfig(ThinkingLevel.LOW)
        )
    }

    private val fallbackRewriteModel by lazy {
        Firebase.ai.generativeModel(
            modelName = FALLBACK_MODEL,
            generationConfig = rewriteConfig(ThinkingLevel.MINIMAL)
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun analyzeText(
        text: String,
        targetTone: WritingTone,
        targetLanguage: WritingLanguage = WritingLanguage.AUTO,
        ignoredWords: Set<String> = emptySet()
    ): GrammarAnalysisResult {
        val prompt = buildAnalysisPrompt(text, targetTone, targetLanguage, ignoredWords)
        val rawJson = runWithFallback(primaryAnalysisModel, fallbackAnalysisModel) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                chunk.text?.let { buffer.append(it) }
            }
            buffer.toString()
        }
        if (rawJson.isBlank()) {
            throw IllegalStateException("Inkwell received an empty response. Please try again.")
        }
        return parseAnalysisJson(text, rawJson, targetLanguage, ignoredWords)
    }

    /**
     * Fast low-latency check designed for live debounced auto-check and the Inkwell Keyboard toolbar.
     */
    suspend fun quickCheck(
        text: String,
        targetTone: WritingTone,
        targetLanguage: WritingLanguage = WritingLanguage.AUTO,
        ignoredWords: Set<String> = emptySet()
    ): GrammarAnalysisResult {
        val prompt = buildAnalysisPrompt(text, targetTone, targetLanguage, ignoredWords)
        val rawJson = withTimeout(KEYBOARD_TIMEOUT_MS) {
            val buffer = StringBuilder()
            fallbackAnalysisModel.generateContentStream(prompt).collect { chunk ->
                chunk.text?.let { buffer.append(it) }
            }
            buffer.toString()
        }
        if (rawJson.isBlank()) {
            throw IllegalStateException("Empty response from grammar checker.")
        }
        return parseAnalysisJson(text, rawJson, targetLanguage, ignoredWords)
    }

    /**
     * Fast single-sentence polish for the keyboard toolbar preview strip.
     */
    suspend fun polishForKeyboard(
        text: String,
        targetTone: WritingTone,
        targetLanguage: WritingLanguage = WritingLanguage.AUTO
    ): String {
        val languageClause = if (targetLanguage == WritingLanguage.AUTO) {
            "Keep the same language as the original text."
        } else {
            "Write the polished result in ${targetLanguage.displayName}."
        }
        val prompt = "Polish this text in a ${targetTone.displayName} tone (${targetTone.instruction}). " +
            "$languageClause Fix grammar, spelling, and flow. Return ONLY the polished text without quotes or commentary:\n\n$text"
        return withTimeout(KEYBOARD_TIMEOUT_MS) {
            val buffer = StringBuilder()
            fallbackRewriteModel.generateContentStream(prompt).collect { chunk ->
                chunk.text?.let { buffer.append(it) }
            }
            val result = buffer.toString().trim()
            if (result.isBlank()) {
                throw IllegalStateException("Polish returned an empty response.")
            }
            result
        }
    }

    suspend fun rewriteTextStream(
        text: String,
        tone: WritingTone,
        targetLanguage: WritingLanguage = WritingLanguage.AUTO,
        onChunk: (String) -> Unit
    ): String {
        val languageClause = if (targetLanguage == WritingLanguage.AUTO) {
            "Keep the exact same language as the original text."
        } else {
            "Write the result naturally in ${targetLanguage.displayName}."
        }
        val prompt = buildString {
            append("Rewrite the following text in a ")
            append(tone.displayName)
            append(" tone (")
            append(tone.instruction)
            append("). ")
            append(languageClause)
            append("\nReturn ONLY the rewritten text with no quotes, markdown, or commentary.\n\n")
            append("Text:\n")
            append(text)
        }
        return runWithFallback(primaryRewriteModel, fallbackRewriteModel) { model ->
            val accumulated = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onChunk(accumulated.toString())
                }
            }
            val result = accumulated.toString().trim()
            if (result.isBlank()) {
                throw IllegalStateException("Rewrite returned an empty response.")
            }
            result
        }
    }

    suspend fun translateAndPolishStream(
        text: String,
        targetLanguage: WritingLanguage,
        tone: WritingTone,
        onChunk: (String) -> Unit
    ): String {
        val resolvedLang = if (targetLanguage == WritingLanguage.AUTO) WritingLanguage.EN else targetLanguage
        val prompt = buildString {
            append("Translate and polish the following text into natural, fluent ")
            append(resolvedLang.displayName)
            append(" using a ")
            append(tone.displayName)
            append(" tone (")
            append(tone.instruction)
            append(").\nReturn ONLY the translated text with no quotes, markdown, or commentary.\n\n")
            append("Text:\n")
            append(text)
        }
        return runWithFallback(primaryRewriteModel, fallbackRewriteModel) { model ->
            val accumulated = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onChunk(accumulated.toString())
                }
            }
            val result = accumulated.toString().trim()
            if (result.isBlank()) {
                throw IllegalStateException("Translation returned an empty response.")
            }
            result
        }
    }

    private fun buildAnalysisPrompt(
        text: String,
        targetTone: WritingTone,
        targetLanguage: WritingLanguage,
        ignoredWords: Set<String>
    ): String {
        return buildString {
            append("Target tone: ${targetTone.displayName} (${targetTone.instruction}).\n")
            if (targetLanguage == WritingLanguage.AUTO) {
                append("Language: Auto-detect the language of the input and check grammar/spelling in that language.\n")
            } else {
                append("Language: ${targetLanguage.displayName} (${targetLanguage.code}). Evaluate strictly in ${targetLanguage.displayName}.\n")
            }
            if (ignoredWords.isNotEmpty()) {
                append("Ignore words (never flag these): ${ignoredWords.joinToString(", ")}.\n")
            }
            append("\nAnalyze this text:\n")
            append(text)
        }
    }

    private fun parseAnalysisJson(
        originalText: String,
        rawJson: String,
        requestedLanguage: WritingLanguage,
        ignoredWords: Set<String>
    ): GrammarAnalysisResult {
        val json = JSONObject(rawJson)
        val score = json.optInt("score", 85).coerceIn(0, 100)
        val readability = json.optString("readabilityLevel", "Clear").ifBlank { "Clear" }
        val summary = json.optString("summary", "Analysis complete.").ifBlank { "Analysis complete." }
        val correctedFromModel = json.optString("correctedText", originalText).ifBlank { originalText }
        val detectedCode = json.optString("detectedLanguageCode", "")
            .trim()
            .lowercase()
            .ifBlank {
                if (requestedLanguage == WritingLanguage.AUTO) "en" else requestedLanguage.code
            }
            .take(16)
        val detectedName = json.optString("detectedLanguageName", "")
            .trim()
            .ifBlank {
                WritingLanguage.fromCode(detectedCode).let {
                    if (it == WritingLanguage.AUTO) detectedCode.uppercase() else it.displayName
                }
            }

        val tones = buildList {
            val tonesArray = json.optJSONArray("detectedTones")
            if (tonesArray != null) {
                for (i in 0 until minOf(tonesArray.length(), 3)) {
                    val t = tonesArray.optString(i).trim()
                    if (t.isNotEmpty()) add(t)
                }
            }
        }

        val normalizedIgnored = ignoredWords.map { it.lowercase() }.toSet()
        val issuesArray = json.optJSONArray("issues")
        val issues = mutableListOf<GrammarIssue>()
        var searchCursor = 0

        if (issuesArray != null) {
            for (i in 0 until issuesArray.length()) {
                val obj = issuesArray.optJSONObject(i) ?: continue
                val orig = obj.optString("original")
                val repl = obj.optString("replacement")
                val explanation = obj.optString("explanation").ifBlank { "Suggested improvement." }
                val category = IssueCategory.fromRaw(obj.optString("category"))

                if (orig.isEmpty() || orig == repl) continue
                if (orig.trim().lowercase() in normalizedIgnored) continue

                var start = originalText.indexOf(orig, startIndex = searchCursor)
                if (start == -1) {
                    start = originalText.indexOf(orig)
                }
                if (start == -1) continue

                val end = start + orig.length
                val overlaps = issues.any { existing -> start < existing.endIndex && end > existing.startIndex }
                if (overlaps) continue

                issues.add(
                    GrammarIssue(
                        category = category,
                        original = orig,
                        replacement = repl,
                        explanation = explanation,
                        startIndex = start,
                        endIndex = end
                    )
                )
                searchCursor = maxOf(searchCursor, end)
            }
        }

        val sortedIssues = issues.sortedBy { it.startIndex }
        val adjustedScore = if (sortedIssues.isEmpty()) maxOf(score, 96) else score

        return GrammarAnalysisResult(
            originalText = originalText,
            correctedText = correctedFromModel,
            score = adjustedScore,
            readabilityLevel = readability,
            detectedTones = tones,
            detectedLanguageCode = detectedCode,
            detectedLanguageName = detectedName,
            summary = summary,
            issues = sortedIssues
        )
    }
}

object GrammarTextApplier {
    fun applyIssue(text: String, issue: GrammarIssue): String {
        val exactMatch = if (
            issue.startIndex >= 0 &&
            issue.endIndex <= text.length &&
            text.substring(issue.startIndex, issue.endIndex) == issue.original
        ) {
            issue.startIndex
        } else {
            text.indexOf(issue.original)
        }
        if (exactMatch == -1) return text
        return text.replaceRange(exactMatch, exactMatch + issue.original.length, issue.replacement)
    }

    fun applyAll(text: String, issues: List<GrammarIssue>): String {
        var result = text
        issues.sortedByDescending { it.startIndex }.forEach { issue ->
            result = applyIssue(result, issue)
        }
        return result
    }

    fun recalculateIndices(text: String, remaining: List<GrammarIssue>): List<GrammarIssue> {
        var cursor = 0
        val mapped = mutableListOf<GrammarIssue>()
        for (issue in remaining) {
            var idx = text.indexOf(issue.original, startIndex = cursor)
            if (idx == -1) idx = text.indexOf(issue.original)
            if (idx == -1) continue
            val end = idx + issue.original.length
            if (mapped.any { idx < it.endIndex && end > it.startIndex }) continue
            mapped.add(issue.copy(startIndex = idx, endIndex = end))
            cursor = maxOf(cursor, end)
        }
        return mapped.sortedBy { it.startIndex }
    }
}
