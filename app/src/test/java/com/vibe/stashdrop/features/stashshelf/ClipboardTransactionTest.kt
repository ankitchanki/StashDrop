package com.vibe.stashdrop.features.stashshelf

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class ClipboardTransactionTest {
    @Test fun simultaneousNormalizedCopiesStoreOnlyOneItem() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, StashDatabase::class.java).build()
        try {
            val repo = StashRepository(context, db.stash())
            coroutineScope { repeat(12) { launch(Dispatchers.IO) { repo.addText("https://a.com/?utm_source=$it", true) } } }
            assertEquals(1, repo.items.first().size)
            repo.addText("https://a.com/", false)
            assertEquals(2, repo.items.first().size)
        } finally { db.close() }
    }
    @Test fun failedInsertDoesNotPoisonClipboardHistory() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, StashDatabase::class.java).build()
        try {
            val dao = db.stash()
            val item = StashItemEntity("duplicate", "note", null, "text/plain")
            dao.insert(item)
            assertTrue(runCatching { dao.insertFromClipboard(item, "digest") }.isFailure)
            assertEquals(0, dao.seen("digest"))
        } finally { db.close() }
    }
}
