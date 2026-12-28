package com.example.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.LocalInkwellCategoryColors

@Composable
fun ScoreGauge(
    score: Int?,
    modifier: Modifier = Modifier,
    size: Dp = 52.dp,
    showLabel: Boolean = false
) {
    val categoryColors = LocalInkwellCategoryColors.current
    val targetProgress = if (score != null) (score.coerceIn(0, 100) / 100f) else 0f
    val animatedProgress by animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "score_arc"
    )

    val ringColor = when {
        score == null -> MaterialTheme.colorScheme.outline
        score >= 90 -> MaterialTheme.colorScheme.primary
        score >= 75 -> categoryColors.clarity
        score >= 55 -> categoryColors.engagement
        else -> categoryColors.grammar
    }
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val desc = if (score != null) "Writing score $score out of 100" else "Not checked yet"

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .semantics { contentDescription = desc }
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val strokePx = (size.toPx() * 0.11f).coerceAtLeast(3.dp.toPx())
            drawArc(
                color = trackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
            if (score != null) {
                drawArc(
                    color = ringColor,
                    startAngle = -90f,
                    sweepAngle = 360f * animatedProgress,
                    useCenter = false,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = score?.toString() ?: "—",
                style = if (showLabel) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                color = if (score != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (showLabel) {
                Text(
                    text = stringResource(R.string.editor_score_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
