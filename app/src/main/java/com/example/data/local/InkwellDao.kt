package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface InkwellDao {
    @Query("SELECT * FROM check_history ORDER BY createdAt DESC LIMIT 100")
    fun observeHistory(): Flow<List<CheckHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHistory(entry: CheckHistoryEntity): Long

    @Query("DELETE FROM check_history WHERE id = :id")
    suspend fun deleteHistoryById(id: Long)

    @Query("DELETE FROM check_history")
    suspend fun clearHistory()

    @Query("SELECT * FROM dictionary_words ORDER BY word ASC")
    fun observeDictionary(): Flow<List<DictionaryWordEntity>>

    @Query("SELECT word FROM dictionary_words")
    suspend fun getDictionaryWordsSnapshot(): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertDictionaryWord(entry: DictionaryWordEntity)

    @Query("DELETE FROM dictionary_words WHERE word = :word")
    suspend fun deleteDictionaryWord(word: String)
}
