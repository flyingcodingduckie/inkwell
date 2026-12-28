package com.example.ui.state

import android.content.Context
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.ai.AnalysisUiState
import com.example.data.ai.AutoCheckStatus
import com.example.data.ai.GrammarAnalysisResult
import com.example.data.ai.GrammarIssue
import com.example.data.ai.GrammarTextApplier
import com.example.data.ai.RewriteUiState
import com.example.data.ai.WritingLanguage
import com.example.data.ai.WritingTone
import com.example.data.cloud.CloudSyncState
import com.example.data.local.CheckHistoryEntity
import com.example.data.preferences.UserPreferences
import com.example.data.repository.InkwellRepository
import com.example.ime.InkwellKeyboardService
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class AppTab {
    EDITOR,
    EVERYWHERE,
    HISTORY
}

enum class HistoryFilter {
    ALL,
    CLEAN,
    NEEDS_FIXES
}

enum class KeyboardStatus {
    DISABLED,
    ENABLED_NOT_ACTIVE,
    ACTIVE
}

@OptIn(FlowPreview::class)
class InkwellViewModel(
    private val repository: InkwellRepository
) : ViewModel() {

    private val _selectedTab = MutableStateFlow(AppTab.EDITOR)
    val selectedTab: StateFlow<AppTab> = _selectedTab.asStateFlow()

    private val _draftText = MutableStateFlow("")
    val draftText: StateFlow<String> = _draftText.asStateFlow()

    private val _selectedTone = MutableStateFlow(WritingTone.STANDARD)
    val selectedTone: StateFlow<WritingTone> = _selectedTone.asStateFlow()

    private val _selectedLanguage = MutableStateFlow(WritingLanguage.AUTO)
    val selectedLanguage: StateFlow<WritingLanguage> = _selectedLanguage.asStateFlow()

    private val _analysisState = MutableStateFlow<AnalysisUiState>(AnalysisUiState.Idle)
    val analysisState: StateFlow<AnalysisUiState> = _analysisState.asStateFlow()

    private val _autoCheckStatus = MutableStateFlow(AutoCheckStatus.IDLE)
    val autoCheckStatus: StateFlow<AutoCheckStatus> = _autoCheckStatus.asStateFlow()

    private val _rewriteState = MutableStateFlow<RewriteUiState>(RewriteUiState.Idle)
    val rewriteState: StateFlow<RewriteUiState> = _rewriteState.asStateFlow()

    private val _showHighlights = MutableStateFlow(false)
    val showHighlights: StateFlow<Boolean> = _showHighlights.asStateFlow()

    private val _selectedIssueId = MutableStateFlow<String?>(null)
    val selectedIssueId: StateFlow<String?> = _selectedIssueId.asStateFlow()

    private val _keyboardStatus = MutableStateFlow(KeyboardStatus.DISABLED)
    val keyboardStatus: StateFlow<KeyboardStatus> = _keyboardStatus.asStateFlow()

    private val _historyQuery = MutableStateFlow("")
    val historyQuery: StateFlow<String> = _historyQuery.asStateFlow()

    private val _historyFilter = MutableStateFlow(HistoryFilter.ALL)
    val historyFilter: StateFlow<HistoryFilter> = _historyFilter.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 6)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val _currentUser = MutableStateFlow<FirebaseUser?>(null)
    val currentUser: StateFlow<FirebaseUser?> = _currentUser.asStateFlow()

    val cloudSyncState: StateFlow<CloudSyncState> = repository.cloudSyncState
    val cloudSyncError: StateFlow<String?> = repository.cloudSyncError

    val history: StateFlow<List<CheckHistoryEntity>> = repository.history.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val dictionaryWords: StateFlow<List<String>> = repository.dictionaryWords.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val preferences: StateFlow<UserPreferences> = repository.preferences.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = UserPreferences()
    )

    private val typingEvents = MutableSharedFlow<String>(extraBufferCapacity = 16)
    private var lastAnalyzedText: String = ""
    private var checkJob: Job? = null
    private var rewriteJob: Job? = null

    init {
        viewModelScope.launch {
            repository.preferences.collect { prefs ->
                _selectedTone.value = prefs.defaultTone
                _selectedLanguage.value = prefs.defaultLanguage
                if (!prefs.autoCheckStudio) {
                    _autoCheckStatus.value = AutoCheckStatus.OFF
                } else if (_autoCheckStatus.value == AutoCheckStatus.OFF) {
                    _autoCheckStatus.value = AutoCheckStatus.IDLE
                }
            }
        }

        // Debounced live auto-check while typing in Studio
        viewModelScope.launch {
            typingEvents
                .debounce(1400L)
                .distinctUntilChanged()
                .collect { text ->
                    val prefs = preferences.value
                    if (!prefs.autoCheckStudio) return@collect
                    val trimmed = text.trim()
                    if (trimmed.length < 18 || trimmed == lastAnalyzedText) {
                        _autoCheckStatus.value = if (prefs.autoCheckStudio) AutoCheckStatus.IDLE else AutoCheckStatus.OFF
                        return@collect
                    }
                    runAutoCheck(text)
                }
        }
    }

    fun onAuthUserChanged(user: FirebaseUser?) {
        _currentUser.value = user
        if (user != null) {
            repository.startCloudSync(user.uid)
        } else {
            repository.stopCloudSync()
        }
    }

    fun stopCloudSyncBeforeSignOut() {
        repository.stopCloudSync()
    }

    fun selectTab(tab: AppTab) {
        _selectedTab.value = tab
    }

    fun updateDraftText(newText: String) {
        _draftText.value = newText
        if (_analysisState.value is AnalysisUiState.Success && _showHighlights.value) {
            val current = (_analysisState.value as AnalysisUiState.Success).result
            if (newText != current.originalText) {
                val updatedIssues = GrammarTextApplier.recalculateIndices(newText, current.issues)
                _analysisState.value = AnalysisUiState.Success(
                    current.copy(originalText = newText, issues = updatedIssues)
                )
            }
        }
        if (preferences.value.autoCheckStudio && newText.trim().length >= 18) {
            _autoCheckStatus.value = AutoCheckStatus.WAITING
            typingEvents.tryEmit(newText)
        }
    }

    private fun runAutoCheck(snapshotText: String) {
        checkJob?.cancel()
        _autoCheckStatus.value = AutoCheckStatus.CHECKING
        checkJob = viewModelScope.launch {
            try {
                val result = repository.quickCheck(
                    text = snapshotText,
                    toneOverride = _selectedTone.value,
                    languageOverride = _selectedLanguage.value
                )
                // Discard stale result if user changed text substantially mid-flight
                if (_draftText.value == snapshotText) {
                    lastAnalyzedText = snapshotText.trim()
                    _analysisState.value = AnalysisUiState.Success(result)
                    _selectedIssueId.value = result.issues.firstOrNull()?.id
                    _autoCheckStatus.value = AutoCheckStatus.DONE
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _autoCheckStatus.value = AutoCheckStatus.IDLE
            }
        }
    }

    fun setDraftAndSwitchToEditor(text: String, autoCheck: Boolean = false) {
        _draftText.value = text
        _selectedTab.value = AppTab.EDITOR
        _rewriteState.value = RewriteUiState.Idle
        _selectedIssueId.value = null
        lastAnalyzedText = ""
        if (autoCheck && text.isNotBlank()) {
            checkGrammar()
        } else {
            _analysisState.value = AnalysisUiState.Idle
            _showHighlights.value = false
        }
    }

    fun clearDraft() {
        checkJob?.cancel()
        rewriteJob?.cancel()
        _draftText.value = ""
        lastAnalyzedText = ""
        _analysisState.value = AnalysisUiState.Idle
        _rewriteState.value = RewriteUiState.Idle
        _showHighlights.value = false
        _selectedIssueId.value = null
        _autoCheckStatus.value = if (preferences.value.autoCheckStudio) AutoCheckStatus.IDLE else AutoCheckStatus.OFF
    }

    fun toggleHighlights(show: Boolean) {
        _showHighlights.value = show
    }

    fun selectIssue(issueId: String?) {
        _selectedIssueId.value = issueId
    }

    fun selectTone(tone: WritingTone) {
        _selectedTone.value = tone
    }

    fun selectLanguage(language: WritingLanguage) {
        _selectedLanguage.value = language
        viewModelScope.launch {
            repository.setDefaultLanguage(language)
        }
    }

    fun checkGrammar() {
        val text = _draftText.value.trim()
        if (text.isEmpty()) {
            _messages.tryEmit("Type or paste some text to check.")
            return
        }
        checkJob?.cancel()
        _rewriteState.value = RewriteUiState.Idle
        _analysisState.value = AnalysisUiState.Loading
        _autoCheckStatus.value = AutoCheckStatus.CHECKING
        _selectedIssueId.value = null

        checkJob = viewModelScope.launch {
            try {
                val result = repository.analyzeAndRecord(
                    text = _draftText.value,
                    tone = _selectedTone.value,
                    language = _selectedLanguage.value,
                    source = "studio"
                )
                lastAnalyzedText = _draftText.value.trim()
                _analysisState.value = AnalysisUiState.Success(result)
                _autoCheckStatus.value = AutoCheckStatus.DONE
                _showHighlights.value = result.issues.isNotEmpty()
                _selectedIssueId.value = result.issues.firstOrNull()?.id
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _autoCheckStatus.value = AutoCheckStatus.IDLE
                _analysisState.value = AnalysisUiState.Error(
                    e.localizedMessage ?: "Couldn't check your text. Please try again."
                )
            }
        }
    }

    fun applyIssue(issue: GrammarIssue) {
        val currentState = _analysisState.value as? AnalysisUiState.Success ?: return
        val updatedText = GrammarTextApplier.applyIssue(_draftText.value, issue)
        val remaining = currentState.result.issues.filterNot { it.id == issue.id }
        val remapped = GrammarTextApplier.recalculateIndices(updatedText, remaining)
        val newScore = if (remapped.isEmpty()) 99 else (currentState.result.score + 4).coerceAtMost(98)

        _draftText.value = updatedText
        lastAnalyzedText = updatedText.trim()
        _analysisState.value = AnalysisUiState.Success(
            currentState.result.copy(
                originalText = updatedText,
                issues = remapped,
                score = newScore
            )
        )
        _selectedIssueId.value = remapped.firstOrNull()?.id
        if (remapped.isEmpty()) _showHighlights.value = false
    }

    fun ignoreIssue(issue: GrammarIssue) {
        val currentState = _analysisState.value as? AnalysisUiState.Success ?: return
        val remaining = currentState.result.issues.filterNot { it.id == issue.id }
        _analysisState.value = AnalysisUiState.Success(
            currentState.result.copy(
                issues = remaining,
                score = if (remaining.isEmpty()) maxOf(currentState.result.score, 96) else currentState.result.score
            )
        )
        _selectedIssueId.value = remaining.firstOrNull()?.id
        if (remaining.isEmpty()) _showHighlights.value = false
    }

    fun applyAllIssues() {
        val currentState = _analysisState.value as? AnalysisUiState.Success ?: return
        val count = currentState.result.issues.size
        if (count == 0) return
        val updatedText = GrammarTextApplier.applyAll(_draftText.value, currentState.result.issues)
        _draftText.value = updatedText
        lastAnalyzedText = updatedText.trim()
        _analysisState.value = AnalysisUiState.Success(
            currentState.result.copy(
                originalText = updatedText,
                correctedText = updatedText,
                issues = emptyList(),
                score = 99
            )
        )
        _showHighlights.value = false
        _selectedIssueId.value = null
        _messages.tryEmit("Applied $count fixes")
    }

    fun addWordToDictionaryAndIgnore(word: String, issueToDismiss: GrammarIssue? = null) {
        val trimmed = word.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            repository.addDictionaryWord(trimmed)
            if (issueToDismiss != null) ignoreIssue(issueToDismiss)
            _messages.tryEmit("Added \"$trimmed\" to dictionary")
        }
    }

    fun removeDictionaryWord(word: String) {
        viewModelScope.launch {
            repository.removeDictionaryWord(word)
        }
    }

    fun rewriteWithTone(tone: WritingTone) {
        val text = _draftText.value.trim()
        if (text.isEmpty()) {
            _messages.tryEmit("Enter text before rewriting.")
            return
        }
        rewriteJob?.cancel()
        _selectedTone.value = tone
        _rewriteState.value = RewriteUiState.Loading
        val label = "${tone.displayName} rewrite"

        rewriteJob = viewModelScope.launch {
            try {
                val rewritten = repository.rewriteTextStream(text, tone, _selectedLanguage.value) { partial ->
                    _rewriteState.value = RewriteUiState.Streaming(label, tone, partial)
                }
                _rewriteState.value = RewriteUiState.Success(label, tone, rewritten)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _rewriteState.value = RewriteUiState.Error(
                    e.localizedMessage ?: "Couldn't rewrite text. Please try again."
                )
            }
        }
    }

    fun translateAndPolish(targetLanguage: WritingLanguage) {
        val text = _draftText.value.trim()
        if (text.isEmpty()) {
            _messages.tryEmit("Enter text before translating.")
            return
        }
        val lang = if (targetLanguage == WritingLanguage.AUTO) WritingLanguage.EN else targetLanguage
        rewriteJob?.cancel()
        _rewriteState.value = RewriteUiState.Loading
        val label = "Translated to ${lang.displayName}"

        rewriteJob = viewModelScope.launch {
            try {
                val translated = repository.translateAndPolishStream(text, lang, _selectedTone.value) { partial ->
                    _rewriteState.value = RewriteUiState.Streaming(label, _selectedTone.value, partial)
                }
                _rewriteState.value = RewriteUiState.Success(label, _selectedTone.value, translated)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _rewriteState.value = RewriteUiState.Error(
                    e.localizedMessage ?: "Couldn't translate text. Please try again."
                )
            }
        }
    }

    fun acceptRewrite() {
        val state = _rewriteState.value as? RewriteUiState.Success ?: return
        _draftText.value = state.text
        lastAnalyzedText = state.text.trim()
        _rewriteState.value = RewriteUiState.Idle
        _analysisState.value = AnalysisUiState.Success(
            GrammarAnalysisResult(
                originalText = state.text,
                correctedText = state.text,
                score = 98,
                readabilityLevel = "Clear",
                detectedTones = listOf(state.tone.displayName),
                detectedLanguageCode = _selectedLanguage.value.code.takeIf { it != "auto" } ?: "en",
                detectedLanguageName = _selectedLanguage.value.displayName,
                summary = "${state.label} applied.",
                issues = emptyList()
            )
        )
        _showHighlights.value = false
        _messages.tryEmit("Applied ${state.label}")
    }

    fun dismissRewrite() {
        rewriteJob?.cancel()
        _rewriteState.value = RewriteUiState.Idle
    }

    fun setDefaultTonePreference(tone: WritingTone) {
        viewModelScope.launch { repository.setDefaultTone(tone) }
    }

    fun setDefaultLanguagePreference(language: WritingLanguage) {
        viewModelScope.launch { repository.setDefaultLanguage(language) }
    }

    fun setAutoCheckStudioPreference(enabled: Boolean) {
        viewModelScope.launch { repository.setAutoCheckStudio(enabled) }
    }

    fun setAutoCheckKeyboardPreference(enabled: Boolean) {
        viewModelScope.launch { repository.setAutoCheckKeyboard(enabled) }
    }

    fun setKeyboardHapticsPreference(enabled: Boolean) {
        viewModelScope.launch { repository.setKeyboardHaptics(enabled) }
    }

    fun setKeyboardShowNumberRowPreference(enabled: Boolean) {
        viewModelScope.launch { repository.setKeyboardShowNumberRow(enabled) }
    }

    fun setKeyboardPredictionsPreference(enabled: Boolean) {
        viewModelScope.launch { repository.setKeyboardPredictionsEnabled(enabled) }
    }

    fun updateHistoryQuery(query: String) {
        _historyQuery.value = query
    }

    fun updateHistoryFilter(filter: HistoryFilter) {
        _historyFilter.value = filter
    }

    fun deleteHistoryItem(entry: CheckHistoryEntity) {
        viewModelScope.launch {
            repository.deleteHistory(entry)
        }
    }

    fun emitMessage(message: String) {
        _messages.tryEmit(message)
    }

    fun refreshKeyboardStatus(context: Context) {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        val targetClass = InkwellKeyboardService::class.java.name
        val enabled = imm.enabledInputMethodList.any {
            it.packageName == context.packageName && it.serviceName == targetClass
        }
        val defaultIme = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.DEFAULT_INPUT_METHOD
        ).orEmpty()
        val isActive = defaultIme.contains(context.packageName) &&
            defaultIme.contains(InkwellKeyboardService::class.java.simpleName)

        _keyboardStatus.value = when {
            isActive -> KeyboardStatus.ACTIVE
            enabled -> KeyboardStatus.ENABLED_NOT_ACTIVE
            else -> KeyboardStatus.DISABLED
        }
    }

    class Factory(private val repository: InkwellRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return InkwellViewModel(repository) as T
        }
    }
}
