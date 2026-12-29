package com.example.data

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class ImportParseResult(
    val members: List<FamilyMember>,
    val warnings: List<String> = emptyList(),
)

/**
 * Exports and imports family tree data as portable JSON compatible with both
 * this Android app's envelope format and the web prototype's raw JSON array.
 */
object FamilyTreeJsonCodec {

    private const val EXPORT_VERSION = 1
    private const val EXPORT_APP_NAME = "Family Tree Album"

    fun exportToJson(members: List<FamilyMember>): String {
        val membersArray = JSONArray()
        val sorted = members.sortedWith(compareBy<FamilyMember> { it.sortOrder }.thenBy { it.name.lowercase(Locale.ROOT) })
        for (member in sorted) {
            val obj = JSONObject().apply {
                put("id", member.id)
                put("name", member.name)
                put("years", member.years)
                put("spouse", member.spouse)
                put("parentId", if (member.parentId.isBlank()) JSONObject.NULL else member.parentId)
                put("photo", member.photoDataUrl)
                put("notes", member.notes)
                put("sortOrder", member.sortOrder)
            }
            membersArray.put(obj)
        }

        val timestampFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

        val root = JSONObject().apply {
            put("version", EXPORT_VERSION)
            put("app", EXPORT_APP_NAME)
            put("exportedAt", timestampFormat.format(Date()))
            put("members", membersArray)
        }
        return root.toString(2)
    }

    fun parseFromJson(rawJson: String): Result<ImportParseResult> {
        val trimmed = rawJson.trim().removePrefix("\uFEFF")
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("The selected file is empty."))
        }

        return try {
            val jsonArray: JSONArray = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> {
                    val obj = JSONObject(trimmed)
                    obj.optJSONArray("members")
                        ?: return Result.failure(
                            IllegalArgumentException("JSON object must contain a \"members\" array.")
                        )
                }
                else -> return Result.failure(
                    IllegalArgumentException("Invalid JSON format. Expected a family tree object or array.")
                )
            }

            if (jsonArray.length() == 0) {
                return Result.failure(IllegalArgumentException("No family members were found in this file."))
            }

            val warnings = mutableListOf<String>()
            val idRemap = mutableMapOf<String, String>()
            val usedIds = mutableSetOf<String>()
            data class RawEntry(
                val finalId: String,
                val originalParentId: String,
                val name: String,
                val years: String,
                val spouse: String,
                val photoDataUrl: String,
                val notes: String,
                val sortOrder: Long,
            )

            val entries = mutableListOf<RawEntry>()
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.optJSONObject(i)
                if (obj == null) {
                    warnings.add("Skipped entry #${i + 1} because it is not a JSON object.")
                    continue
                }

                val name = obj.optString("name", "").trim()
                if (name.isEmpty()) {
                    warnings.add("Skipped entry #${i + 1} because it is missing a full name.")
                    continue
                }
                val safeName = if (name.length > MemberLimits.MAX_NAME_LENGTH) {
                    warnings.add("Trimmed long name for \"$name\".")
                    name.take(MemberLimits.MAX_NAME_LENGTH)
                } else name

                val rawId = if (obj.isNull("id")) "" else obj.optString("id", "").trim()
                var candidateId = sanitizeMemberId(rawId, fallbackPrefix = "imp_${i + 1}")
                var suffix = 2
                while (!usedIds.add(candidateId)) {
                    val tail = "_$suffix"
                    candidateId = (candidateId.take(MemberLimits.MAX_ID_LENGTH - tail.length) + tail)
                    suffix++
                }
                if (rawId.isNotEmpty()) {
                    idRemap[rawId] = candidateId
                }

                val rawParentId = if (obj.isNull("parentId")) "" else obj.optString("parentId", "").trim()
                val rawYears = if (obj.isNull("years")) "" else obj.optString("years", "").trim()
                val rawSpouse = if (obj.isNull("spouse")) "" else obj.optString("spouse", "").trim()
                val rawNotes = if (obj.isNull("notes")) "" else obj.optString("notes", "").trim()
                val rawPhoto = when {
                    obj.has("photo") && !obj.isNull("photo") -> obj.optString("photo", "").trim()
                    obj.has("photoDataUrl") && !obj.isNull("photoDataUrl") -> obj.optString("photoDataUrl", "").trim()
                    else -> ""
                }

                val safePhoto = if (rawPhoto.length > MemberLimits.MAX_PHOTO_DATA_URL_LENGTH) {
                    warnings.add("Omitted oversized photo for $safeName (exceeds 300 KB limit).")
                    ""
                } else rawPhoto

                val sortOrder = if (obj.has("sortOrder") && !obj.isNull("sortOrder")) {
                    obj.optLong("sortOrder", i.toLong()).coerceIn(0L, MemberLimits.MAX_SORT_ORDER)
                } else {
                    i.toLong().coerceIn(0L, MemberLimits.MAX_SORT_ORDER)
                }

                entries.add(
                    RawEntry(
                        finalId = candidateId,
                        originalParentId = rawParentId,
                        name = safeName,
                        years = rawYears.take(MemberLimits.MAX_YEARS_LENGTH),
                        spouse = rawSpouse.take(MemberLimits.MAX_SPOUSE_LENGTH),
                        photoDataUrl = safePhoto,
                        notes = rawNotes.take(MemberLimits.MAX_NOTES_LENGTH),
                        sortOrder = sortOrder
                    )
                )
            }

            if (entries.isEmpty()) {
                return Result.failure(IllegalArgumentException("No valid family members could be read from this file."))
            }

            val parsedMembers = entries.map { entry ->
                val resolvedParent = when {
                    entry.originalParentId.isBlank() -> ""
                    idRemap.containsKey(entry.originalParentId) -> idRemap.getValue(entry.originalParentId)
                    MemberLimits.VALID_ID_REGEX.matches(entry.originalParentId) -> entry.originalParentId
                    else -> ""
                }
                val safeParent = if (resolvedParent == entry.finalId) "" else resolvedParent
                FamilyMember(
                    id = entry.finalId,
                    name = entry.name,
                    years = entry.years,
                    spouse = entry.spouse,
                    parentId = safeParent,
                    photoDataUrl = entry.photoDataUrl,
                    notes = entry.notes,
                    sortOrder = entry.sortOrder,
                )
            }

            // Guard against direct or indirect cycles introduced by malformed JSON
            val cycleSafe = breakCycles(parsedMembers)

            Result.success(ImportParseResult(members = cycleSafe, warnings = warnings))
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException("Could not parse JSON file: ${e.localizedMessage ?: "invalid syntax"}"))
        }
    }

    private fun breakCycles(members: List<FamilyMember>): List<FamilyMember> {
        val byId = members.associateBy { it.id }.toMutableMap()
        val result = mutableListOf<FamilyMember>()
        for (member in members) {
            var current = member.parentId
            val seen = mutableSetOf(member.id)
            var hasCycle = false
            while (current.isNotBlank() && byId.containsKey(current)) {
                if (!seen.add(current)) {
                    hasCycle = true
                    break
                }
                current = byId[current]?.parentId.orEmpty()
            }
            val fixed = if (hasCycle) member.copy(parentId = "") else member
            byId[fixed.id] = fixed
            result.add(fixed)
        }
        return result
    }
}
