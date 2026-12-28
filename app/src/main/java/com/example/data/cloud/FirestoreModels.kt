package com.example.data.cloud

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class FirestoreHistoryEntry(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val originalText: String = "",
    val correctedText: String = "",
    val score: Long = 0L,
    val issueCount: Long = 0L,
    val toneSummary: String = "",
    val readabilityLevel: String = "",
    val languageCode: String = "en",
    val source: String = "studio",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FirestoreDictionaryEntry(
    @DocumentId val id: String = "",
    val userId: String = "",
    val word: String = "",
    @ServerTimestamp val addedAt: Timestamp? = null
)

enum class CloudSyncState {
    SIGNED_OUT,
    SYNCING,
    SYNCED,
    ERROR
}
