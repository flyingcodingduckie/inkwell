package com.example.data.export

import com.example.data.ai.GrammarAnalysisResult
import com.example.data.local.CheckHistoryEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ExportFormat(val mimeType: String, val extension: String, val displayLabel: String) {
    PLAIN_TEXT("text/plain", "txt", "Polished Text (.txt)"),
    MARKDOWN_SUMMARY("text/markdown", "md", "Review Summary (.md)")
}

object ExportFormatter {

    fun suggestedFileName(title: String, format: ExportFormat): String {
        val slug = title
            .lowercase(Locale.getDefault())
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(36)
            .ifBlank { "inkwell-draft" }
        return "$slug.${format.extension}"
    }

    fun formatStudioExport(
        text: String,
        analysis: GrammarAnalysisResult?,
        format: ExportFormat
    ): String {
        if (format == ExportFormat.PLAIN_TEXT) {
            return text
        }
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())
        return buildString {
            appendLine("# Inkwell Writing Review")
            appendLine()
            appendLine("- **Generated**: $timestamp")
            if (analysis != null) {
                appendLine("- **Score**: ${analysis.score}/100")
                appendLine("- **Readability**: ${analysis.readabilityLevel}")
                appendLine("- **Language**: ${analysis.detectedLanguageName} (${analysis.detectedLanguageCode.uppercase()})")
                if (analysis.detectedTones.isNotEmpty()) {
                    appendLine("- **Tone**: ${analysis.detectedTones.joinToString(", ")}")
                }
                appendLine("- **Summary**: ${analysis.summary}")
            }
            appendLine()
            appendLine("## Polished Text")
            appendLine()
            appendLine(text)
            if (analysis != null && analysis.originalText != text) {
                appendLine()
                appendLine("## Original Draft")
                appendLine()
                appendLine(analysis.originalText)
            }
            if (analysis != null && analysis.issues.isNotEmpty()) {
                appendLine()
                appendLine("## Open Suggestions (${analysis.issues.size})")
                appendLine()
                analysis.issues.forEach { issue ->
                    appendLine("- **${issue.category.label}**: ~~${issue.original}~~ → **${issue.replacement}** — ${issue.explanation}")
                }
            }
        }.trimEnd()
    }

    fun formatHistoryExport(item: CheckHistoryEntity, format: ExportFormat): String {
        if (format == ExportFormat.PLAIN_TEXT) {
            return item.correctedText
        }
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
            .format(Date(item.createdAt))
        return buildString {
            appendLine("# ${item.title}")
            appendLine()
            appendLine("- **Checked**: $timestamp")
            appendLine("- **Source**: ${item.source.replaceFirstChar { it.uppercase() }}")
            appendLine("- **Score**: ${item.score}/100")
            appendLine("- **Readability**: ${item.readabilityLevel}")
            appendLine("- **Language**: ${item.languageCode.uppercase()}")
            appendLine("- **Tone**: ${item.toneSummary}")
            appendLine("- **Issues Found**: ${item.issueCount}")
            appendLine()
            appendLine("## Polished Text")
            appendLine()
            appendLine(item.correctedText)
            if (item.originalText != item.correctedText) {
                appendLine()
                appendLine("## Original Text")
                appendLine()
                appendLine(item.originalText)
            }
        }.trimEnd()
    }
}
