package com.dpjha.cloneout

import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.data.SimilarGroup
import com.dpjha.cloneout.data.Tool
import com.dpjha.cloneout.data.isWaSent

/**
 * A storage on this device that can be cleaned. Cloud providers are the other ones (Phase.CLOUD). Every storage opens
 * the same screen, with one tab per [CleanType] that makes sense there.
 */
enum class Place { DEVICE, WHATSAPP }

/** What can be cleaned, the same everywhere. */
enum class CleanType(val label: String) {
    DUPLICATES("Duplicates"),
    /** Checked only when its tab is opened: it takes a while, and the first result shouldn't wait for it. */
    SIMILAR("Similar"),
    SCREENSHOTS("Screenshots"),
    LARGE("Large"),
    /** WhatsApp only: old forwards are clutter, old photos elsewhere are often the ones to keep. */
    OLD_SENT("Old & sent"),
    /** Cloud only: files on this device that are in the cloud too. */
    ON_DEVICE("Device")
}

val Place.types: List<CleanType>
    get() = when (this) {
        Place.DEVICE -> listOf(CleanType.DUPLICATES, CleanType.SIMILAR, CleanType.SCREENSHOTS, CleanType.LARGE)
        // WhatsApp renames what it saves, so screenshots can't be told apart there.
        Place.WHATSAPP -> listOf(CleanType.DUPLICATES, CleanType.SIMILAR, CleanType.LARGE, CleanType.OLD_SENT)
    }

/** The list behind a type; null for the ones that show groups. */
val CleanType.tool: Tool?
    get() = when (this) {
        CleanType.SCREENSHOTS -> Tool.SCREENSHOTS
        CleanType.LARGE -> Tool.LARGE
        CleanType.OLD_SENT -> Tool.WHATSAPP
        else -> null
    }

val Tool.type: CleanType
    get() = when (this) {
        Tool.SCREENSHOTS -> CleanType.SCREENSHOTS
        Tool.LARGE -> CleanType.LARGE
        Tool.WHATSAPP -> CleanType.OLD_SENT
    }

/** A list of the open storage that isn't on screen right now, with what is ticked in it. */
data class ToolList(val files: List<MediaFile>, val selected: Set<String> = emptySet()) {
    fun without(gone: Set<String>) = ToolList(files.filter { it.path !in gone }, selected - gone)
}

/** Chats rarely have files as big as elsewhere: "large" starts lower in WhatsApp. */
const val WA_LARGE_FLOOR = 5L shl 20
const val WA_OLD_DAYS = 90

fun isOldOrSent(file: MediaFile, now: Long = System.currentTimeMillis()): Boolean =
    isWaSent(file.path) || file.dateModified in 1 until now - WA_OLD_DAYS * 86_400_000L

/**
 * [found] put into the results on screen while the check goes on, or when it ends: groups that are there keep their
 * place, new ones follow, and groups the user decided about keep that decision.
 */
fun UiState.withSimilar(found: List<SimilarGroup>): UiState {
    val place = HashMap<String, Int>()
    similarGroups.forEachIndexed { i, g -> g.photos.forEach { place[it.file.path] = i } }
    val groups = found.sortedBy { g -> g.photos.minOf { place[it.file.path] ?: Int.MAX_VALUE } }
    val picked = HashSet<String>()
    for (g in groups) {
        val paths = g.photos.map { it.file.path }
        val mine = paths.filter { it in similarSelected }
        // Two groups can grow together: what was picked in each must never become every photo.
        picked += if (paths.none { it in similarTouched } || mine.size == paths.size) similarPicksOf(g) else mine
    }
    return copy(similarGroups = groups, similarSelected = picked)
}

/**
 * What stays picked after [gone] left. A file can be in more than one tab: when the copy that was to stay is cleaned
 * from another one, the first of those left takes its place, so a group never ends up with every copy picked.
 */
fun keepingOne(groups: List<List<String>>, picked: Set<String>, gone: Set<String>): Set<String> {
    val left = (picked - gone).toMutableSet()
    for (g in groups) {
        if (g.none { it in gone && it !in picked }) continue
        val rest = g.filter { it !in gone }
        if (rest.isNotEmpty() && rest.all { it in left }) left -= rest.first()
    }
    return left
}
