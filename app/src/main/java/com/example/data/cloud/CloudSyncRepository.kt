package com.example.data.cloud

import android.content.Context
import com.example.R
import com.example.data.local.CheckHistoryEntity
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.security.MessageDigest

class CloudSyncRepository(private val db: FirebaseFirestore) {

    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val auth = Firebase.auth

    private fun requireUserId(): String {
        val uid = auth.currentUser?.uid
        require(!uid.isNullOrBlank()) { "User must be signed in with Google to sync." }
        return uid
    }

    fun observeHistory(uid: String): Flow<List<FirestoreHistoryEntry>> = flow {
        require(uid.isNotBlank()) { "UID must not be blank." }
        val path = "users/$uid/history"
        emitAll(
            db.collection("users")
                .document(uid)
                .collection("history")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .limit(100)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        FirestoreHistoryEntry::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val toLog = firestoreError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(toLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeDictionary(uid: String): Flow<List<FirestoreDictionaryEntry>> = flow {
        require(uid.isNotBlank()) { "UID must not be blank." }
        val path = "users/$uid/dictionary"
        emitAll(
            db.collection("users")
                .document(uid)
                .collection("dictionary")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        FirestoreDictionaryEntry::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val toLog = firestoreError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(toLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun uploadHistoryEntry(entry: CheckHistoryEntity): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/history"
        return try {
            val uid = requireUserId()
            val colRef = db.collection("users").document(uid).collection("history")
            val docRef = if (!entry.cloudId.isNullOrBlank() && isValidDocId(entry.cloudId)) {
                colRef.document(entry.cloudId)
            } else {
                colRef.document()
            }
            docPath = docRef.path

            val safeSource = if (entry.source in setOf("studio", "keyboard", "selection")) {
                entry.source
            } else {
                "studio"
            }
            val safeLang = entry.languageCode.trim().lowercase().take(16).let {
                if (it.length >= 2) it else "en"
            }
            val payload = mapOf(
                "userId" to uid,
                "title" to entry.title.trim().take(120).ifBlank { "Untitled draft" },
                "originalText" to entry.originalText.take(50000).ifBlank { " " },
                "correctedText" to entry.correctedText.take(50000).ifBlank { " " },
                "score" to entry.score.coerceIn(0, 100),
                "issueCount" to entry.issueCount.coerceIn(0, 500),
                "toneSummary" to entry.toneSummary.take(120),
                "readabilityLevel" to entry.readabilityLevel.take(60),
                "languageCode" to safeLang,
                "source" to safeSource,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteHistoryEntry(cloudId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/history/$cloudId"
        return try {
            val uid = requireUserId()
            require(isValidDocId(cloudId)) { "Invalid history document ID." }
            val docRef = db.collection("users").document(uid).collection("history").document(cloudId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun upsertDictionaryWord(word: String): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/dictionary"
        return try {
            val uid = requireUserId()
            val cleaned = word.trim().take(64)
            require(cleaned.isNotEmpty()) { "Dictionary word must not be empty." }
            val wordId = wordDocId(cleaned)
            val docRef = db.collection("users").document(uid).collection("dictionary").document(wordId)
            docPath = docRef.path
            val payload = mapOf(
                "userId" to uid,
                "word" to cleaned,
                "addedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(wordId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteDictionaryWord(word: String): Result<Unit> {
        val wordId = wordDocId(word)
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/dictionary/$wordId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("dictionary").document(wordId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    private fun wordDocId(word: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(word.trim().lowercase().toByteArray(Charsets.UTF_8))
        return "w_" + digest.take(12).joinToString("") { "%02x".format(it) }
    }

    private fun isValidDocId(id: String): Boolean {
        return id.length in 1..128 && id.matches(Regex("^[a-zA-Z0-9_\\-]+$"))
    }
}
