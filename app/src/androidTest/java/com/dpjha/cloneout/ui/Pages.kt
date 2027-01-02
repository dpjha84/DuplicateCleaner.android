package com.dpjha.cloneout.ui

import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.dpjha.cloneout.CleanType

/** Waits for [text] on the page, also below the fold: a small phone shows little of it. */
fun ComposeTestRule.waitOnPage(text: String, part: Boolean = false, ms: Long = 10_000) = waitUntil(ms) {
    runCatching { onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(text, substring = part)) }.isSuccess
}

/** Taps the card of [type] once a storage has been looked through. */
fun ComposeTestRule.openCard(type: CleanType, ms: Long = 20_000) {
    waitOnPage(type.label, ms = ms)
    onAllNodesWithText(type.label).onFirst().performClick()
    waitForIdle()
}
