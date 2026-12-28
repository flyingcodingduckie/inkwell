package com.example.data.ai

import java.util.UUID

enum class IssueCategory(val label: String) {
    GRAMMAR("Grammar"),
    SPELLING("Spelling"),
    CLARITY("Clarity"),
    ENGAGEMENT("Word Choice"),
    TONE("Tone");

    companion object {
        fun fromRaw(raw: String): IssueCategory {
            return when (raw.trim().lowercase()) {
                "grammar", "punctuation", "syntax" -> GRAMMAR
                "spelling", "typo", "orthography" -> SPELLING
                "clarity", "conciseness", "flow" -> CLARITY
                "engagement", "word_choice", "word choice", "vocabulary", "style" -> ENGAGEMENT
                "tone", "delivery", "politeness" -> TONE
                else -> GRAMMAR
            }
        }
    }
}

enum class WritingTone(val displayName: String, val instruction: String) {
    STANDARD("Standard", "Clear, natural, and grammatically spotless"),
    CONCISE("Concise", "Tight, punchy, and free of filler words"),
    PROFESSIONAL("Professional", "Polished, respectful, and workplace-ready"),
    FRIENDLY("Friendly", "Warm, approachable, and conversational"),
    FORMAL("Formal", "Refined, objective, and well-structured"),
    CONFIDENT("Confident", "Direct, decisive, and persuasive")
}

enum class WritingLanguage(val code: String, val shortLabel: String, val displayName: String) {
    AUTO("auto", "Auto", "Auto-detect"),
    EN("en", "EN", "English"),
    ES("es", "ES", "Spanish"),
    FR("fr", "FR", "French"),
    DE("de", "DE", "German"),
    IT("it", "IT", "Italian"),
    PT("pt", "PT", "Portuguese"),
    NL("nl", "NL", "Dutch"),
    JA("ja", "JA", "Japanese"),
    KO("ko", "KO", "Korean"),
    ZH("zh", "ZH", "Chinese");

    companion object {
        fun fromCode(code: String?): WritingLanguage {
            val normalized = code?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.code == normalized } ?: AUTO
        }
    }
}

data class GrammarIssue(
    val id: String = UUID.randomUUID().toString(),
    val category: IssueCategory,
    val original: String,
    val replacement: String,
    val explanation: String,
    val startIndex: Int,
    val endIndex: Int
)

data class GrammarAnalysisResult(
    val originalText: String,
    val correctedText: String,
    val score: Int,
    val readabilityLevel: String,
    val detectedTones: List<String>,
    val detectedLanguageCode: String = "en",
    val detectedLanguageName: String = "English",
    val summary: String,
    val issues: List<GrammarIssue>
)

sealed interface AnalysisUiState {
    data object Idle : AnalysisUiState
    data object Loading : AnalysisUiState
    data class Success(val result: GrammarAnalysisResult) : AnalysisUiState
    data class Error(val message: String) : AnalysisUiState
}

sealed interface RewriteUiState {
    data object Idle : RewriteUiState
    data object Loading : RewriteUiState
    data class Streaming(val label: String, val tone: WritingTone, val text: String) : RewriteUiState
    data class Success(val label: String, val tone: WritingTone, val text: String) : RewriteUiState
    data class Error(val message: String) : RewriteUiState
}

enum class AutoCheckStatus {
    OFF,
    IDLE,
    WAITING,
    CHECKING,
    DONE
}

data class SampleDraft(
    val label: String,
    val language: WritingLanguage,
    val text: String
)

object SampleDrafts {
    val items = listOf(
        SampleDraft(
            label = "Email draft",
            language = WritingLanguage.EN,
            text = "Hi Sarah, I wanted to follow up on the meeting we had yesterday and see if you recieve the updated schedule yet. Its very important that we finalize the budget before friday so the team can begin there work without any delays. Let me know if you have any questions or concerns about the plan, thanks!"
        ),
        SampleDraft(
            label = "Quick message",
            language = WritingLanguage.EN,
            text = "Hey! Sorry for the late reply, I been super busy all week with work stuff. Are you still down to grab coffee tomorrow morning around ten? I would really love to catch up and hear how your new job is going."
        ),
        SampleDraft(
            label = "Spanish note",
            language = WritingLanguage.ES,
            text = "Hola Carlos, gracias por tu mensaje ayer. Quiero confirmar si tu puedes venir a la reunion el viernes por la manana porque necesitamos revisar el proyecto antes de enviarlo al cliente."
        ),
        SampleDraft(
            label = "Cover letter",
            language = WritingLanguage.EN,
            text = "Dear Hiring Manager, I am writing to express my strong interest in the product designer position at your company. Over the last four years I have worked on a lot of mobile apps and I think I would be a really good fit because I care alot about making things easy to use for everyone."
        )
    )
}
