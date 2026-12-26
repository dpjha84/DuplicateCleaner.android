package com.dpjha.cloneout

import org.junit.Assert.assertEquals
import org.junit.Test

class BulkChoiceTest {
    private val picks = setOf("a2", "b2")

    @Test
    fun oneTapSelectsThePicks_theNextClears() {
        assertEquals(picks, allOrNone(emptySet(), picks))
        assertEquals(picks, allOrNone(setOf("a2"), picks))
        assertEquals(emptySet<String>(), allOrNone(picks, picks))
    }

    @Test
    fun selectingAllNeverAddsUpToEveryCopy() {
        // The user swapped which copy of "a" stays.
        assertEquals(picks, allOrNone(setOf("a1", "b2"), picks))
    }

    @Test
    fun picksMadeByHandCanBeClearedWhenTheAppPickedNothing() {
        assertEquals(emptySet<String>(), allOrNone(setOf("s1"), emptySet()))
    }
}
