package com.vibe.stashdrop.features.floatingdock

/** Geometry for the shelf's reveal. No layout is remeasured while the transform animates. */
internal data class ShelfRevealFrame(
    val alpha: Float,
    val scale: Float,
    val translationXDp: Float,
    val translationYDp: Float,
    val pivotX: Float,
    val pivotY: Float
)

internal fun shelfRevealFrame(progress: Float, compact: Boolean, fromLeft: Boolean): ShelfRevealFrame {
    // Springs can overshoot. Never render an invalid alpha or move across the anchor.
    val fraction = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 1f
    val remaining = 1f - fraction
    return ShelfRevealFrame(
        alpha = fraction,
        scale = 1f - .045f * remaining,
        translationXDp = if (compact) remaining * (if (fromLeft) -24f else 24f) else 0f,
        translationYDp = if (compact) 0f else remaining * 28f,
        pivotX = if (compact) { if (fromLeft) 0f else 1f } else .5f,
        pivotY = if (compact) .33f else 1f
    )
}
