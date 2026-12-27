package com.vibe.stashdrop.features.stashshelf

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CancellationException

internal const val MAX_SHARE_ATTACHMENTS = 30

/** Share targets are exported: don't let a sender read a private path using our process identity. */
internal fun isExternalShareUri(uri: Uri, packageName: String): Boolean {
    val authority = uri.authority?.substringAfterLast('@')?.takeIf { it.isNotBlank() } ?: return false
    return uri.scheme == "content" &&
        !authority.equals("$packageName.files", ignoreCase = true) &&
        !authority.equals("$packageName.shizuku", ignoreCase = true)
}

internal enum class ShareSkipReason(val label: String) {
    UNSUPPORTED("unsupported attachment"),
    BATCH_LIMIT("30-attachment limit"),
    TOO_LARGE("over 50 MB"),
    ACCESS_DENIED("access denied"),
    READ_OR_SAVE_FAILED("could not read or save")
}

internal class ShareImportException(val reason: ShareSkipReason) : IllegalArgumentException(reason.label)

internal data class SharePayload(
    val text: String?, val uris: List<Uri>, val skipped: Int = 0,
    val skipReasons: Map<ShareSkipReason, Int> = emptyMap()
)

/** Some Android senders attach granted content via ClipData instead of EXTRA_STREAM. */
internal fun readSharePayload(intent: Intent, packageName: String): SharePayload {
    if (intent.action != Intent.ACTION_SEND && intent.action != Intent.ACTION_SEND_MULTIPLE) {
        return SharePayload(null, emptyList())
    }
    val textExtra = runCatching { intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() }
        .getOrNull()?.takeIf { it.isNotBlank() }
    val streams = runCatching {
        if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                .orEmpty().filterIsInstance<Uri>()
        } else {
            listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        }
    }.getOrDefault(emptyList())
    val clip = runCatching { intent.clipData }.getOrNull()
    val clipItems = if (clip == null) emptyList() else (0 until clip.itemCount).map { clip.getItemAt(it) }
    val text = textExtra ?: clipItems.firstNotNullOfOrNull { item ->
        item.text?.toString()?.takeIf { item.uri == null && it.isNotBlank() }
    }
    val all = (streams + clipItems.mapNotNull { it.uri }).distinct()
    val allowed = all.filter { isExternalShareUri(it, packageName) }
    val accepted = allowed.take(MAX_SHARE_ATTACHMENTS)
    val reasons = buildMap {
        if (all.size > allowed.size) put(ShareSkipReason.UNSUPPORTED, all.size - allowed.size)
        if (allowed.size > accepted.size) put(ShareSkipReason.BATCH_LIMIT, allowed.size - accepted.size)
    }
    return SharePayload(text, accepted, all.size - accepted.size, reasons)
}

internal data class ShareImportResult(
    val saved: Int, val skipped: Int, val skipReasons: Map<ShareSkipReason, Int> = emptyMap()
) {
    fun message(): String = when {
        saved == 0 && skipped == 0 -> "Nothing to save"
        saved == 0 -> "Nothing saved; $skipped not saved"
        skipped == 0 -> "Saved $saved ${if(saved == 1) "item" else "items"} to your shelf"
        else -> "Saved $saved; $skipped not saved"
    }
    fun details(): String {
        val reasons = skipReasons.toMutableMap()
        val unknown = skipped - reasons.values.sum()
        if (unknown > 0) reasons[ShareSkipReason.READ_OR_SAVE_FAILED] =
            (reasons[ShareSkipReason.READ_OR_SAVE_FAILED] ?: 0) + unknown
        return reasons.entries.joinToString("\n") { (reason, count) -> "• $count: ${reason.label}" }
    }
}

/** One unreadable or rejected attachment must not stop the rest of a multi-share. */
internal suspend fun importShare(
    payload: SharePayload,
    saveText: suspend (String) -> Unit,
    saveUri: suspend (Uri) -> Unit
): ShareImportResult {
    var saved = 0
    var skipped = payload.skipped
    val reasons = payload.skipReasons.toMutableMap()
    suspend fun attempt(block: suspend () -> Unit) {
        try {
            block()
            saved++
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            skipped++
            val reason = when(e) {
                is ShareImportException -> e.reason
                is SecurityException -> ShareSkipReason.ACCESS_DENIED
                else -> ShareSkipReason.READ_OR_SAVE_FAILED
            }
            reasons[reason] = (reasons[reason] ?: 0) + 1
        }
    }
    payload.text?.let { text -> attempt { saveText(text) } }
    payload.uris.forEach { uri -> attempt { saveUri(uri) } }
    return ShareImportResult(saved, skipped, reasons)
}
