package com.vibe.stashdrop.features.dragdrop

import org.junit.Assert.*
import org.junit.Test

class MagneticDropGeometryTest {
    private val tiles=listOf(DropBounds(8f,6f,72f,68f),DropBounds(72f,6f,136f,68f))

    @Test fun onlyVisibleCompatibleTilesCanAcceptDrop() {
        assertEquals(0,magneticTarget(tiles,40f,36f,null,5f))
        assertEquals(1,magneticTarget(tiles,104f,36f,null,5f))
        assertNull(magneticTarget(tiles,3f,36f,0,5f))
        assertNull(magneticTarget(tiles,40f,2f,0,5f))
        assertNull(magneticTarget(tiles,Float.NaN,36f,0,5f))
        assertNull(magneticTarget(emptyList(),40f,36f,null,5f))
    }

    @Test fun boundaryHysteresisAvoidsRapidTargetSwitches() {
        assertEquals(0,magneticTarget(tiles,74f,30f,0,5f))
        assertEquals(1,magneticTarget(tiles,79f,30f,0,5f))
        assertEquals(1,magneticTarget(tiles,70f,30f,1,5f))
    }

    @Test fun visualAttractionIsSmallAndBounded() {
        assertEquals(0f,targetAttraction(0f,2f),0f)
        assertEquals(1.2f,targetAttraction(10f,2f),.001f)
        assertEquals(8f,targetAttraction(500f,2f),0f)
        assertEquals(-8f,targetAttraction(-500f,2f),0f)
    }
}
