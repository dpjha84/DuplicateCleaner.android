package com.dpjha.cloneout.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.dpjha.cloneout.data.ThemeMode
import com.dpjha.cloneout.ui.theme.AppTheme
import com.dpjha.cloneout.ui.theme.card
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Cards can be told apart from the page in every theme. */
class CardContrastTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun cardsStandOut() {
        val theme = mutableStateOf(ThemeMode.LIGHT to false)
        lateinit var colors: ColorScheme
        rule.setContent { AppTheme(theme.value.first, theme.value.second) { colors = MaterialTheme.colorScheme } }
        for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) for (dynamic in listOf(false, true)) {
            rule.runOnIdle { theme.value = mode to dynamic }
            rule.runOnIdle {
                val a = colors.card.luminance() + 0.05f
                val b = colors.background.luminance() + 0.05f
                val ratio = maxOf(a, b) / minOf(a, b)
                println("$mode dynamic=$dynamic $ratio")
                assertTrue("$mode dynamic=$dynamic: $ratio", ratio >= 1.12f)
            }
        }
    }
}
