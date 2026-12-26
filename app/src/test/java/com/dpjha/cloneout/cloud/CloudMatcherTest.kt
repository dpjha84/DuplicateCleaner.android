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
        shared: Boolean = false, created: Long = 1
    ) = CloudFile(
        MediaFile("cloud:x:$id", name, size, FileKind.DOCUMENT, created, folder, RemoteFile("x", id, null, null)), hash, shared, created
    )

    private fun only(vararg files: CloudFile) = CloudMatcher.duplicates(files.toList()).single()

    @Test fun sameContentIsAGroup_differentOrUnknownContentIsNot() {
        assertEquals(2, only(f("1"), f("2"), f("3", hash = "other")).group.files.size)
        assertTrue(CloudMatcher.duplicates(listOf(f("1", hash = null), f("2", hash = null))).isEmpty())
        assertTrue(CloudMatcher.duplicates(listOf(f("1", size = 1), f("2", size = 2))).isEmpty())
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
