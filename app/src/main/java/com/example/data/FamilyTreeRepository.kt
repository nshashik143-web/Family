package com.example.data

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.Locale

data class MergeSummary(
    val addedCount: Int,
    val updatedCount: Int,
)

class FamilyTreeRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireAuthorizedUid(expectedUserId: String): String {
        val current = auth.currentUser?.uid
            ?: throw IllegalStateException("Please sign in with Google to access your family tree.")
        check(current == expectedUserId) { "Signed-in account changed; refusing cross-user access." }
        return current
    }

    private fun membersCollection(userId: String) =
        db.collection("users").document(userId).collection("members")

    fun observeMembers(userId: String): Flow<List<FamilyMember>> = flow {
        val uid = requireAuthorizedUid(userId)
        val path = "users/$uid/members"
        emitAll(
            membersCollection(uid)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        FamilyMember::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedWith(
                        compareBy<FamilyMember> { it.sortOrder }
                            .thenBy { it.name.lowercase(Locale.ROOT) }
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun addMember(
        userId: String,
        name: String,
        years: String,
        spouse: String,
        parentId: String,
        photoDataUrl: String,
        notes: String,
        sortOrder: Long,
    ): Result<String> {
        var docPath = "users/$userId/members"
        return try {
            val uid = requireAuthorizedUid(userId)
            val cleanName = name.trim()
            require(cleanName.isNotEmpty() && cleanName.length <= MemberLimits.MAX_NAME_LENGTH) {
                "Full name must be between 1 and ${MemberLimits.MAX_NAME_LENGTH} characters."
            }
            val safeParent = parentId.trim()
            require(safeParent.isEmpty() || (safeParent.length <= MemberLimits.MAX_ID_LENGTH && MemberLimits.VALID_ID_REGEX.matches(safeParent))) {
                "Invalid parent reference."
            }
            require(photoDataUrl.length <= MemberLimits.MAX_PHOTO_DATA_URL_LENGTH) {
                "Photo exceeds the 300 KB limit."
            }

            val docRef = membersCollection(uid).document()
            docPath = docRef.path
            val payload = buildCreatePayload(
                uid = uid,
                name = cleanName,
                years = years.trim().take(MemberLimits.MAX_YEARS_LENGTH),
                spouse = spouse.trim().take(MemberLimits.MAX_SPOUSE_LENGTH),
                parentId = safeParent,
                photoDataUrl = photoDataUrl,
                notes = notes.trim().take(MemberLimits.MAX_NOTES_LENGTH),
                sortOrder = sortOrder.coerceIn(0L, MemberLimits.MAX_SORT_ORDER),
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

    suspend fun updateMember(
        userId: String,
        memberId: String,
        name: String,
        years: String,
        spouse: String,
        parentId: String,
        photoDataUrl: String,
        notes: String,
    ): Result<Unit> {
        val docPath = "users/$userId/members/$memberId"
        return try {
            val uid = requireAuthorizedUid(userId)
            require(memberId.isNotBlank() && MemberLimits.VALID_ID_REGEX.matches(memberId)) {
                "Invalid member ID."
            }
            val cleanName = name.trim()
            require(cleanName.isNotEmpty() && cleanName.length <= MemberLimits.MAX_NAME_LENGTH) {
                "Full name must be between 1 and ${MemberLimits.MAX_NAME_LENGTH} characters."
            }
            val safeParent = parentId.trim()
            require(safeParent != memberId) { "A member cannot be their own parent." }
            require(safeParent.isEmpty() || (safeParent.length <= MemberLimits.MAX_ID_LENGTH && MemberLimits.VALID_ID_REGEX.matches(safeParent))) {
                "Invalid parent reference."
            }
            require(photoDataUrl.length <= MemberLimits.MAX_PHOTO_DATA_URL_LENGTH) {
                "Photo exceeds the 300 KB limit."
            }

            val updates = mapOf(
                "name" to cleanName,
                "years" to years.trim().take(MemberLimits.MAX_YEARS_LENGTH),
                "spouse" to spouse.trim().take(MemberLimits.MAX_SPOUSE_LENGTH),
                "parentId" to safeParent,
                "photoDataUrl" to photoDataUrl,
                "notes" to notes.trim().take(MemberLimits.MAX_NOTES_LENGTH),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            membersCollection(uid).document(memberId).update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    /** Deletes [memberId] and promotes any direct children to root nodes (matching the web prototype). */
    suspend fun deleteMember(
        userId: String,
        memberId: String,
        allMembers: List<FamilyMember>,
    ): Result<Unit> {
        val docPath = "users/$userId/members/$memberId"
        return try {
            val uid = requireAuthorizedUid(userId)
            require(memberId.isNotBlank() && MemberLimits.VALID_ID_REGEX.matches(memberId)) {
                "Invalid member ID."
            }
            val col = membersCollection(uid)
            val batch = db.batch()
            batch.delete(col.document(memberId))
            allMembers.filter { it.parentId == memberId }.forEach { child ->
                if (child.id.isNotBlank() && MemberLimits.VALID_ID_REGEX.matches(child.id)) {
                    batch.update(
                        col.document(child.id),
                        mapOf(
                            "parentId" to "",
                            "updatedAt" to FieldValue.serverTimestamp(),
                        )
                    )
                }
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun resetToSample(userId: String, currentMembers: List<FamilyMember>): Result<Unit> {
        return restoreFromImport(userId, currentMembers, SAMPLE_FAMILY_MEMBERS).map { Unit }
    }

    /** Replaces the entire family tree with [incomingMembers] using chunked Firestore write batches. */
    suspend fun restoreFromImport(
        userId: String,
        currentMembers: List<FamilyMember>,
        incomingMembers: List<FamilyMember>,
    ): Result<Int> {
        val colPath = "users/$userId/members"
        return try {
            val uid = requireAuthorizedUid(userId)
            val col = membersCollection(uid)
            val ops = mutableListOf<(com.google.firebase.firestore.WriteBatch) -> Unit>()

            val incomingIds = incomingMembers.map { sanitizeMemberId(it.id) }.toSet()
            // Delete existing members not present in the imported dataset
            currentMembers.forEach { existing ->
                if (existing.id.isNotBlank() && existing.id !in incomingIds) {
                    ops.add { batch -> batch.delete(col.document(existing.id)) }
                }
            }

            // Upsert imported members (update preserves createdAt if already exists)
            val existingById = currentMembers.associateBy { it.id }
            incomingMembers.forEachIndexed { idx, member ->
                val docId = sanitizeMemberId(member.id, fallbackPrefix = "m_${idx + 1}")
                val safeParent = if (member.parentId in incomingIds && member.parentId != docId) {
                    member.parentId
                } else ""
                val sortOrder = idx.toLong().coerceIn(0L, MemberLimits.MAX_SORT_ORDER)

                if (existingById.containsKey(docId)) {
                    ops.add { batch ->
                        batch.update(
                            col.document(docId),
                            mapOf(
                                "name" to member.name.trim().take(MemberLimits.MAX_NAME_LENGTH),
                                "years" to member.years.trim().take(MemberLimits.MAX_YEARS_LENGTH),
                                "spouse" to member.spouse.trim().take(MemberLimits.MAX_SPOUSE_LENGTH),
                                "parentId" to safeParent,
                                "photoDataUrl" to member.photoDataUrl.take(MemberLimits.MAX_PHOTO_DATA_URL_LENGTH),
                                "notes" to member.notes.trim().take(MemberLimits.MAX_NOTES_LENGTH),
                                "sortOrder" to sortOrder,
                                "updatedAt" to FieldValue.serverTimestamp(),
                            )
                        )
                    }
                } else {
                    ops.add { batch ->
                        batch.set(
                            col.document(docId),
                            buildCreatePayload(
                                uid = uid,
                                name = member.name.trim().take(MemberLimits.MAX_NAME_LENGTH),
                                years = member.years.trim().take(MemberLimits.MAX_YEARS_LENGTH),
                                spouse = member.spouse.trim().take(MemberLimits.MAX_SPOUSE_LENGTH),
                                parentId = safeParent,
                                photoDataUrl = member.photoDataUrl.take(MemberLimits.MAX_PHOTO_DATA_URL_LENGTH),
                                notes = member.notes.trim().take(MemberLimits.MAX_NOTES_LENGTH),
                                sortOrder = sortOrder,
                            )
                        )
                    }
                }
            }

            commitChunked(ops)
            Result.success(incomingMembers.size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, colPath)
            Result.failure(e)
        }
    }

    /** Merges [incomingMembers] into [currentMembers]: updates matching IDs and appends new ones. */
    suspend fun mergeFromImport(
        userId: String,
        currentMembers: List<FamilyMember>,
        incomingMembers: List<FamilyMember>,
    ): Result<MergeSummary> {
        val colPath = "users/$userId/members"
        return try {
            val uid = requireAuthorizedUid(userId)
            val col = membersCollection(uid)
            val existingById = currentMembers.associateBy { it.id }
            val validFinalIds = existingById.keys + incomingMembers.map { sanitizeMemberId(it.id) }.toSet()
            var nextSortOrder = (currentMembers.maxOfOrNull { it.sortOrder } ?: -1L) + 1L
            var added = 0
            var updated = 0

            val ops = mutableListOf<(com.google.firebase.firestore.WriteBatch) -> Unit>()
            incomingMembers.forEachIndexed { idx, member ->
                val docId = sanitizeMemberId(member.id, fallbackPrefix = "imp_${idx + 1}")
                val safeParent = if (member.parentId in validFinalIds && member.parentId != docId) {
                    member.parentId
                } else ""
                val existing = existingById[docId]
                if (existing != null) {
                    updated++
                    // Preserve existing photo if imported record leaves photo empty
                    val mergedPhoto = member.photoDataUrl.ifBlank { existing.photoDataUrl }
                        .take(MemberLimits.MAX_PHOTO_DATA_URL_LENGTH)
                    ops.add { batch ->
                        batch.update(
                            col.document(docId),
                            mapOf(
                                "name" to member.name.trim().take(MemberLimits.MAX_NAME_LENGTH),
                                "years" to member.years.trim().take(MemberLimits.MAX_YEARS_LENGTH),
                                "spouse" to member.spouse.trim().take(MemberLimits.MAX_SPOUSE_LENGTH),
                                "parentId" to safeParent,
                                "photoDataUrl" to mergedPhoto,
                                "notes" to member.notes.trim().take(MemberLimits.MAX_NOTES_LENGTH),
                                "updatedAt" to FieldValue.serverTimestamp(),
                            )
                        )
                    }
                } else {
                    added++
                    val sortOrder = nextSortOrder.coerceAtMost(MemberLimits.MAX_SORT_ORDER)
                    nextSortOrder++
                    ops.add { batch ->
                        batch.set(
                            col.document(docId),
                            buildCreatePayload(
                                uid = uid,
                                name = member.name.trim().take(MemberLimits.MAX_NAME_LENGTH),
                                years = member.years.trim().take(MemberLimits.MAX_YEARS_LENGTH),
                                spouse = member.spouse.trim().take(MemberLimits.MAX_SPOUSE_LENGTH),
                                parentId = safeParent,
                                photoDataUrl = member.photoDataUrl.take(MemberLimits.MAX_PHOTO_DATA_URL_LENGTH),
                                notes = member.notes.trim().take(MemberLimits.MAX_NOTES_LENGTH),
                                sortOrder = sortOrder,
                            )
                        )
                    }
                }
            }

            commitChunked(ops)
            Result.success(MergeSummary(addedCount = added, updatedCount = updated))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, colPath)
            Result.failure(e)
        }
    }

    private suspend fun commitChunked(ops: List<(com.google.firebase.firestore.WriteBatch) -> Unit>) {
        // Keep well below Firestore's 500-write batch limit
        ops.chunked(400).forEach { chunk ->
            val batch = db.batch()
            chunk.forEach { apply -> apply(batch) }
            batch.commit().await()
        }
    }

    private fun buildCreatePayload(
        uid: String,
        name: String,
        years: String,
        spouse: String,
        parentId: String,
        photoDataUrl: String,
        notes: String,
        sortOrder: Long,
    ): Map<String, Any> = mapOf(
        "userId" to uid,
        "name" to name,
        "years" to years,
        "spouse" to spouse,
        "parentId" to parentId,
        "photoDataUrl" to photoDataUrl,
        "notes" to notes,
        "sortOrder" to sortOrder,
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp(),
    )
}
