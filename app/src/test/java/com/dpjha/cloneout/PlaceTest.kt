package com.dpjha.cloneout

import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.data.SimilarGroup
import com.dpjha.cloneout.data.SimilarPhoto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceTest {
    private fun file(path: String, modified: Long = 1L) = MediaFile(path, path, 10, FileKind.IMAGE, modified, "")
    private fun group(vararg paths: String) = SimilarGroup(paths.map { SimilarPhoto(file(it), 10, 10) }, "")
    private fun UiState.shown() = similarGroups.map { g -> g.files.map { it.path } }

    @Test fun groupsFoundLaterFollow_andTheOnesOnScreenStayPut() {
        val s = UiState().withSimilar(listOf(group("b1", "b2"))).withSimilar(listOf(group("a1", "a2"), group("b1", "b2", "b3")))
        assertEquals(listOf(listOf("b1", "b2", "b3"), listOf("a1", "a2")), s.shown())
        assertEquals(setOf("a2", "b2", "b3"), s.similarSelected)
    }

    @Test fun aChoiceMadeWhileCheckingStays() {
        val s = UiState().withSimilar(listOf(group("a1", "a2")))
            .copy(similarSelected = setOf("a1"), similarTouched = setOf("a1", "a2"))
            .withSimilar(listOf(group("a3", "a1", "a2")))
        assertEquals(setOf("a1"), s.similarSelected)
    }

    @Test fun groupsThatGrowTogetherNeverLoseEveryPhoto() {
        val s = UiState(similarSelected = setOf("a1", "b1"), similarTouched = setOf("a1", "b1")).withSimilar(listOf(group("a1", "b1")))
        assertEquals(setOf("b1"), s.similarSelected)
    }

    @Test fun guardedPhotosAreNotPicked() {
        assertEquals(setOf("a3"), UiState(similarGuarded = setOf("a2")).withSimilar(listOf(group("a1", "a2", "a3"))).similarSelected)
    }

    @Test fun cleaningTheKeptCopyFromAnotherTabKeepsTheNext() {
        val groups = listOf(listOf("a1", "a2", "a3"), listOf("b1", "b2"))
        assertEquals(setOf("a3", "b2"), keepingOne(groups, setOf("a2", "a3", "b2"), setOf("a1")))
        assertEquals("as usual", setOf("b2"), keepingOne(groups, setOf("a2", "a3", "b2"), setOf("a2", "a3")))
        assertEquals("every copy picked by hand stays picked", setOf("a1", "a2"), keepingOne(groups, setOf("a1", "a2", "a3"), setOf("a3")))
    }

    @Test fun oldOrSent() {
        val now = 1_700_000_000_000L
        assertTrue(isOldOrSent(file("/x/WhatsApp Images/a.jpg", now - 91 * 86_400_000L), now))
        assertFalse(isOldOrSent(file("/x/WhatsApp Images/a.jpg", now - 86_400_000L), now))
        assertTrue(isOldOrSent(file("/x/WhatsApp Images/Sent/a.jpg", now), now))
        assertFalse("an unknown date isn't old", isOldOrSent(file("/x/a.jpg", 0), now))
    }

    @Test fun everyListIsATabOfItsStorage() {
        for (p in Place.entries) for (t in p.types) t.tool?.let { assertEquals(t, it.type) }
        assertFalse(CleanType.OLD_SENT in Place.DEVICE.types)
        assertFalse(CleanType.SCREENSHOTS in Place.WHATSAPP.types)
    }
}
