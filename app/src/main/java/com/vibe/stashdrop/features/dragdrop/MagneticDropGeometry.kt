package com.vibe.stashdrop.features.dragdrop

import kotlin.math.abs
import kotlin.math.hypot

internal data class DropBounds(val left: Float,val top: Float,val right: Float,val bottom: Float) {
    val centerX get()=(left+right)/2
    val centerY get()=(top+bottom)/2
    fun contains(x: Float,y: Float,margin: Float=0f)=
        x>=left-margin && x<=right+margin && y>=top-margin && y<=bottom+margin
}

/** Sticky selection across a tiny boundary; never attracts from outside the target strip. */
internal fun magneticTarget(bounds: List<DropBounds>,x: Float,y: Float,current: Int?,hysteresis: Float): Int? {
    if (!x.isFinite() || !y.isFinite()) return null
    val nearest=bounds.indices.filter { bounds[it].contains(x,y) }
        .minByOrNull { hypot(x-bounds[it].centerX,y-bounds[it].centerY) }
    val previous=current?.takeIf { it in bounds.indices } ?: return nearest
    val old=bounds[previous]
    if(nearest==null || nearest==previous) return nearest
    return if(old.contains(x,y,hysteresis) &&
        abs(x-old.centerX)<=abs(x-bounds[nearest].centerX)+2*hysteresis) previous else nearest
}

/** A small approach response, not control of Android's external drag shadow. */
internal fun targetAttraction(delta: Float,density: Float): Float =
    (delta*.12f).coerceIn(-4*density,4*density)
