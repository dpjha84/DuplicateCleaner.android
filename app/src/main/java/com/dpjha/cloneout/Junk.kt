package com.dpjha.cloneout

import com.dpjha.cloneout.data.DuplicateGroup
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile

/*
 * What the lists tick for the user, the same on every storage. A list is not about copies, so only what people rarely
 * miss is ticked: by age, and by where a file came from. Videos made on this device get a whole year; in a cloud, where
 * people keep what matters, they are never ticked for their age. Neither are documents, archives (they can be backups)
 * and unknown types, anywhere.
 */

private const val DAY_MS = 86_400_000L

/** An installer is only needed until the app is installed, a screen recording until it is shared. */
private const val SHORT_LIVED_DAYS = 30
/** Downloads and what came in chats get longer. */
private const val RECEIVED_DAYS = WA_OLD_DAYS

private val DOWNLOADS = Regex("downloads?", RegexOption.IGNORE_CASE)
private val CHATS = Regex("(whatsapp|telegram).*", RegexOption.IGNORE_CASE)
private val RECORDINGS = Regex("screen ?record(er|ings?)?", RegexOption.IGNORE_CASE)
/** Made for installing, unlike an .aab. */
private val INSTALLERS = setOf("apk", "xapk", "apks")
private val MEDIA = setOf(FileKind.IMAGE, FileKind.VIDEO, FileKind.AUDIO)

/** Why [file] is likely not needed any more, in a word or two; null when that can't be told. */
fun CleanType.junkReason(file: MediaFile, now: Long = System.currentTimeMillis()): String? {
    // Without a date there is no telling.
    fun olderThan(days: Int) = file.dateModified in 1 until now - days * DAY_MS
    fun inside(folder: Regex) = file.folder.split('/').any { folder.matches(it) }
    return when (this) {
        CleanType.SCREENSHOTS -> "Old screenshot".takeIf { olderThan(oldDays) }
        CleanType.OLD_SENT -> "Old chat file".takeIf { file.kind in MEDIA && olderThan(oldDays) }
        CleanType.LARGE -> when {
            file.name.substringAfterLast('.', "").lowercase() in INSTALLERS -> "Old installer".takeIf { olderThan(SHORT_LIVED_DAYS) }
            file.kind !in MEDIA -> null
            inside(RECORDINGS) -> "Old screen recording".takeIf { olderThan(SHORT_LIVED_DAYS) }
            inside(CHATS) -> "Old chat file".takeIf { olderThan(RECEIVED_DAYS) }
            inside(DOWNLOADS) && file.kind != FileKind.IMAGE && olderThan(RECEIVED_DAYS) -> "Old download"
            else -> "Over 1 year old".takeIf { file.kind == FileKind.VIDEO && file.remote == null && olderThan(oldDays) }
        }
        else -> null
    }
}

/**
 * The paths a list starts with ticked. Of [groups], the copies [picked] among the duplicates are ticked here too and the
 * others stay, so cleaning both pages never takes every copy. [never]: files something or someone else counts on.
 */
fun CleanType.junk(
    files: List<MediaFile>, groups: List<DuplicateGroup> = emptyList(), picked: Set<String> = emptySet(),
    never: Set<String> = emptySet(), now: Long = System.currentTimeMillis()
): Set<String> {
    val extra = HashSet<String>()
    val kept = HashSet<String>()
    for (g in groups) {
        // Every copy picked by hand is a choice for that page, not for this one.
        if (g.files.all { it.path in picked }) g.files.forEach { kept += it.path }
        else g.files.forEach { if (it.path in picked) extra += it.path else kept += it.path }
    }
    return files.filter { f ->
        // An old screenshot has had its day, with or without a copy.
        f.path !in never && (f.path !in kept || this == CleanType.SCREENSHOTS) && (f.path in extra || junkReason(f, now) != null)
    }.mapTo(HashSet()) { it.path }
}

/**
 * What stays [ticked] in a list after [gone] left. A file ticked as an extra copy is no longer one when the copies that
 * were to stay went from another page: then one of them stays after all.
 */
fun CleanType.tickedAfter(
    gone: Set<String>, ticked: Set<String>, groups: List<DuplicateGroup>, now: Long = System.currentTimeMillis()
): Set<String> {
    val left = (ticked - gone).toMutableSet()
    for (g in groups) {
        if (g.files.none { it.path in gone }) continue
        val rest = g.files.filter { it.path !in gone }
        if (rest.isNotEmpty() && rest.all { it.path in left && (this != CleanType.SCREENSHOTS || junkReason(it, now) == null) }) left -= rest.first().path
    }
    return left
}

/** Says on the page what was ticked and why. */
fun CleanType.tickedFor(place: Place?): String? = when {
    this == CleanType.SCREENSHOTS -> "Ticked for you: screenshots older than $oldDays days."
    this == CleanType.OLD_SENT || this == CleanType.LARGE && place == Place.WHATSAPP ->
        "Ticked for you: photos, videos and audio older than 3 months, and extra copies. One of each copy stays."
    this == CleanType.LARGE && place != null ->
        "Ticked for you: videos older than 1 year, old downloads, chat media, installers and screen recordings, and extra copies."
    this == CleanType.LARGE -> "Ticked for you: old video and audio downloads, chat media, installers and screen recordings, and extra copies."
    else -> null
}
