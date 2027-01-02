package com.dpjha.cloneout

import com.dpjha.cloneout.cloud.binWord
import com.dpjha.cloneout.data.DuplicateScanner
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.data.USUAL_KINDS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The order of the lists, what counts as old, what a usual scan looks at, and what Drive calls its trash. */
class ListOrderTest {
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L
    private fun file(name: String, size: Long, at: Long) = MediaFile("/$name", name, size, FileKind.VIDEO, at, "")
    private val files = listOf(file("a", 5, now - 400 * day), file("b", 9, now - 10 * day), file("c", 7, now - 800 * day), file("none", 1, 0))
    private fun names(l: List<MediaFile>) = l.map { it.name }

    @Test fun orders() {
        assertEquals(listOf("b", "c", "a", "none"), names(files.inOrder(FileOrder.BIGGEST)))
        assertEquals("a file without a date is not the oldest", listOf("c", "a", "b", "none"), names(files.inOrder(FileOrder.OLDEST)))
        assertEquals(listOf("b", "a", "c", "none"), names(files.inOrder(FileOrder.NEWEST)))
    }

    @Test fun tickedFirst_oldestOnTopInBothParts() {
        assertEquals(listOf("c", "a", "b", "none"), names(files.inOrder(FileOrder.TICKED, setOf("/a", "/c"))))
        assertEquals(listOf("b", "none", "c", "a"), names(files.inOrder(FileOrder.TICKED, setOf("/b", "/none"))))
        assertEquals(FileOrder.TICKED, CleanType.LARGE.usualOrder)
        assertFalse("all of them are ticked", FileOrder.TICKED in CleanType.SCREENSHOTS.orders)
    }

    @Test fun oldDependsOnTheList() {
        assertEquals("large files: a year", listOf("a", "c"), names(CleanType.LARGE.oldOnes(files, now)))
        assertEquals(90, CleanType.OLD_SENT.oldDays)
    }

    @Test fun usualScan() {
        assertFalse(DuplicateScanner.wanted(FileKind.OTHER, "level.dat", USUAL_KINDS))
        assertTrue("WhatsApp saves documents like this", DuplicateScanner.wanted(FileKind.OTHER, "DOC-20240101-WA0000.", USUAL_KINDS))
        assertFalse(DuplicateScanner.wanted(FileKind.OTHER, "DOC-20240101-WA0000.", setOf(FileKind.IMAGE)))
    }

    @Test fun driveWord() {
        assertEquals(listOf("trash", "bin", "bin", "trash"), listOf("US", "IN", "GB", "").map { binWord(it) })
    }
}
