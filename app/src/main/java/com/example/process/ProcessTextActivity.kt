package com.example.process

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.InkwellApplication
import com.example.MainActivity
import com.example.R
import com.example.configureAppCheck
import com.example.data.ai.AnalysisUiState
import com.example.data.ai.GrammarIssue
import com.example.data.ai.GrammarTextApplier
import com.example.data.ai.WritingTone
import com.example.ui.components.IssueCard
import com.example.ui.components.ScoreGauge
import com.example.ui.theme.InkwellTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Zero-permission system text selection checker (ACTION_PROCESS_TEXT).
 * Appears as "Check with Inkwell" in the floating copy/paste menu inside any app.
 */
class ProcessTextActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Always configure App Check with the launch intent before any Firebase call.
        configureAppCheck(this, intent)
        enableEdgeToEdge()

        val initialText = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty()
        val isReadOnly = intent.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false)
        val repository = (application as InkwellApplication).repository

        setContent {
            InkwellTheme {
                ProcessTextSheet(
                    initialText = initialText,
                    isReadOnly = isReadOnly,
                    repository = repository,
                    onReplace = { fixed ->
                        val result = Intent().putExtra(Intent.EXTRA_PROCESS_TEXT, fixed)
                        setResult(Activity.RESULT_OK, result)
                        finish()
                    },
                    onOpenInStudio = { text ->
                        val studioIntent = Intent(this, MainActivity::class.java).apply {
                            action = Intent.ACTION_SEND
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, text)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        }
                        startActivity(studioIntent)
                        finish()
                    },
                    onDismiss = { finish() }
                )
            }
        }
    }
}

@Composable
private fun ProcessTextSheet(
    initialText: String,
    isReadOnly: Boolean,
    repository: com.example.data.repository.InkwellRepository,
    onReplace: (String) -> Unit,
    onOpenInStudio: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current

    var workingText by remember { mutableStateOf(initialText) }
    var state by remember { mutableStateOf<AnalysisUiState>(AnalysisUiState.Loading) }
    var selectedIssueId by remember { mutableStateOf<String?>(null) }

    fun runCheck() {
        if (workingText.isBlank()) {
            state = AnalysisUiState.Error("No text was selected to check.")
            return
        }
        state = AnalysisUiState.Loading
        scope.launch {
            try {
                val prefs = try {
                    repository.preferences.first()
                } catch (_: Exception) {
                    null
                }
                val tone = prefs?.defaultTone ?: WritingTone.STANDARD
                val language = prefs?.defaultLanguage ?: com.example.data.ai.WritingLanguage.AUTO
                val result = repository.analyzeAndRecord(
                    text = workingText,
                    tone = tone,
                    language = language,
                    source = "selection"
                )
                state = AnalysisUiState.Success(result)
                selectedIssueId = result.issues.firstOrNull()?.id
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state = AnalysisUiState.Error(e.localizedMessage ?: "Couldn't check selected text.")
            }
        }
    }

    LaunchedEffect(Unit) {
        runCheck()
    }

    val successResult = (state as? AnalysisUiState.Success)?.result

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() }
            ) { onDismiss() },
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = MaterialTheme.colorScheme.background,
            tonalElevation = 6.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 640.dp)
                .heightIn(max = 600.dp)
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() }
                ) { /* consume sheet click */ }
                .navigationBarsPadding()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 14.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ScoreGauge(score = successResult?.score, size = 44.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.process_title),
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            if (successResult != null) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer
                                ) {
                                    Text(
                                        text = successResult.detectedLanguageName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        if (isReadOnly) {
                            Text(
                                text = stringResource(R.string.process_readonly_hint),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.testTag("process_close_button")) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = stringResource(R.string.process_close)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Working text preview
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = workingText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(12.dp)
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Results area
                when (val s = state) {
                    AnalysisUiState.Idle, AnalysisUiState.Loading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(120.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                                Text(
                                    text = "Checking grammar & clarity…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    is AnalysisUiState.Error -> {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(
                                    text = s.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                TextButton(onClick = { runCheck() }) {
                                    Text(stringResource(R.string.editor_action_retry))
                                }
                            }
                        }
                    }
                    is AnalysisUiState.Success -> {
                        if (s.result.issues.isEmpty()) {
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.CheckCircle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    Text(
                                        text = stringResource(R.string.editor_all_clear_title) + " — " + s.result.summary,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f, fill = false),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(items = s.result.issues, key = { it.id }) { issue: GrammarIssue ->
                                    IssueCard(
                                        issue = issue,
                                        isSelected = issue.id == selectedIssueId,
                                        onSelect = { selectedIssueId = issue.id },
                                        onApply = {
                                            val updated = GrammarTextApplier.applyIssue(workingText, issue)
                                            val remaining = s.result.issues.filterNot { it.id == issue.id }
                                            workingText = updated
                                            state = AnalysisUiState.Success(
                                                s.result.copy(
                                                    originalText = updated,
                                                    issues = GrammarTextApplier.recalculateIndices(updated, remaining),
                                                    score = if (remaining.isEmpty()) 99 else (s.result.score + 4).coerceAtMost(98)
                                                )
                                            )
                                        },
                                        onIgnore = {
                                            val remaining = s.result.issues.filterNot { it.id == issue.id }
                                            state = AnalysisUiState.Success(
                                                s.result.copy(issues = remaining)
                                            )
                                        },
                                        onAddToDictionary = {
                                            scope.launch {
                                                repository.addDictionaryWord(issue.original)
                                                val remaining = s.result.issues.filterNot { it.id == issue.id }
                                                state = AnalysisUiState.Success(s.result.copy(issues = remaining))
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Footer action buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (successResult != null && successResult.issues.isNotEmpty()) {
                        FilledTonalButton(
                            onClick = {
                                val updated = GrammarTextApplier.applyAll(workingText, successResult.issues)
                                workingText = updated
                                state = AnalysisUiState.Success(
                                    successResult.copy(
                                        originalText = updated,
                                        correctedText = updated,
                                        issues = emptyList(),
                                        score = 99
                                    )
                                )
                            },
                            modifier = Modifier.testTag("process_fix_all_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DoneAll,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.editor_action_fix_all, successResult.issues.size))
                        }
                    }

                    Button(
                        onClick = {
                            if (!isReadOnly) {
                                onReplace(workingText)
                            } else {
                                clipboard.setText(AnnotatedString(workingText))
                                onDismiss()
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("process_primary_button")
                    ) {
                        if (isReadOnly) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.process_copy))
                        } else {
                            Text(stringResource(R.string.process_replace))
                        }
                    }

                    IconButton(
                        onClick = { onOpenInStudio(workingText) },
                        modifier = Modifier.testTag("process_open_studio_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.OpenInNew,
                            contentDescription = stringResource(R.string.process_open_studio),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
