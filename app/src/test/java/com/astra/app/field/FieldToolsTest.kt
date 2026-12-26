package com.astra.app.field

import com.astra.app.astro.ImageStar
import org.junit.Assert.*
import org.junit.Test

class FieldToolsTest {
    @Test fun guardNeedsTwoBadFramesAndResetsBaseline() {
        val guard=CaptureQualityGuard()
        val normal=QualitySample(.1f,0f,20,3f)
        val cloudy=QualitySample(.1f,0f,3,3f)
        assertNull(guard.inspect(normal))
        assertNull(guard.inspect(cloudy))
        assertNotNull(guard.inspect(cloudy))
        assertNull(guard.inspect(cloudy))
    }
    @Test fun liveStackRejectsUnregisteredFrames() {
        val stack=PreviewStack()
        val stars=listOf(ImageStar(2.0,2.0),ImageStar(7.0,3.0),ImageStar(4.0,8.0))
        val first=stack.add(IntArray(100) { 20 },10,10,stars)!!
        assertEquals(1,first.frames)
        val second=stack.add(IntArray(100) { 40 },10,10,stars)!!
        assertEquals(2,second.frames)
        assertEquals(30,second.pixels[0])
        val skipped=stack.add(IntArray(100),10,10,emptyList())!!
        assertEquals(1,skipped.skipped)
    }
    @Test fun azimuthWrapsAcrossNorth() {
        assertEquals(2.0,PointingSensor.azDifference(1.0,359.0),1e-8)
        assertEquals(-2.0,PointingSensor.azDifference(359.0,1.0),1e-8)
    }
}
