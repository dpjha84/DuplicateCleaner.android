package com.dpjha.cloneout

import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.data.SimilarGroup
import com.dpjha.cloneout.data.Tool
import com.dpjha.cloneout.data.isWaSent

/**
 * A storage on this device that can be cleaned. Cloud providers are the other ones (Phase.CLOUD). Every storage opens
 * the same page, with one card per [CleanType] that makes sense there.
 */
enum class Place { DEVICE, WHATSAPP }

/** What can be cleaned, the same everywhere. */
enum class CleanType(val label: String) {
    DUPLICATES("Duplicate files"),
    /** Checked only when it is opened: it takes a while, and the first result shouldn't wait for it. */
    SIMILAR("Similar photos"),
    SCREENSHOTS("Screenshots"),
    LARGE("Large files"),
    /** WhatsApp only: old forwards are clutter, old photos elsewhere are often the ones to keep. */
    OLD_SENT("Old and sent files"),
    /** Cloud only: files on this device that are in the cloud too. */
    ON_DEVICE("Also on this device")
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
data class ToolList(val files: List<MediaFile>, val selected: Set<String> = emptySet())

/** Chats rarely have files as big as elsewhere: "large" starts lower in WhatsApp. */
const val WA_LARGE_FLOOR = 5L shl 20
const val WA_OLD_DAYS = 90

/** From this age on, files of a list are offered in one tap: chats go stale faster than videos. */
val CleanType.oldDays: Int
    get() = when (this) {
        CleanType.OLD_SENT -> WA_OLD_DAYS
        else -> 365
    }

/** The files older than [CleanType.oldDays] among [files]. */
fun CleanType.oldOnes(files: List<MediaFile>, now: Long = System.currentTimeMillis()): List<MediaFile> {
    val cutoff = now - oldDays * 86_400_000L
    return files.filter { it.dateModified in 1 until cutoff }
}

enum class FileOrder(val label: String) { TICKED("Ticked first"), BIGGEST("Biggest first"), OLDEST("Oldest first"), NEWEST("Newest first") }

/** How a list starts out. */
val CleanType.usualOrder: FileOrder
    get() = when (this) {
        CleanType.SCREENSHOTS -> FileOrder.NEWEST
        CleanType.LARGE, CleanType.OLD_SENT -> FileOrder.TICKED
        else -> FileOrder.BIGGEST
    }

/** The orders to choose from: "Ticked first" only where some files start ticked and others don't. */
val CleanType.orders: List<FileOrder> get() = FileOrder.entries.filter { it != FileOrder.TICKED || usualOrder == it }

/** [ticked]: what was ticked for the user, not what is ticked now, so nothing jumps away under a tap. */
fun List<MediaFile>.inOrder(order: FileOrder, ticked: Set<String> = emptySet()): List<MediaFile> = when (order) {
    FileOrder.TICKED -> inOrder(FileOrder.OLDEST).partition { it.path in ticked }.let { (first, rest) -> first + rest }
    FileOrder.BIGGEST -> sortedByDescending { it.size }
    FileOrder.NEWEST -> sortedByDescending { it.dateModified }
    // Without a date there is no telling: last.
    FileOrder.OLDEST -> sortedBy { if (it.dateModified > 0) it.dateModified else Long.MAX_VALUE }
}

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
