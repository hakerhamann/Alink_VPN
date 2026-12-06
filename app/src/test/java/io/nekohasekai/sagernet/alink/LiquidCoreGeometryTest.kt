package io.nekohasekai.sagernet.alink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class LiquidCoreGeometryTest {
    @Test
    fun keepsAllIndexBuffersInRangeAndSurfaceNormalsFinite() {
        for ((rings, sides) in listOf(40 to 8, 82 to 14, 128 to 22)) {
            val mesh = LiquidCoreGeometry.mesh(rings,sides)
            val vertexCount = 3*(rings+1)*(sides+1)
            assertEquals(vertexCount*9, mesh.vertices.remaining())
            assertEquals(3*rings*sides*6, mesh.count)
            while (mesh.elements.hasRemaining()) {
                assertTrue((mesh.elements.get().toInt() and 0xffff) < vertexCount)
            }
            repeat(vertexCount) {
                repeat(3) { assertTrue(mesh.vertices.get().isFinite()) }
                val x=mesh.vertices.get()
                val y=mesh.vertices.get()
                val z=mesh.vertices.get()
                assertTrue(abs(x*x+y*y+z*z-1f) < .01f)
                repeat(3) { assertTrue(mesh.vertices.get().isFinite()) }
            }
        }
    }

    @Test
    fun theTwoClosedRibbonsMeetAtTheirSeams() {
        val rings = 82
        val sides = 14
        val mesh = LiquidCoreGeometry.mesh(rings,sides)
        val span = (rings+1)*(sides+1)*9
        for (band in 0..1) {
            val start = band*span
            val end = start + rings*(sides+1)*9
            for (j in 0..sides) for (axis in 0..2) {
                assertEquals(mesh.vertices[start+j*9+axis],mesh.vertices[end+j*9+axis],.0002f)
            }
        }
    }
}
