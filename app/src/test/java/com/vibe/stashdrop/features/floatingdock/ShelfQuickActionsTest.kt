package com.vibe.stashdrop.features.floatingdock

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.vibe.stashdrop.features.stashshelf.*
import com.vibe.stashdrop.ui.theme.StashDropTheme
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35])
class ShelfQuickActionsTest {
    @get:Rule val compose=createComposeRule()
    private val context=ApplicationProvider.getApplicationContext<android.content.Context>()
    private val db=Room.inMemoryDatabaseBuilder(context,StashDatabase::class.java).build()
    private val repository=StashRepository(context,db.stash())
    private val samples=listOf(
        StashItemEntity("first","A useful note",null,"text/plain","Ideas",1L),
        StashItemEntity("second","https://example.com",null,"text/plain","Reading",2L)
    )
    @After fun closeDatabase() { db.close() }

    @Test fun pinChangesOnlyOnExplicitTapAndPreviewBackLeavesSelection() {
        var changes=emptyList<Boolean>()
        var back: (() -> Boolean)?=null
        var deleted=emptyList<String>()
        var shared=emptyList<String>()
        compose.setContent {
            StashDropTheme {
                var pinned by remember { mutableStateOf(false) }
                Box(Modifier.size(296.dp,420.dp)) {
                    IosFanOutStashSheet(samples,repository,{}, {},
                        {items,_->shared=items.map {it.id}}, {deleted+=it.id}, {_,_->},compact=true,
                        pinned=pinned,onPinnedChange={pinned=it;changes+=it},onBackActionChanged={back=it})
                }
            }
        }
        compose.onNodeWithContentDescription("Pin shelf").performClick()
        compose.onNodeWithContentDescription("Unpin shelf").assertExists()
        assertEquals(listOf(true),changes)
        compose.onNodeWithText("A useful note").performClick()
        // Menu is a local panel; selection remains in the composition while preview is open.
        compose.onAllNodesWithContentDescription("More item actions").onFirst().performClick()
        compose.onNodeWithText("Preview").performClick()
        compose.onNodeWithContentDescription("Close preview").assertExists()
        compose.onNodeWithText("Saved note").assertExists()
        compose.onNodeWithText("A useful note").assertExists()
        compose.runOnIdle { assertTrue(requireNotNull(back).invoke()) }
        compose.onNodeWithContentDescription("Close preview").assertDoesNotExist()
        compose.onNodeWithContentDescription("Selected").assertExists()
        assertTrue(deleted.isEmpty())
        assertTrue(shared.isEmpty())
        compose.onNodeWithContentDescription("Unpin shelf").performClick()
        compose.onNodeWithContentDescription("Pin shelf").assertExists()
        assertEquals(listOf(true,false),changes)
        compose.runOnIdle { assertFalse(requireNotNull(back).invoke()) }
    }

    @Test fun dragFromUnselectedCardDoesNotMoveUnrelatedSelection() {
        assertEquals(listOf("second"),shelfDragSelection(samples[1],samples,setOf("first")).map {it.id})
        assertEquals(listOf("first","second"),shelfDragSelection(samples[0],samples,setOf("first","second")).map {it.id})
    }
}
