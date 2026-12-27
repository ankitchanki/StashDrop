package com.vibe.stashdrop.features.clipboard

import android.content.ClipData

/** Honor the producing app's optional sensitivity hint before reading the payload. */
internal object ClipboardPrivacy {
    private const val SENSITIVE = "android.content.extra.IS_SENSITIVE"
    private const val MAX_TEXT = 100_000
    fun autoStashText(clip: ClipData?): String? {
        if (clip == null || clip.itemCount == 0) return null
        return runCatching {
            if (clip.description.extras?.getBoolean(SENSITIVE, false) == true) null
            else clip.getItemAt(0).text?.take(MAX_TEXT)?.toString()?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }
}
