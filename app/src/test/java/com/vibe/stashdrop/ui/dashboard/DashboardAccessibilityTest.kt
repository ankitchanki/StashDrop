package com.vibe.stashdrop.ui.dashboard

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import com.vibe.stashdrop.core.shizuku.ShizukuConnectionManager
import com.vibe.stashdrop.features.stashshelf.StashItemEntity
import com.vibe.stashdrop.features.stashshelf.StashSettings
import com.vibe.stashdrop.ui.theme.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="w320dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DashboardAccessibilityTest {
    @get:Rule val compose=createComposeRule()
    private val samples=listOf(StashItemEntity("demo","Sample note",null,"text/plain","Inbox",1L))

    private fun largeText(tab: Int,actions: DashboardActions) {
        compose.setContent {
            val density=LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density,2f)) {
                StashDropTheme {
                    DashboardScreen(samples,StashSettings(),ShizukuConnectionManager.State(),false,
                        SetupState(overlay=true),"","Auto-stash is off",actions,initialTab=tab)
                }
            }
        }
    }

    @Test fun narrowLargeTextHomeStillReachesPrimaryShelfAndSearchActions() {
        var toggled=false
        var searched=false
        largeText(0,DashboardActions(toggleDock={toggled=true},search={searched=true}))
        compose.onNodeWithText("Try it now").performScrollTo().assertIsDisplayed().performClick()
        assertTrue(searched)
        compose.onNodeWithText("Edge shelf").performScrollTo().assertIsDisplayed().performClick()
        assertTrue(toggled)
    }

    @Test fun selectionIsAnnouncedAndShareRemainsReachableAtTwoHundredPercent() {
        var shared=emptyList<String>()
        largeText(1,DashboardActions(share={items,_->shared=items.map { it.id }}))
        compose.onNodeWithText("Sample note").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("Sample note").assertIsSelected()
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        compose.onNodeWithContentDescription("Share selected").assertIsDisplayed().performClick()
        assertEquals(listOf("demo"),shared)
    }

    @Test fun tintTextMeetsNormalTextContrastForEveryAccent() {
        AccentChoices.forEach { (name,accent) ->
            val container=lerp(Color.White,accent,.1f)
            assertTrue("$name white-on-accent",textContrast(Color.White,accent)>=4.5f)
            assertTrue("$name readable accent on tint",textContrast(readableAccent(accent,container),container)>=4.5f)
        }
    }
}
