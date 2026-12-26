package com.dpjha.cloneout.cloud

import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.data.RemoteFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** What was chosen while a scan was still running, when more of the files are known. */
class ScanPreviewTest {
    private fun file(id: String, created: Long) =
        CloudFile(MediaFile(id, "$id.pdf", 1000, FileKind.DOCUMENT, created, "My Drive/x", RemoteFile("t", id, null, null)), "h")

    private val a = file("a", 1)
    private val b = file("b", 2)
    private val c = file("c", 3)
    private val older = file("older", 0)
    private fun CloudState.seeing(vararg f: CloudFile) = withMatches(CloudMatcher.duplicates(f.toList()))
    private val start = CloudState(phase = CloudPhase.SCANNING).seeing(a, b)

    @Test fun untouchedGroupsFollowTheScan() {
        assertEquals(setOf("b"), start.selected)
        assertEquals("a better one to keep turned up", setOf("a", "b", "c"), start.seeing(a, b, c, older).selected)
    }

    @Test fun keepAllStays_alsoForCopiesFoundLater() {
        val kept = start.copy(selected = emptySet(), touched = setOf("a", "b"))
        assertEquals(emptySet<String>(), kept.seeing(a, b, c).selected)
    }

    @Test fun swappedChoiceStays() {
        val swapped = start.copy(selected = setOf("a"), touched = setOf("a", "b"))
        assertEquals(setOf("a"), swapped.seeing(older, a, b).selected)
    }

    @Test fun theKeptCopyVanishing_neverLeavesEveryCopyTicked() {
        val chosen = start.seeing(a, b, c).let { it.copy(selected = setOf("b", "c"), touched = setOf("b")) }
        assertEquals(setOf("c"), chosen.seeing(b, c).selected)
    }

    @Test fun cleaningWaitsForTheWholeScan() {
        assertFalse(start.canClean)
    }
}
