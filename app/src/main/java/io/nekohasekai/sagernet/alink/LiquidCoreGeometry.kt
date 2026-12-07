package io.nekohasekai.sagernet.alink

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Control points are in display space (Y up, Z toward the viewer). Each ring has a width, roll and optical thickness. */
internal object LiquidCoreGeometry {
    private data class Point(val x: Float, val y: Float, val z: Float, val width: Float, val roll: Float)
    private fun p(x: Double, y: Double, z: Double, width: Double, roll: Double) =
        Point(x.toFloat(),y.toFloat(),z.toFloat(),width.toFloat(),roll.toFloat())

    private data class Ribbon(val knots: List<Point>, val closed: Boolean, val thickness: Float, val metal: Float)

    private val ribbons = listOf(
        Ribbon(listOf(
            p(-.10,.78,-.03,.09,.88), p(.22,.73,-.25,.12,.52), p(.68,.39,-.20,.15,1.17),
            p(.62,.15,.00,.17,1.94), p(.20,.14,.02,.13,2.51), p(-.15,-.15,-.08,.16,3.35),
            p(-.40,-.31,-.02,.14,4.13), p(-.37,.31,.16,.17,4.96), p(-.26,.66,.08,.12,5.92)
        ), true, .021f, 0f),
        Ribbon(listOf(
            p(-.67,-.25,.04,.12,.28), p(-.30,.24,-.27,.15,.74), p(-.01,.29,-.33,.14,1.42),
            p(.17,.09,-.29,.115,2.34), p(.62,.01,.15,.175,2.82), p(.74,-.27,.08,.17,3.55),
            p(.30,-.69,-.02,.17,4.19), p(.02,-.79,.13,.135,4.90), p(-.16,-.54,.21,.14,5.48),
            p(-.52,-.59,.05,.11,5.94), p(-.77,-.48,.08,.09,6.26)
        ), true, .026f, .04f),
        Ribbon(listOf(
            p(-.55,-.42,.32,.018,.47), p(-.37,-.35,.35,.085,.49), p(-.16,-.27,.37,.105,.61),
            p(.04,.10,.41,.112,.99), p(.19,.34,.40,.12,1.5), p(.34,.25,.28,.115,2.16),
            p(.44,-.07,.22,.103,2.49), p(.58,-.26,.27,.09,2.78), p(.65,-.32,.27,.012,3.05)
        ), false, .035f, .76f)
    )

    data class Mesh(val vertices: FloatBuffer, val elements: ShortBuffer, val count: Int)

    fun mesh(rings: Int, sides: Int): Mesh {
        require(rings in 12..160 && sides in 6..24)
        val vertices = ByteBuffer.allocateDirect(ribbons.size*(rings+1)*(sides+1)*9*4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        val elements = ByteBuffer.allocateDirect(ribbons.size*rings*sides*6*2)
            .order(ByteOrder.nativeOrder()).asShortBuffer()
        ribbons.forEachIndexed { index, band ->
            val base=index*(rings+1)*(sides+1)
            for(i in 0..rings) {
                val u=i.toFloat()/rings
                val q=at(band,u)
                val before=at(band,u-.0007f); val after=at(band,u+.0007f)
                val tx=after.x-before.x; val ty=after.y-before.y; val tz=after.z-before.z
                val lxy=sqrt(tx*tx+ty*ty).coerceAtLeast(.00001f)
                val l=sqrt(tx*tx+ty*ty+tz*tz).coerceAtLeast(.00001f)
                val ax=-ty/lxy; val ay=tx/lxy
                val bx=-tz*ay/l; val by=tz*ax/l; val bz=(tx*ay-ty*ax)/l
                val c=cos(q.roll); val s=sin(q.roll)
                val wx=ax*c+bx*s; val wy=ay*c+by*s; val wz=bz*s
                val hx=-ax*s+bx*c; val hy=-ay*s+by*c; val hz=bz*c
                for(j in 0..sides) {
                    val angle=2f*PI.toFloat()*j/sides
                    val offset=cos(angle); val depth=sin(angle)
                    val w=q.width.coerceAtLeast(.01f)
                    val h=band.thickness*(.8f+.2f*sin(u*PI.toFloat()))
                    vertices.put(q.x + w*offset*wx+h*depth*hx)
                    vertices.put(q.y + w*offset*wy+h*depth*hy)
                    vertices.put(q.z + w*offset*wz+h*depth*hz)
                    val nw=offset*h; val nh=depth*w
                    val n=sqrt(nw*nw+nh*nh)
                    vertices.put((nw*wx+nh*hx)/n); vertices.put((nw*wy+nh*hy)/n); vertices.put((nw*wz+nh*hz)/n)
                    vertices.put(band.metal); vertices.put(offset); vertices.put(u)
                }
            }
            for(i in 0 until rings) for(j in 0 until sides) {
                val a=base+i*(sides+1)+j
                val b=a+sides+1
                elements.put(a.toShort()).put((a+1).toShort()).put(b.toShort())
                elements.put((a+1).toShort()).put((b+1).toShort()).put(b.toShort())
            }
        }
        val count=elements.position()
        vertices.flip(); elements.flip()
        return Mesh(vertices,elements,count)
    }

    private fun at(band: Ribbon, fraction: Float): Point {
        val knots=band.knots
        val u=if(band.closed) ((fraction%1f)+1f)%1f else fraction.coerceIn(0f,1f)
        val f=u*(if(band.closed) knots.size else knots.lastIndex)
        val i=f.toInt()
        val t=f-i
        fun knot(index: Int): Point {
            if(!band.closed) return knots[index.coerceIn(0,knots.lastIndex)]
            return knots[Math.floorMod(index,knots.size)].let { point ->
                point.copy(roll=point.roll+Math.floorDiv(index,knots.size)*(2f*PI.toFloat()))
            }
        }
        val a=knot(i-1); val b=knot(i); val c=knot(i+1); val d=knot(i+2)
        fun mix(a: Float,b: Float,c: Float,d: Float): Float {
            val t2=t*t
            return .5f*(2f*b+(-a+c)*t+(2f*a-5f*b+4f*c-d)*t2+(-a+3f*b-3f*c+d)*t2*t)
        }
        return Point(mix(a.x,b.x,c.x,d.x),mix(a.y,b.y,c.y,d.y),mix(a.z,b.z,c.z,d.z),
            mix(a.width,b.width,c.width,d.width),mix(a.roll,b.roll,c.roll,d.roll))
    }
}
