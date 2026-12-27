package com.vibe.stashdrop.features.clipboard

import android.content.ClipData
import android.net.Uri
import android.os.PersistableBundle
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28,35])
class ClipboardPrivacyTest {
    private fun clip(text: String, sensitive: Boolean? = null) = ClipData.newPlainText("label", text).apply {
        if (sensitive != null) description.extras = PersistableBundle().apply {
            putBoolean("android.content.extra.IS_SENSITIVE", sensitive)
        }
    }
    @Test fun markedSensitiveTextIsNeverReturned() {
        assertNull(ClipboardPrivacy.autoStashText(clip("private text", true)))
    }
    @Test fun ordinaryAndExplicitlyUnmarkedTextCanBeSaved() {
        assertEquals("ordinary note", ClipboardPrivacy.autoStashText(clip("ordinary note")))
        assertEquals("ordinary note", ClipboardPrivacy.autoStashText(clip("ordinary note", false)))
    }
    @Test fun emptyOrNonTextClipsAreIgnored() {
        assertNull(ClipboardPrivacy.autoStashText(null))
        assertNull(ClipboardPrivacy.autoStashText(clip("   ")))
        assertNull(ClipboardPrivacy.autoStashText(ClipData.newRawUri("file", Uri.parse("content://external/item"))))
    }
    @Test fun boundsUnmarkedPayloadBeforePassingToRepository() {
        assertEquals(100_000, ClipboardPrivacy.autoStashText(clip("x".repeat(120_000)))?.length)
    }
}
