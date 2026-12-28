package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "check_history")
data class CheckHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val originalText: String,
    val correctedText: String,
    val score: Int,
    val issueCount: Int,
    val toneSummary: String,
    val readabilityLevel: String,
    val languageCode: String = "en",
    val source: String, // "studio", "keyboard", "selection"
    val cloudId: String? = null,
    val syncStatus: String = "LOCAL_ONLY", // "LOCAL_ONLY", "SYNCED"
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "dictionary_words")
data class DictionaryWordEntity(
    @PrimaryKey val word: String,
    val cloudId: String? = null,
    val syncStatus: String = "LOCAL_ONLY",
    val addedAt: Long = System.currentTimeMillis()
)
