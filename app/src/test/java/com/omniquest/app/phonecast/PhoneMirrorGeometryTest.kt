package com.omniquest.app.phonecast

import com.omniquest.app.phonecast.receive.MirrorShape
import org.junit.Assert.*
import org.junit.Test

class PhoneMirrorGeometryTest {
    @Test fun waitsForRealDimensions() {
        assertNull(MirrorShape.from(0,0))
        assertNull(MirrorShape.from(1080,0))
        assertNull(MirrorShape.from(-1,720))
    }

    @Test fun selectsSystemPanelForEachOrientation() {
        assertEquals(MirrorShape.Phone,MirrorShape.from(608,1080))
        assertEquals(MirrorShape.Landscape,MirrorShape.from(1080,608))
        assertEquals(MirrorShape.Landscape,MirrorShape.from(1920,1080))
        assertEquals(MirrorShape.Tall,MirrorShape.from(1179,2556))
        assertEquals(MirrorShape.Tablet,MirrorShape.from(1536,2048))
        for (shape in MirrorShape.entries) assertSame(shape,MirrorShape.from(shape.width,shape.height))
    }
}
