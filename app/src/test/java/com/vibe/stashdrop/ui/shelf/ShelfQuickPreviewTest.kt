package com.vibe.stashdrop.ui.shelf

import com.vibe.stashdrop.features.stashshelf.StashItemEntity
import org.junit.Assert.*
import org.junit.Test

class ShelfQuickPreviewTest {
    @Test fun httpLinkIsOpenedOnlyFromExplicitSingleValidWebAddress() {
        assertEquals("https://example.com/page(q)?a=1",previewWebUrl("Read (https://example.com/page(q)?a=1)."))
        assertEquals("http://example.com/test",previewWebUrl("http://example.com/test"))
        assertNull(previewWebUrl("file:///data/private.txt"))
        assertNull(previewWebUrl("javascript:alert(1)"))
        assertNull(previewWebUrl("https:///missing-host"))
        assertNull(previewWebUrl("https://user:password@example.com/"))
        assertNull(previewWebUrl("https://example.com https://example.org"))
        assertNull(previewWebUrl(null))
    }

    @Test fun previewIsBoundedWithoutChangingOriginalText() {
        val text="x".repeat(100_000)
        assertEquals(4000, previewText(text).length)
        assertEquals(100_000,text.length)
        assertEquals("",previewText(null))
    }

    @Test fun previewLabelsNeverExposeGeneratedAttachmentName() {
        assertEquals("Saved file",previewKind(StashItemEntity("1",null,"private-generated-id.pdf","application/pdf")))
        assertEquals("Saved code",previewKind(StashItemEntity("2","123456",null,"text/plain")))
        assertEquals("Saved note",previewKind(StashItemEntity("3","A useful note",null,"text/plain")))
        assertEquals("Saved link",previewKind(StashItemEntity("4","https://example.com",null,"text/plain")))
    }
}
