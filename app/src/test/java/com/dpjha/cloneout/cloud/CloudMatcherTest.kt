package com.dpjha.cloneout.cloud

import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.data.RemoteFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudMatcherTest {
    private fun f(
        id: String, name: String = "a.pdf", folder: String = "My Drive", hash: String? = "h", size: Long = 100,
        shared: Boolean = false, created: Long = 1, synced: Boolean = false
    ) = CloudFile(
        MediaFile("cloud:x:$id", name, size, FileKind.DOCUMENT, created, folder, RemoteFile("x", id, null, null)), hash, shared, created, synced = synced
    )

    private fun only(vararg files: CloudFile) = CloudMatcher.duplicates(files.toList()).single()

    /** The list and its total used to stop at 500 files without saying so. */
    @Test fun allLargeFilesCount() = assertEquals(700, CloudMatcher.large(List(900) { f("$it", size = if (it < 700) 60L shl 20 else 1) }).size)

    @Test fun sameContentIsAGroup_differentOrUnknownContentIsNot() {
        assertEquals(2, only(f("1"), f("2"), f("3", hash = "other")).group.files.size)
        assertTrue(CloudMatcher.duplicates(listOf(f("1", hash = null), f("2", hash = null))).isEmpty())
        assertTrue(CloudMatcher.duplicates(listOf(f("1", size = 1), f("2", size = 2))).isEmpty())
    }

    @Test fun screenshotsByNameOrFolder_notThoseOfAProject() {
        fun pic(id: String, name: String, folder: String = "My Drive", synced: Boolean = false, at: Long = 1) =
            f(id, synced = synced).let { it.copy(file = it.file.copy(name = name, folder = folder, kind = FileKind.IMAGE, dateModified = at)) }
        val found = CloudMatcher.screenshots(
            listOf(
                pic("1", "Screenshot_1.png"), pic("2", "a.png", "My Drive/Phone/Screenshots", at = 5), pic("3", "a.png"),
                pic("4", "Screenshot_2.png", synced = true), pic("5", "Screenshot_3.png", "My Drive/App/docs"),
                f("6", "Screenshot.pdf"), f("7", "App.sln", "My Drive/App"), pic("8", "a.png", "My Drive/My screenshots app")
            )
        )
        assertEquals("newest first", listOf("cloud:x:2", "cloud:x:1"), found.map { it.path })
    }

    @Test fun unknownTypesAreShownButNotPicked() {
        fun other(id: String) = f(id).let { it.copy(file = it.file.copy(name = "$id.dat", kind = FileKind.OTHER)) }
        val m = only(other("1"), other("2"))
        assertTrue(m.preselected.isEmpty())
        assertEquals("nothing is promised", 0L, CloudState().withMatches(listOf(m)).freeable)
        // One copy says what it is: then the others are the same.
        assertEquals(1, only(other("1"), f("2")).preselected.size)
    }

    @Test fun oneCopyAlwaysStays() {
        val m = only(f("1"), f("2"), f("3"))
        assertEquals(2, m.preselected.size)
        assertFalse(m.keeper in m.preselected)
    }

    @Test fun keepsOriginalNameOverCopies() {
        val m = only(f("1", "Copy of plan.pdf", created = 1), f("2", "plan.pdf", created = 9))
        assertEquals("cloud:x:2", m.keeper)
        assertEquals("Keeps the original name", m.reason)
    }

    @Test fun keepsTheFiledOneThenTheOldest() {
        assertEquals("cloud:x:2", only(f("1", created = 1), f("2", folder = "My Drive/Tax", created = 9)).keeper)
        assertEquals("cloud:x:2", only(f("1", created = 5), f("2", created = 3)).keeper)
    }

    @Test fun sharedFilesStayAndAreNeverPicked() {
        val m = only(f("1", created = 1), f("2", "Copy of a.pdf", shared = true, created = 9), f("3", shared = true, created = 8))
        assertEquals("cloud:x:3", m.keeper)
        assertEquals(setOf("cloud:x:1"), m.preselected)
    }

    @Test fun syncedFilesAreNeverPicked_andDontReplaceACopyInTheCloud() {
        val all = only(f("1", synced = true), f("2", synced = true))
        assertTrue(all.preselected.isEmpty())
        // One in My Drive, one on a computer: neither is the user's spare copy.
        val mixed = only(f("1", synced = true, created = 1), f("2", created = 9))
        assertEquals("cloud:x:2", mixed.keeper)
        assertTrue(mixed.preselected.isEmpty())
        // Real copies in My Drive still go, down to one there.
        val more = only(f("1", synced = true, shared = true), f("2", created = 2), f("3", created = 3))
        assertEquals("cloud:x:2", more.keeper)
        assertEquals(setOf("cloud:x:3"), more.preselected)
    }

    private fun picked(vararg files: CloudFile) = CloudMatcher.duplicates(files.toList()).flatMap { it.preselected }

    @Test fun codeProjectsKeepEveryCopy() {
        val app = "My Drive/Work/App"
        // A project file marks its folder and everything in it.
        assertEquals(emptyList<String>(), picked(
            f("p", "App.sln", app, hash = "sln"),
            f("1", "Json.dll", "$app/Lib/bin/Debug"), f("2", "Json.dll", "$app/UI/bin/Debug"), f("3", "Json.dll", "$app/packages/Json/lib")
        ))
        // So do the folders tools make, also when no project file is there.
        assertEquals(emptyList<String>(), picked(f("1", "a.js", "$app/node_modules/x"), f("2", "a.js", "$app/node_modules/y")))
        assertEquals(emptyList<String>(), picked(f("1", "a.dll", "$app/bin/Release"), f("2", "a.dll", "$app/out")))
        // The spare copies elsewhere still go, down to one there.
        assertEquals(listOf("cloud:x:3"), picked(
            f("p", "package.json", app, hash = "p"),
            f("1", "logo.png", "$app/img", created = 1), f("2", "logo.png", "My Drive/Pictures", created = 2), f("3", "logo.png", "My Drive/Pictures", created = 3)
        ))
    }

    @Test fun librariesStayNextToTheProgramThatNeedsThem() {
        assertEquals(emptyList<String>(), picked(f("1", "IMDb.dll", "My Drive/Movie Viewer"), f("2", "IMDb.dll", "My Drive/Movie Viewer/MovieViewer/Exe")))
        // An installer kept twice is an ordinary copy.
        assertEquals(1, picked(f("1", "setup.exe", "My Drive/A"), f("2", "setup.exe", "My Drive/B")).size)
    }

    @Test fun ordinaryFoldersAreNoProjects() {
        assertEquals(1, picked(f("1", folder = "My Drive/Work/App"), f("2", folder = "My Drive/Work/App")).size)
        // Next to a project, or only named a bit like one.
        assertEquals(1, picked(f("p", "App.sln", "My Drive/Work/App", hash = "s"), f("1", folder = "My Drive/Work/Apples"), f("2", folder = "My Drive/Work")).size)
        assertEquals(1, picked(f("1", folder = "My Drive/bin"), f("2", folder = "My Drive/Debug")).size)
        // A stray project file at the top must not switch off the whole Drive.
        assertEquals(1, picked(f("p", "package.json", "My Drive", hash = "p"), f("1", folder = "My Drive/Trips"), f("2", folder = "My Drive/Trips")).size)
    }

    @Test fun groupsWithSomethingToCleanComeFirst() {
        val groups = CloudMatcher.duplicates(listOf(
            f("1", hash = "big", size = 900, synced = true), f("2", hash = "big", size = 900, synced = true), f("3"), f("4")
        ))
        assertEquals(listOf(100L, 900L), groups.map { it.group.size })
    }

    @Test fun copyNames() {
        listOf("Copy of a.pdf", "copy 2 of a.pdf", "a - Copy.pdf", "a (1).pdf", "a copy.jpg", "a - Copy (2).pdf").forEach {
            assertTrue(it, CloudMatcher.looksCopied(it))
        }
        listOf("a.pdf", "copyright.pdf", "Photocopy.pdf", "a (final).pdf", "IMG_2024.jpg").forEach {
            assertFalse(it, CloudMatcher.looksCopied(it))
        }
    }

    @Test fun phoneFilesAreOnlyReadWhenTheSizeMatches() {
        val big = CloudMatcher.PHONE_FLOOR + 1
        fun phone(size: Long) = MediaFile("/p/$size", "p", size, FileKind.IMAGE, 0, "")
        val found = CloudMatcher.phoneCandidates(listOf(phone(big), phone(big + 1), phone(10)), listOf(f("1", size = big), f("2", size = 10)))
        assertEquals(listOf(big), found.map { it.size })
    }
}
