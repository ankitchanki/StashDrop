package com.vibe.stashdrop.features.floatingdock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfRevealMotionTest {
    @Test fun compactShelfEmergesFromCorrectEdge() {
        val left=shelfRevealFrame(0f,compact=true,fromLeft=true)
        val right=shelfRevealFrame(0f,compact=true,fromLeft=false)
        assertEquals(-24f,left.translationXDp,0f)
        assertEquals(24f,right.translationXDp,0f)
        assertEquals(0f,left.pivotX,0f)
        assertEquals(1f,right.pivotX,0f)
        assertEquals(0f,left.translationYDp,0f)
        assertEquals(0f,right.alpha,0f)
    }

    @Test fun expandedShelfStillEmergesFromBottom() {
        val frame=shelfRevealFrame(0f,compact=false,fromLeft=true)
        assertEquals(28f,frame.translationYDp,0f)
        assertEquals(0f,frame.translationXDp,0f)
        assertEquals(1f,frame.pivotY,0f)
    }

    @Test fun finishingAndOvershootAreFullySettled() {
        for (value in listOf(1f,1.05f,Float.POSITIVE_INFINITY,Float.NaN)) {
            val frame=shelfRevealFrame(value,compact=true,fromLeft=false)
            assertEquals(1f,frame.alpha,0f)
            assertEquals(1f,frame.scale,0f)
            assertEquals(0f,frame.translationXDp,0f)
        }
    }

    @Test fun intermediateProgressIsBoundedAndMonotonic() {
        val before=shelfRevealFrame(.2f,compact=true,fromLeft=true)
        val after=shelfRevealFrame(.8f,compact=true,fromLeft=true)
        assertTrue(after.translationXDp>before.translationXDp)
        assertTrue(after.alpha>before.alpha)
        assertTrue(after.scale>before.scale)
        assertEquals(0f,shelfRevealFrame(-.2f,compact=true,fromLeft=false).alpha,0f)
    }
}
