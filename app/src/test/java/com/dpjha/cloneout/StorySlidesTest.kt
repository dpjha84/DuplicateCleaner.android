package com.dpjha.cloneout

import com.dpjha.cloneout.ui.storySlides
import org.junit.Assert.assertEquals
import org.junit.Test

class StorySlidesTest {
    @Test
    fun anotherProviderAddsItsNameNotASlide() {
        fun cloudText(vararg names: String) = storySlides(names.toList()).single { it.id == "cloud" }.text
        assertEquals("Finds extra copies in Google Drive.", cloudText("Google Drive"))
        assertEquals("Finds extra copies in Google Drive and Dropbox.", cloudText("Google Drive", "Dropbox"))
        assertEquals("Finds extra copies in Google Drive, Dropbox and OneDrive.", cloudText("Google Drive", "Dropbox", "OneDrive"))
        assertEquals(4, storySlides(listOf("Google Drive", "Dropbox", "OneDrive")).size)
    }

    @Test
    fun withoutCloudTheStoryLeavesItOut() {
        assertEquals(listOf("photos", "whatsapp", "control"), storySlides(emptyList()).map { it.id })
    }
}
