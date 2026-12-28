package com.example.ui.screens

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Highlight
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.ai.AnalysisUiState
import com.example.data.ai.AutoCheckStatus
import com.example.data.ai.RewriteUiState
import com.example.data.ai.SampleDrafts
import com.example.data.ai.WritingLanguage
import com.example.data.ai.WritingTone
import com.example.data.export.ExportFormatter
import com.example.ui.components.AnnotatedTextPanel
import com.example.ui.components.ExportBottomSheet
import com.example.ui.components.IssueCard
import com.example.ui.components.ScoreGauge
import com.example.ui.state.InkwellViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditorScreen(
    viewModel: InkwellViewModel,
    modifier: Modifier = Modifier
) {
    val draftText by viewModel.draftText.collectAsStateWithLifecycle()
    val analysisState by viewModel.analysisState.collectAsStateWithLifecycle()
    val rewriteState by viewModel.rewriteState.collectAsStateWithLifecycle()
    val selectedTone by viewModel.selectedTone.collectAsStateWithLifecycle()
    val selectedLanguage by viewModel.selectedLanguage.collectAsStateWithLifecycle()
    val autoCheckStatus by viewModel.autoCheckStatus.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val showHighlights by viewModel.showHighlights.collectAsStateWithLifecycle()
    val selectedIssueId by viewModel.selectedIssueId.collectAsStateWithLifecycle()

    var showLanguageMenu by remember { mutableStateOf(false) }
    var showTranslateMenu by remember { mutableStateOf(false) }
    var showExportSheet by remember { mutableStateOf(false) }

    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    val wordCount = remember(draftText) {
        if (draftText.isBlank()) 0 else draftText.trim().split(Regex("\\s+")).size
    }
    val successResult = (analysisState as? AnalysisUiState.Success)?.result
    val currentScore = successResult?.score
    val isChecking = analysisState is AnalysisUiState.Loading
    val isRewriting = rewriteState is RewriteUiState.Loading || rewriteState is RewriteUiState.Streaming

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Editorial header row
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.displaySmall,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = if (wordCount == 0) {
                                "Grammar, clarity & tone studio"
                            } else {
                                "$wordCount words · ${draftText.length} chars"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    ScoreGauge(
                        score = currentScore,
                        size = 58.dp,
                        showLabel = false
                    )
                }
            }

            // Live Auto-Check + Language selector bar
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Auto-check toggle & live status pill
                    val autoEnabled = preferences.autoCheckStudio
                    val statusLabel = when (autoCheckStatus) {
                        AutoCheckStatus.OFF -> stringResource(R.string.editor_autocheck_off)
                        AutoCheckStatus.IDLE -> stringResource(R.string.editor_autocheck_idle)
                        AutoCheckStatus.WAITING -> stringResource(R.string.editor_autocheck_waiting)
                        AutoCheckStatus.CHECKING -> stringResource(R.string.editor_autocheck_checking)
                        AutoCheckStatus.DONE -> stringResource(R.string.editor_autocheck_done)
                    }
                    FilterChip(
                        selected = autoEnabled,
                        onClick = { viewModel.setAutoCheckStudioPreference(!autoEnabled) },
                        label = {
                            Text(
                                text = if (autoEnabled) {
                                    "${stringResource(R.string.editor_autocheck_label)} · $statusLabel"
                                } else {
                                    "${stringResource(R.string.editor_autocheck_label)}: ${stringResource(R.string.editor_autocheck_off)}"
                                }
                            )
                        },
                        leadingIcon = {
                            if (autoCheckStatus == AutoCheckStatus.CHECKING) {
                                CircularProgressIndicator(
                                    strokeWidth = 1.8.dp,
                                    modifier = Modifier.size(14.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Outlined.AutoFixHigh,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        },
                        modifier = Modifier.testTag("autocheck_toggle_chip")
                    )

                    // Language dropdown chip
                    Box {
                        FilterChip(
                            selected = selectedLanguage != WritingLanguage.AUTO,
                            onClick = { showLanguageMenu = true },
                            label = {
                                Text(
                                    if (selectedLanguage == WritingLanguage.AUTO) "Auto-detect"
                                    else selectedLanguage.displayName
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Language,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            modifier = Modifier.testTag("language_selector_chip")
                        )
                        DropdownMenu(
                            expanded = showLanguageMenu,
                            onDismissRequest = { showLanguageMenu = false }
                        ) {
                            WritingLanguage.entries.forEach { lang ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (lang == WritingLanguage.AUTO) "Auto-detect" else "${lang.displayName} (${lang.shortLabel})",
                                            fontWeight = if (lang == selectedLanguage) FontWeight.SemiBold else FontWeight.Normal
                                        )
                                    },
                                    onClick = {
                                        viewModel.selectLanguage(lang)
                                        showLanguageMenu = false
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Main paper writing canvas
            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 1.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        // Top utility strip inside paper sheet
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            if (successResult != null && successResult.issues.isNotEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    FilterChip(
                                        selected = showHighlights,
                                        onClick = { viewModel.toggleHighlights(true) },
                                        label = { Text(stringResource(R.string.editor_toggle_highlights)) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Outlined.Highlight,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        modifier = Modifier.testTag("toggle_highlights_chip")
                                    )
                                    FilterChip(
                                        selected = !showHighlights,
                                        onClick = { viewModel.toggleHighlights(false) },
                                        label = { Text(stringResource(R.string.editor_toggle_edit)) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Outlined.Edit,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        modifier = Modifier.testTag("toggle_edit_chip")
                                    )
                                }
                            } else {
                                Text(
                                    text = when {
                                        isChecking -> "Analyzing draft…"
                                        autoCheckStatus == AutoCheckStatus.CHECKING -> "Auto-checking…"
                                        else -> "Draft"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = {
                                        val pasted = clipboard.getText()?.text.orEmpty()
                                        if (pasted.isBlank()) {
                                            viewModel.emitMessage(context.getString(R.string.editor_empty_paste_snackbar))
                                        } else {
                                            viewModel.updateDraftText(pasted)
                                        }
                                    },
                                    modifier = Modifier.testTag("paste_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.ContentPaste,
                                        contentDescription = stringResource(R.string.editor_action_paste),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (draftText.isNotEmpty()) {
                                    IconButton(
                                        onClick = {
                                            clipboard.setText(AnnotatedString(draftText))
                                            viewModel.emitMessage(context.getString(R.string.editor_copied_snackbar))
                                        },
                                        modifier = Modifier.testTag("copy_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.ContentCopy,
                                            contentDescription = stringResource(R.string.editor_action_copy),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(
                                        onClick = { showExportSheet = true },
                                        modifier = Modifier.testTag("export_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Download,
                                            contentDescription = stringResource(R.string.editor_action_export),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, draftText)
                                            }
                                            context.startActivity(Intent.createChooser(sendIntent, "Share text"))
                                        },
                                        modifier = Modifier.testTag("share_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Share,
                                            contentDescription = stringResource(R.string.editor_action_share),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(
                                        onClick = { viewModel.clearDraft() },
                                        modifier = Modifier.testTag("clear_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.DeleteOutline,
                                            contentDescription = stringResource(R.string.editor_action_clear),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        if (showHighlights && successResult != null && successResult.issues.isNotEmpty()) {
                            AnnotatedTextPanel(
                                text = draftText,
                                issues = successResult.issues,
                                selectedIssueId = selectedIssueId,
                                onIssueTapped = { issue -> viewModel.selectIssue(issue.id) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 160.dp)
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 160.dp)
                            ) {
                                if (draftText.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.editor_placeholder),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                                    )
                                }
                                BasicTextField(
                                    value = draftText,
                                    onValueChange = { viewModel.updateDraftText(it) },
                                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 160.dp)
                                        .testTag("editor_text_input")
                                )
                            }
                        }

                        if (isChecking || autoCheckStatus == AutoCheckStatus.CHECKING) {
                            Spacer(modifier = Modifier.height(10.dp))
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            // Sample starter chips when draft is empty
            if (draftText.isEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.editor_samples_label),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SampleDrafts.items.forEach { sample ->
                                OutlinedButton(
                                    onClick = {
                                        viewModel.selectLanguage(sample.language)
                                        viewModel.setDraftAndSwitchToEditor(sample.text, autoCheck = false)
                                    },
                                    shape = RoundedCornerShape(20.dp),
                                    modifier = Modifier.testTag("sample_${sample.label.lowercase().replace(' ', '_')}")
                                ) {
                                    Text(sample.label)
                                }
                            }
                        }
                    }
                }
            }

            // Primary action bar
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { viewModel.checkGrammar() },
                        enabled = !isChecking && draftText.isNotBlank(),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp)
                            .testTag("check_writing_button")
                    ) {
                        if (isChecking) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.editor_action_checking))
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.AutoFixHigh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.editor_action_check))
                        }
                    }

                    if (successResult != null && successResult.issues.isNotEmpty()) {
                        FilledTonalButton(
                            onClick = { viewModel.applyAllIssues() },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .heightIn(min = 50.dp)
                                .testTag("fix_all_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DoneAll,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.editor_action_fix_all, successResult.issues.size))
                        }
                    }
                }
            }

            // Rewrite Tone + Translate & Polish horizontal rail
            if (draftText.isNotBlank()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(R.string.editor_action_rewrite),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Box {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .clickable(enabled = !isRewriting) { showTranslateMenu = true }
                                        .testTag("translate_polish_button")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Translate,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = stringResource(R.string.editor_action_translate),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                    }
                                }
                                DropdownMenu(
                                    expanded = showTranslateMenu,
                                    onDismissRequest = { showTranslateMenu = false }
                                ) {
                                    WritingLanguage.entries
                                        .filter { it != WritingLanguage.AUTO }
                                        .forEach { targetLang ->
                                            DropdownMenuItem(
                                                text = { Text("${targetLang.displayName} (${targetLang.shortLabel})") },
                                                onClick = {
                                                    showTranslateMenu = false
                                                    viewModel.translateAndPolish(targetLang)
                                                }
                                            )
                                        }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            WritingTone.entries.forEach { tone ->
                                FilterChip(
                                    selected = selectedTone == tone,
                                    onClick = { viewModel.rewriteWithTone(tone) },
                                    enabled = !isRewriting,
                                    label = { Text(tone.displayName) },
                                    modifier = Modifier.testTag("tone_chip_${tone.name.lowercase()}")
                                )
                            }
                        }
                    }
                }
            }

            // Streaming / Completed Rewrite or Translation Preview Card
            item {
                AnimatedVisibility(
                    visible = rewriteState !is RewriteUiState.Idle,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    RewritePreviewCard(
                        state = rewriteState,
                        onAccept = { viewModel.acceptRewrite() },
                        onDismiss = { viewModel.dismissRewrite() }
                    )
                }
            }

            // Error State
            if (analysisState is AnalysisUiState.Error) {
                val errorMessage = (analysisState as AnalysisUiState.Error).message
                item {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer
                                )
                                Text(
                                    text = "Couldn't complete check",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = errorMessage,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            TextButton(onClick = { viewModel.checkGrammar() }) {
                                Text(stringResource(R.string.editor_action_retry))
                            }
                        }
                    }
                }
            }

            // Analysis Summary & Detected Tone / Language Strip
            if (successResult != null) {
                item {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = if (successResult.issues.isEmpty()) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        },
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (successResult.issues.isEmpty()) {
                                    Icon(
                                        imageVector = Icons.Outlined.CheckCircle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                                Text(
                                    text = if (successResult.issues.isEmpty()) {
                                        stringResource(R.string.editor_all_clear_title)
                                    } else {
                                        "${successResult.issues.size} suggestions found"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (successResult.issues.isEmpty()) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surface
                                ) {
                                    Text(
                                        text = successResult.detectedLanguageName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surface
                                ) {
                                    Text(
                                        text = successResult.readabilityLevel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = if (successResult.issues.isEmpty()) {
                                    stringResource(R.string.editor_all_clear_body)
                                } else {
                                    successResult.summary
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (successResult.issues.isEmpty()) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                            if (successResult.detectedTones.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(10.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    successResult.detectedTones.forEach { tone ->
                                        Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = MaterialTheme.colorScheme.surface,
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                        ) {
                                            Text(
                                                text = tone,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Issue cards list
                items(
                    items = successResult.issues,
                    key = { it.id }
                ) { issue ->
                    IssueCard(
                        issue = issue,
                        isSelected = issue.id == selectedIssueId,
                        onSelect = { viewModel.selectIssue(issue.id) },
                        onApply = { viewModel.applyIssue(issue) },
                        onIgnore = { viewModel.ignoreIssue(issue) },
                        onAddToDictionary = {
                            viewModel.addWordToDictionaryAndIgnore(issue.original, issue)
                        }
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(24.dp)) }
        }
    }

    if (showExportSheet) {
        val title = remember(draftText) {
            draftText.trim().split(Regex("\\s+")).take(6).joinToString(" ").ifBlank { "Inkwell draft" }
        }
        ExportBottomSheet(
            title = title,
            contentProvider = { format ->
                ExportFormatter.formatStudioExport(draftText, successResult, format)
            },
            onDismiss = { showExportSheet = false },
            onMessage = { msg -> viewModel.emitMessage(msg) }
        )
    }
}

@Composable
private fun RewritePreviewCard(
    state: RewriteUiState,
    onAccept: () -> Unit,
    onDismiss: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            when (state) {
                RewriteUiState.Idle -> Unit
                RewriteUiState.Loading -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                        Text("Crafting rewrite…", style = MaterialTheme.typography.titleSmall)
                    }
                }
                is RewriteUiState.Streaming -> {
                    Text(
                        text = "${state.label}…",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(text = state.text, style = MaterialTheme.typography.bodyMedium)
                }
                is RewriteUiState.Success -> {
                    Text(
                        text = state.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(text = state.text, style = MaterialTheme.typography.bodyLarge)
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onAccept,
                            modifier = Modifier.testTag("accept_rewrite_button")
                        ) {
                            Text(
                                if (state.label.startsWith("Translated")) "Use Translation" else "Use Rewrite"
                            )
                        }
                        TextButton(onClick = onDismiss) {
                            Text("Dismiss")
                        }
                    }
                }
                is RewriteUiState.Error -> {
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    TextButton(onClick = onDismiss) {
                        Text("Dismiss")
                    }
                }
            }
        }
    }
}
