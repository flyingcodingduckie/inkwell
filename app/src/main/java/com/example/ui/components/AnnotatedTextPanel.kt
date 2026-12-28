package com.example.ui.components

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import com.example.data.ai.GrammarIssue
import com.example.ui.theme.LocalInkwellCategoryColors

@Composable
fun AnnotatedTextPanel(
    text: String,
    issues: List<GrammarIssue>,
    selectedIssueId: String?,
    onIssueTapped: (GrammarIssue) -> Unit,
    modifier: Modifier = Modifier
) {
    val categoryColors = LocalInkwellCategoryColors.current
    val baseColor = MaterialTheme.colorScheme.onSurface
    var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }

    val annotated = remember(text, issues, selectedIssueId, categoryColors, baseColor) {
        buildAnnotatedString {
            append(text)
            issues.forEach { issue ->
                val start = issue.startIndex.coerceIn(0, text.length)
                val end = issue.endIndex.coerceIn(start, text.length)
                if (start < end) {
                    val accent = categoryColors.colorFor(issue.category)
                    val isSelected = issue.id == selectedIssueId
                    addStyle(
                        style = SpanStyle(
                            color = baseColor,
                            background = accent.copy(alpha = if (isSelected) 0.24f else 0.11f),
                            textDecoration = TextDecoration.Underline,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                        ),
                        start = start,
                        end = end
                    )
                    addStringAnnotation(
                        tag = "issue",
                        annotation = issue.id,
                        start = start,
                        end = end
                    )
                }
            }
        }
    }

    Text(
        text = annotated,
        style = MaterialTheme.typography.bodyLarge,
        color = baseColor,
        onTextLayout = { layoutResult = it },
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(annotated, issues) {
                detectTapGestures { offset ->
                    val layout = layoutResult ?: return@detectTapGestures
                    val charOffset = layout.getOffsetForPosition(offset)
                    val match = annotated
                        .getStringAnnotations(tag = "issue", start = charOffset, end = charOffset)
                        .firstOrNull()
                    if (match != null) {
                        issues.firstOrNull { it.id == match.item }?.let(onIssueTapped)
                    }
                }
            }
    )
}
