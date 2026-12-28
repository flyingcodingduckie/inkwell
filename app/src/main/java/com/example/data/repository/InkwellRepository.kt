package com.example.data.repository

import com.example.data.ai.GrammarAnalysisResult
import com.example.data.ai.InkwellAiEngine
import com.example.data.ai.WritingTone
import com.example.data.local.CheckHistoryEntity
import com.example.data.local.DictionaryWordEntity
import com.example.data.local.InkwellDao
import com.example.data.preferences.PreferencesRepository
import com.example.data.preferences.UserPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

class InkwellRepository(
    private val aiEngine: InkwellAiEngine,
    private val dao: InkwellDao,
    private val prefsRepo: PreferencesRepository
) {
    val history: Flow<List<CheckHistoryEntity>> = dao.observeHistory()

    val dictionaryWords: Flow<List<String>> = dao.observeDictionary().map { list ->
        list.map { it.word }
    }

    val preferences: Flow<UserPreferences> = prefsRepo.preferences

    suspend fun analyzeAndRecord(
        text: String,
        tone: WritingTone,
        source: String = "studio"
    ): GrammarAnalysisResult {
        val ignored = dao.getDictionaryWordsSnapshot().map { it.lowercase() }.toSet()
        val result = aiEngine.analyzeText(text, tone, ignored)
        saveHistorySnapshot(result, source)
        return result
    }

    suspend fun quickCheckForKeyboard(text: String, toneOverride: WritingTone? = null): GrammarAnalysisResult {
        val prefs = prefsRepo.preferences.first()
        val ignored = dao.getDictionaryWordsSnapshot().map { it.lowercase() }.toSet()
        return aiEngine.quickCheckForKeyboard(text, toneOverride ?: prefs.defaultTone, ignored)
    }

    suspend fun rewriteTextStream(
        text: String,
        tone: WritingTone,
        onChunk: (String) -> Unit
    ): String {
        return aiEngine.rewriteTextStream(text, tone, onChunk)
    }

    suspend fun getIgnoredWordsSnapshot(): Set<String> {
        return dao.getDictionaryWordsSnapshot().map { it.lowercase() }.toSet()
    }

    suspend fun saveHistorySnapshot(result: GrammarAnalysisResult, source: String) {
        val title = result.originalText
            .lineSequence()
            .firstOrNull { it.isNotBlank() }
            ?.trim()
            ?.take(48)
            ?.let { if (it.length == 48) "$it…" else it }
            ?: "Untitled draft"

        dao.insertHistory(
            CheckHistoryEntity(
                title = title,
                originalText = result.originalText,
                correctedText = result.correctedText,
                score = result.score,
                issueCount = result.issues.size,
                toneSummary = result.detectedTones.joinToString(" · ").ifBlank { "Neutral" },
                readabilityLevel = result.readabilityLevel,
                source = source
            )
        )
    }

    suspend fun deleteHistory(id: Long) = dao.deleteHistoryById(id)

    suspend fun addDictionaryWord(raw: String) {
        val cleaned = raw.trim().trim('.', ',', '!', '?', ';', ':')
        if (cleaned.isNotEmpty()) {
            dao.insertDictionaryWord(DictionaryWordEntity(word = cleaned))
        }
    }

    suspend fun removeDictionaryWord(word: String) {
        dao.deleteDictionaryWord(word)
    }

    suspend fun setDefaultTone(tone: WritingTone) = prefsRepo.setDefaultTone(tone)

    suspend fun setKeyboardHaptics(enabled: Boolean) = prefsRepo.setKeyboardHaptics(enabled)
}
