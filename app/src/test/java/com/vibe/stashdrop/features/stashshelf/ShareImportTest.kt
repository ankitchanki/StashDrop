package com.vibe.stashdrop.features.stashshelf

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35])
class ShareImportTest {
    private val pkg = "com.vibe.stashdrop"
    private fun uri(path: String) = Uri.parse("content://source.example/$path")

    @Test fun rejectsLocalFileAndOwnProviderUris() {
        assertFalse(isExternalShareUri(Uri.parse("file:///data/user/0/$pkg/databases/stashdrop.db"), pkg))
        assertFalse(isExternalShareUri(Uri.parse("content://$pkg.files/stash/private"), pkg))
        assertFalse(isExternalShareUri(Uri.parse("content://10@$pkg.files/stash/private"), pkg))
        assertFalse(isExternalShareUri(Uri.parse("content://$pkg.shizuku/anything"), pkg))
        assertFalse(isExternalShareUri(Uri.parse("https://example.com/file"), pkg))
        assertTrue(isExternalShareUri(uri("file"), pkg))
    }

    @Test fun acceptsClipDataOnlyAndDeduplicatesExtraStreams() {
        val a = uri("a")
        val b = uri("b")
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(
            Intent.EXTRA_STREAM, arrayListOf(a))
        intent.clipData = ClipData.newRawUri("a", a).apply { addItem(ClipData.Item(b)) }
        assertEquals(listOf(a, b), readSharePayload(intent, pkg).uris)
        val clipOnly = Intent(Intent.ACTION_SEND).apply { clipData = ClipData.newRawUri("b", b) }
        assertEquals(listOf(b), readSharePayload(clipOnly, pkg).uris)
    }

    @Test fun capsUploadsAndReportsRejectedUris() {
        val stream = ArrayList((1..31).map { uri(it.toString()) } + Uri.parse("file:///private"))
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, stream)
        val payload = readSharePayload(intent, pkg)
        assertEquals(MAX_SHARE_ATTACHMENTS, payload.uris.size)
        assertEquals(2, payload.skipped)
        assertEquals(mapOf(ShareSkipReason.UNSUPPORTED to 1, ShareSkipReason.BATCH_LIMIT to 1), payload.skipReasons)
    }

    @Test fun wrongActionCannotImportPayload() {
        val intent = Intent(Intent.ACTION_VIEW).putExtra(Intent.EXTRA_TEXT, "unexpected")
        assertEquals(SharePayload(null, emptyList()), readSharePayload(intent, pkg))
    }

    @Test fun partialFailureDoesNotAbortOtherFiles() = runBlocking {
        val a = uri("a")
        val b = uri("b")
        val imported = mutableListOf<Uri>()
        val result = importShare(SharePayload("note", listOf(a, b), 1),
            saveText = { assertEquals("note", it) },
            saveUri = { if (it == a) throw IllegalStateException("unreadable") else imported += it })
        assertEquals(listOf(b), imported)
        assertEquals(2, result.saved)
        assertEquals(2, result.skipped)
        assertTrue(result.message().contains("2 not saved"))
        assertTrue(result.details().contains("2: could not read or save"))
    }

    @Test fun partialReceiptReportsSafeReasonsWithoutProviderDetails() = runBlocking {
        val denied = uri("private-provider-path")
        val oversized = uri("huge")
        val good = uri("good")
        val result = importShare(SharePayload(null, listOf(denied, oversized, good)),
            saveText = {}, saveUri = {
                when (it) {
                    denied -> throw SecurityException("Sensitive URI path")
                    oversized -> throw ShareImportException(ShareSkipReason.TOO_LARGE)
                    else -> Unit
                }
            })
        assertEquals(1, result.saved)
        assertEquals(2, result.skipped)
        assertTrue(result.details().contains("1: access denied"))
        assertTrue(result.details().contains("1: over 50 MB"))
        assertFalse(result.details().contains("Sensitive URI"))
    }

    @Test fun cancellationIsNotTreatedAsFailedFile() = runBlocking {
        var escaped = false
        try {
            importShare(SharePayload(null, listOf(uri("a"), uri("b"))),
                saveText = {}, saveUri = { throw CancellationException("closed") })
        } catch (_: CancellationException) { escaped = true }
        assertTrue(escaped)
    }

    @Test fun emptyShareDoesNotClaimSuccess() = runBlocking {
        val result = importShare(SharePayload(null, emptyList()), saveText = {}, saveUri = {})
        assertEquals("Nothing to save", result.message())
    }
}
