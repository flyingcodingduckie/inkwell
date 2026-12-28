package com.example.data.repository

import android.util.Log
import com.example.data.ai.GrammarAnalysisResult
import com.example.data.ai.InkwellAiEngine
import com.example.data.ai.WritingLanguage
import com.example.data.ai.WritingTone
import com.example.data.cloud.CloudSyncRepository
import com.example.data.cloud.CloudSyncState
import com.example.data.local.CheckHistoryEntity
import com.example.data.local.DictionaryWordEntity
import com.example.data.local.InkwellDao
import com.example.data.preferences.PreferencesRepository
import com.example.data.preferences.UserPreferences
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val TAG = "InkwellRepository"

class InkwellRepository(
    private val aiEngine: InkwellAiEngine,
    private val dao: InkwellDao,
    private val prefsRepo: PreferencesRepository,
    private val cloudSync: CloudSyncRepository
) {
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var historySyncJob: Job? = null
    private var dictSyncJob: Job? = null

    private val _cloudSyncState = MutableStateFlow(CloudSyncState.SIGNED_OUT)
    val cloudSyncState: StateFlow<CloudSyncState> = _cloudSyncState.asStateFlow()

    private val _cloudSyncError = MutableStateFlow<String?>(null)
    val cloudSyncError: StateFlow<String?> = _cloudSyncError.asStateFlow()

    val history: Flow<List<CheckHistoryEntity>> = dao.observeHistory()

    val dictionaryWords: Flow<List<String>> = dao.observeDictionary().map { list ->
        list.map { it.word }
    }

    val preferences: Flow<UserPreferences> = prefsRepo.preferences

    /**
     * Starts real-time cloud sync when a user is signed in with Google.
     * Merges unsynced local records upward and reflects remote changes into Room.
     */
    fun startCloudSync(uid: String) {
        if (uid.isBlank()) return
        stopCloudSync()
        _cloudSyncState.value = CloudSyncState.SYNCING
        _cloudSyncError.value = null

        // Push any local-only records upward first
        syncScope.launch {
            try {
                val localHistory = dao.getHistorySnapshot()
                localHistory.filter { it.cloudId == null }.forEach { entry ->
                    cloudSync.uploadHistoryEntry(entry).onSuccess { cloudId ->
                        dao.markHistorySynced(entry.id, cloudId)
                    }
                }
                val localWords = dao.getDictionaryEntitiesSnapshot()
                localWords.filter { it.cloudId == null }.forEach { entry ->
                    cloudSync.upsertDictionaryWord(entry.word).onSuccess { wordId ->
                        dao.insertDictionaryWord(
                            entry.copy(cloudId = wordId, syncStatus = "SYNCED")
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Initial cloud merge encountered an issue: ${e.message}")
            }
        }

        // Observe remote history
        historySyncJob = syncScope.launch {
            try {
                cloudSync.observeHistory(uid).collect { remoteEntries ->
                    remoteEntries.forEach { remote ->
                        if (remote.id.isNotBlank() && dao.findHistoryByCloudId(remote.id) == null) {
                            dao.insertHistory(
                                CheckHistoryEntity(
                                    title = remote.title,
                                    originalText = remote.originalText,
                                    correctedText = remote.correctedText,
                                    score = remote.score.toInt(),
                                    issueCount = remote.issueCount.toInt(),
                                    toneSummary = remote.toneSummary,
                                    readabilityLevel = remote.readabilityLevel,
                                    languageCode = remote.languageCode,
                                    source = remote.source,
                                    cloudId = remote.id,
                                    syncStatus = "SYNCED",
                                    createdAt = remote.createdAt?.toDate()?.time
                                        ?: System.currentTimeMillis(),
                                    updatedAt = remote.updatedAt?.toDate()?.time
                                        ?: System.currentTimeMillis()
                                )
                            )
                        }
                    }
                    _cloudSyncState.value = CloudSyncState.SYNCED
                    _cloudSyncError.value = null
                }
            } catch (e: CancellationException) {
                val isFirestoreError = generateSequence<Throwable>(e) { it.cause }
                    .any { it is com.google.firebase.firestore.FirebaseFirestoreException }
                if (!isFirestoreError) throw e
                if (Firebase.auth.currentUser?.uid == uid) {
                    _cloudSyncState.value = CloudSyncState.ERROR
                    _cloudSyncError.value = e.cause?.message ?: "Cloud sync paused."
                }
            } catch (e: Exception) {
                if (Firebase.auth.currentUser?.uid == uid) {
                    _cloudSyncState.value = CloudSyncState.ERROR
                    _cloudSyncError.value = e.localizedMessage ?: "Cloud sync error."
                }
            }
        }

        // Observe remote dictionary
        dictSyncJob = syncScope.launch {
            try {
                cloudSync.observeDictionary(uid).collect { remoteWords ->
                    remoteWords.forEach { remote ->
                        if (remote.word.isNotBlank()) {
                            dao.insertDictionaryWord(
                                DictionaryWordEntity(
                                    word = remote.word,
                                    cloudId = remote.id.ifBlank { null },
                                    syncStatus = "SYNCED",
                                    addedAt = remote.addedAt?.toDate()?.time
                                        ?: System.currentTimeMillis()
                                )
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                val isFirestoreError = generateSequence<Throwable>(e) { it.cause }
                    .any { it is com.google.firebase.firestore.FirebaseFirestoreException }
                if (!isFirestoreError) throw e
            } catch (e: Exception) {
                Log.w(TAG, "Dictionary sync error: ${e.message}")
            }
        }
    }

    fun stopCloudSync() {
        historySyncJob?.cancel()
        dictSyncJob?.cancel()
        historySyncJob = null
        dictSyncJob = null
        if (Firebase.auth.currentUser == null) {
            _cloudSyncState.value = CloudSyncState.SIGNED_OUT
            _cloudSyncError.value = null
        }
    }

    suspend fun analyzeAndRecord(
        text: String,
        tone: WritingTone,
        language: WritingLanguage = WritingLanguage.AUTO,
        source: String = "studio"
    ): GrammarAnalysisResult {
        val ignored = dao.getDictionaryWordsSnapshot().map { it.lowercase() }.toSet()
        val result = aiEngine.analyzeText(text, tone, language, ignored)
        saveHistorySnapshot(result, source)
        return result
    }

    suspend fun quickCheck(
        text: String,
        toneOverride: WritingTone? = null,
        languageOverride: WritingLanguage? = null
    ): GrammarAnalysisResult {
        val prefs = prefsRepo.preferences.first()
        val ignored = dao.getDictionaryWordsSnapshot().map { it.lowercase() }.toSet()
        return aiEngine.quickCheck(
            text = text,
            targetTone = toneOverride ?: prefs.defaultTone,
            targetLanguage = languageOverride ?: prefs.defaultLanguage,
            ignoredWords = ignored
        )
    }

    suspend fun polishForKeyboard(
        text: String,
        toneOverride: WritingTone? = null,
        languageOverride: WritingLanguage? = null
    ): String {
        val prefs = prefsRepo.preferences.first()
        return aiEngine.polishForKeyboard(
            text = text,
            targetTone = toneOverride ?: prefs.defaultTone,
            targetLanguage = languageOverride ?: prefs.defaultLanguage
        )
    }

    suspend fun rewriteTextStream(
        text: String,
        tone: WritingTone,
        language: WritingLanguage = WritingLanguage.AUTO,
        onChunk: (String) -> Unit
    ): String {
        return aiEngine.rewriteTextStream(text, tone, language, onChunk)
    }

    suspend fun translateAndPolishStream(
        text: String,
        targetLanguage: WritingLanguage,
        tone: WritingTone,
        onChunk: (String) -> Unit
    ): String {
        return aiEngine.translateAndPolishStream(text, targetLanguage, tone, onChunk)
    }

    suspend fun saveHistorySnapshot(result: GrammarAnalysisResult, source: String) {
        val title = result.originalText
            .lineSequence()
            .firstOrNull { it.isNotBlank() }
            ?.trim()
            ?.take(48)
            ?.let { if (it.length == 48) "$it…" else it }
            ?: "Untitled draft"

        val entity = CheckHistoryEntity(
            title = title,
            originalText = result.originalText,
            correctedText = result.correctedText,
            score = result.score,
            issueCount = result.issues.size,
            toneSummary = result.detectedTones.joinToString(" · ").ifBlank { "Neutral" },
            readabilityLevel = result.readabilityLevel,
            languageCode = result.detectedLanguageCode,
            source = source
        )
        val localId = dao.insertHistory(entity)

        if (Firebase.auth.currentUser != null) {
            cloudSync.uploadHistoryEntry(entity.copy(id = localId)).onSuccess { cloudId ->
                dao.markHistorySynced(localId, cloudId)
            }
        }
    }

    suspend fun deleteHistory(entry: CheckHistoryEntity) {
        dao.deleteHistoryById(entry.id)
        if (!entry.cloudId.isNullOrBlank() && Firebase.auth.currentUser != null) {
            cloudSync.deleteHistoryEntry(entry.cloudId)
        }
    }

    suspend fun addDictionaryWord(raw: String) {
        val cleaned = raw.trim().trim('.', ',', '!', '?', ';', ':').take(64)
        if (cleaned.isEmpty()) return
        val local = DictionaryWordEntity(word = cleaned)
        dao.insertDictionaryWord(local)
        if (Firebase.auth.currentUser != null) {
            cloudSync.upsertDictionaryWord(cleaned).onSuccess { wordId ->
                dao.insertDictionaryWord(local.copy(cloudId = wordId, syncStatus = "SYNCED"))
            }
        }
    }

    suspend fun removeDictionaryWord(word: String) {
        dao.deleteDictionaryWord(word)
        if (Firebase.auth.currentUser != null) {
            cloudSync.deleteDictionaryWord(word)
        }
    }

    suspend fun setDefaultTone(tone: WritingTone) = prefsRepo.setDefaultTone(tone)
    suspend fun setDefaultLanguage(language: WritingLanguage) = prefsRepo.setDefaultLanguage(language)
    suspend fun setAutoCheckStudio(enabled: Boolean) = prefsRepo.setAutoCheckStudio(enabled)
    suspend fun setAutoCheckKeyboard(enabled: Boolean) = prefsRepo.setAutoCheckKeyboard(enabled)
    suspend fun setKeyboardHaptics(enabled: Boolean) = prefsRepo.setKeyboardHaptics(enabled)
    suspend fun setKeyboardShowNumberRow(enabled: Boolean) = prefsRepo.setKeyboardShowNumberRow(enabled)
    suspend fun setKeyboardPredictionsEnabled(enabled: Boolean) = prefsRepo.setKeyboardPredictionsEnabled(enabled)
}
