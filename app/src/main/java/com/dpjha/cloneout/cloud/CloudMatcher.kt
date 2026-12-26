package com.dpjha.cloneout.cloud

import com.dpjha.cloneout.data.DuplicateGroup
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.data.UNKNOWN_TYPE_NOTE

/** A phone file whose exact content is also in the cloud, with the cloud files that hold it. */
class PhoneMatch(val file: MediaFile, val hash: String, val cloudIds: List<String>)

/** Finds what can be cleaned in a list of cloud files. Pure logic, the same for every provider. */
object CloudMatcher {
    const val LARGE_FLOOR = 50L shl 20
    const val MAX_LARGE = 500
    /** Smaller phone files aren't worth reading to compare. */
    const val PHONE_FLOOR = 100L * 1024

    /** One set of identical files: which one stays and why, and which are picked for cleaning. */
    class Match(val group: DuplicateGroup, val keeper: String, val reason: String, val preselected: Set<String>, val hash: String? = null)

    /** Identical files (same checksum and size). Those in [projects] (see [projectFiles]) are never picked. */
    fun duplicates(files: List<CloudFile>, projects: Set<String> = projectFiles(files)): List<Match> =
        files.filter { it.hash != null && it.file.size > 0 }
            .groupBy { it.hash to it.file.size }
            .values
            .filter { it.size > 1 }
            .map { match(it, projects) }
            // What can go comes first; groups with nothing picked follow.
            .sortedWith(compareBy<Match> { it.preselected.isEmpty() }.thenByDescending { it.group.reclaimable })

    private fun match(same: List<CloudFile>, projects: Set<String>): Match {
        fun inProject(f: CloudFile) = f.file.path in projects
        // Best first: not synced (such a copy goes when the computer drops it), then outside code projects, then shared with others, then the original name, then filed in a folder, then the oldest.
        val ranked = same.sortedWith(
            compareBy<CloudFile> { it.synced }
                .thenBy { inProject(it) }
                .thenByDescending { it.shared }
                .thenBy { looksCopied(it.file.name) }
                .thenBy { atTop(it.file.folder) }
                .thenBy { it.created }
                .thenBy { it.id }
        )
        val keep = ranked.first()
        val rest = ranked.drop(1)
        // Programs and projects need the same file in several places, and the computer would lose it too.
        // Other people may be using a shared file. The user decides about both.
        val group = DuplicateGroup(keep.file.size, ranked.map { it.file }).withSharedKind()
        val picked = if (group.unknownType) emptySet() else rest.filter { !it.shared && !it.synced && !inProject(it) }.mapTo(HashSet()) { it.file.path }
        val reason = when {
            picked.isEmpty() && rest.any { it.synced } -> "Synced from a computer: nothing is picked for you"
            picked.isEmpty() && rest.any { inProject(it) } -> "In a code project: nothing is picked for you"
            group.unknownType -> UNKNOWN_TYPE_NOTE
            keep.shared && rest.any { !it.shared } -> "Keeps the one you share"
            !looksCopied(keep.file.name) && rest.all { looksCopied(it.file.name) } -> "Keeps the original name"
            !atTop(keep.file.folder) && rest.all { atTop(it.file.folder) } -> "Keeps the one in a folder"
            else -> "Keeps the oldest"
        }
        return Match(
            group,
            keep.file.path,
            reason,
            picked,
            keep.hash
        )
    }

    /**
     * Paths of the files in code projects. A project keeps the same library or picture in several places on purpose and
     * breaks when one goes. A folder is a project when it holds a project file or a folder that developer tools make.
     * Libraries count wherever they are: the program next to one needs it.
     */
    fun projectFiles(files: List<CloudFile>): Set<String> {
        val folders = files.mapTo(HashSet()) { it.file.folder }
        val roots = HashSet<String>()
        // A project file right at the top would make everything a project.
        files.forEach { if (!atTop(it.file.folder) && isProjectFile(it.file.name)) roots += it.file.folder }
        folders.forEach { folder ->
            val parts = folder.split('/')
            for (i in 1 until parts.size) {
                val built = parts[i].lowercase() in BUILD_FOLDERS && parts.getOrNull(i + 1)?.lowercase() in BUILD_KINDS
                if (built || parts[i].lowercase() in TOOL_FOLDERS) {
                    // The project is the folder around it, or at the top just the folder itself.
                    roots += parts.take(if (i > 1) i else i + 1).joinToString("/")
                    break
                }
            }
        }
        val inside = folders.filterTo(HashSet()) { folder ->
            generateSequence(folder) { it.substringBeforeLast('/', "").ifEmpty { null } }.any { it in roots }
        }
        return files.filter { it.file.folder in inside || it.file.name.substringAfterLast('.', "").lowercase() in LIBRARIES }.mapTo(HashSet()) { it.file.path }
    }

    private fun isProjectFile(name: String): Boolean =
        name.lowercase().let { it in PROJECT_FILES || it.substringAfterLast('.', "") in PROJECT_TYPES }

    private val PROJECT_FILES = setOf(
        "package.json", "build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts", "pom.xml", "cargo.toml", "go.mod",
        "pubspec.yaml", "pyproject.toml", "composer.json", "gemfile", "cmakelists.txt", "androidmanifest.xml"
    )
    private val PROJECT_TYPES = setOf("sln", "slnx", "csproj", "vbproj", "fsproj", "vcxproj", "pbxproj", "uproject")
    private val LIBRARIES = setOf("dll", "so", "dylib", "ocx")
    private val TOOL_FOLDERS = setOf("node_modules", ".git", ".svn", ".gradle", ".idea", ".vs", "__pycache__", "site-packages")
    private val BUILD_FOLDERS = setOf("bin", "obj")
    private val BUILD_KINDS = setOf("debug", "release", "x86", "x64")

    private fun atTop(folder: String) = '/' !in folder

    private val COPY_NAME = Regex("""^copy( \d+)? of |[ _-]+copy( ?\(?\d+\)?)?(\.[^.]+)?$|\(\d+\)(\.[^.]+)?$""", RegexOption.IGNORE_CASE)

    /** "Copy of plan.pdf", "plan - Copy.pdf", "plan (1).pdf". */
    fun looksCopied(name: String): Boolean = COPY_NAME.containsMatchIn(name)

    /** The biggest files, biggest first. */
    fun large(files: List<CloudFile>): List<MediaFile> =
        files.filter { it.file.size >= LARGE_FLOOR }.sortedByDescending { it.file.size }.take(MAX_LARGE).map { it.file }

    /**
     * Pictures named or filed as screenshots, newest first. Not those of a code project or a synced computer: something
     * else counts on them.
     */
    fun screenshots(files: List<CloudFile>, projects: Set<String> = projectFiles(files)): List<MediaFile> =
        files.filter { f ->
            f.file.kind == FileKind.IMAGE && !f.synced && f.file.path !in projects &&
                (f.file.name.startsWith("screenshot", ignoreCase = true) ||
                    f.file.folder.split('/').any { SCREENSHOT_FOLDER.matches(it) })
        }.map { it.file }.sortedByDescending { it.dateModified }

    private val SCREENSHOT_FOLDER = Regex("screen ?shots?", RegexOption.IGNORE_CASE)

    /** Phone files that could be in the cloud too: some cloud file has exactly the same size. */
    fun phoneCandidates(phone: List<MediaFile>, cloud: List<CloudFile>): List<MediaFile> {
        val sizes = cloud.filter { it.hash != null }.mapTo(HashSet()) { it.file.size }
        return phone.filter { it.size >= PHONE_FLOOR && it.size in sizes }.sortedByDescending { it.size }
    }
}
