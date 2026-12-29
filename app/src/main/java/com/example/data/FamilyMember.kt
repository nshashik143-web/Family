package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class FamilyMember(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val years: String = "",
    val spouse: String = "",
    val parentId: String = "",
    val photoDataUrl: String = "",
    val notes: String = "",
    val sortOrder: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

object MemberLimits {
    const val MAX_ID_LENGTH = 128
    const val MAX_NAME_LENGTH = 100
    const val MAX_YEARS_LENGTH = 60
    const val MAX_SPOUSE_LENGTH = 100
    const val MAX_NOTES_LENGTH = 2000
    const val MAX_PHOTO_DATA_URL_LENGTH = 300_000
    const val MAX_SORT_ORDER = 1_000_000L
    val VALID_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]+$")
}

fun sanitizeMemberId(raw: String, fallbackPrefix: String = "member"): String {
    val cleaned = raw.trim()
        .replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
        .trim('_')
        .take(MemberLimits.MAX_ID_LENGTH)
    return if (cleaned.isNotEmpty() && MemberLimits.VALID_ID_REGEX.matches(cleaned)) {
        cleaned
    } else {
        "${fallbackPrefix}_${System.nanoTime().toString(36)}"
    }
}

val SAMPLE_FAMILY_MEMBERS: List<FamilyMember> = listOf(
    FamilyMember(
        id = "1",
        name = "Grandpa Rao",
        years = "1945–2018",
        spouse = "Grandma Rao",
        parentId = "",
        photoDataUrl = "",
        notes = "Loved morning filter coffee and Sunday cricket.",
        sortOrder = 0L
    ),
    FamilyMember(
        id = "2",
        name = "Arjun",
        years = "1974–",
        spouse = "Meera",
        parentId = "1",
        photoDataUrl = "",
        notes = "Archivist of the family photo trunks.",
        sortOrder = 1L
    ),
    FamilyMember(
        id = "3",
        name = "Kavita",
        years = "1978–",
        spouse = "Rohan",
        parentId = "1",
        photoDataUrl = "",
        notes = "Hosts every Diwali dinner.",
        sortOrder = 2L
    ),
    FamilyMember(
        id = "4",
        name = "Aarav",
        years = "2004–",
        spouse = "",
        parentId = "2",
        photoDataUrl = "",
        notes = "Studying architecture.",
        sortOrder = 3L
    ),
    FamilyMember(
        id = "5",
        name = "Diya",
        years = "2008–",
        spouse = "",
        parentId = "3",
        photoDataUrl = "",
        notes = "Plays classical violin.",
        sortOrder = 4L
    ),
)

/** Returns the set of all descendant IDs of [memberId] to prevent parent cycles. */
fun collectDescendantIds(memberId: String, allMembers: List<FamilyMember>): Set<String> {
    if (memberId.isBlank()) return emptySet()
    val childrenByParent = allMembers.groupBy { it.parentId }
    val visited = mutableSetOf<String>()
    val stack = ArrayDeque<String>()
    stack.add(memberId)
    while (stack.isNotEmpty()) {
        val current = stack.removeLast()
        childrenByParent[current].orEmpty().forEach { child ->
            if (visited.add(child.id)) {
                stack.add(child.id)
            }
        }
    }
    return visited
}

/** Computes generation depth (1-based) for each member, guarding against cycles. */
fun computeGenerationMap(members: List<FamilyMember>): Map<String, Int> {
    val byId = members.associateBy { it.id }
    val memo = mutableMapOf<String, Int>()

    fun depth(id: String, visiting: MutableSet<String>): Int {
        memo[id]?.let { return it }
        if (!visiting.add(id)) return 1
        val member = byId[id]
        val d = if (member == null || member.parentId.isBlank() || !byId.containsKey(member.parentId)) {
            1
        } else {
            depth(member.parentId, visiting) + 1
        }
        visiting.remove(id)
        memo[id] = d
        return d
    }

    members.forEach { depth(it.id, mutableSetOf()) }
    return memo
}
