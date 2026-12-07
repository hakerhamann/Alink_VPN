package io.nekohasekai.sagernet.alink

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.Log
import android.view.View
import androidx.annotation.RequiresApi
import androidx.core.graphics.PathParser
import io.nekohasekai.sagernet.R
import kotlin.math.min

internal interface OpticalPanel {
    fun draw(canvas: Canvas, path: Path, width: Float, height: Float, owner: View?, frame: LiquidFrame,
             intensity: Float, opacity: Float, pressX: Float, pressY: Float, pulse: Float, age: Float)
}

internal interface OpticalBackdrop {
    fun draw(canvas: Canvas, left: Float, top: Float, width: Float, height: Float, frame: LiquidFrame, light: Float)
}

internal interface OpticalFlow {
    fun draw(canvas: Canvas, width: Float, height: Float, frame: LiquidFrame, ru: Float, global: Float, activity: Float)
}

internal object LiquidOptics {
    fun panel(context: Context, shape: LiquidShape, tint: Int, strong: Boolean): OpticalPanel? =
        create("panel") { Api33.panel(context, shape, tint, strong) }

    fun backdrop(context: Context): OpticalBackdrop? =
        create("backdrop") { Api33.backdrop(context) }

    fun flow(context: Context): OpticalFlow? =
        create("flow") { Api33.flow(context) }

    private fun <T> create(layer: String, factory: () -> T): T? {
        if (Build.VERSION.SDK_INT < 33) return null
        return try {
            factory()
        } catch (error: IllegalArgumentException) {
            Log.w("ALinkLiquid", "AGSL layer unavailable: $layer", error)
            null
        }
    }

    @RequiresApi(33)
    private object Api33 {
        private fun source(context: Context, id: Int) =
            context.resources.openRawResource(id).bufferedReader().use { it.readText() }

        private fun optics(context: Context, id: Int) = RuntimeShader(source(context, R.raw.liquid_environment) + source(context, id))

        fun panel(context: Context, shape: LiquidShape, tint: Int, strong: Boolean): OpticalPanel = object : OpticalPanel {
            private val shader = optics(context, R.raw.liquid_panel)
            private val field = BitmapShader(BevelFields[shape], Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                filterMode = BitmapShader.FILTER_MODE_LINEAR
            }
            private val fieldTransform = Matrix()
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val location = IntArray(2)
            private val rootLocation = IntArray(2)
            private var lastWidth = 0f
            private var lastHeight = 0f

            override fun draw(canvas: Canvas, path: Path, width: Float, height: Float, owner: View?, frame: LiquidFrame,
                              intensity: Float, opacity: Float, pressX: Float, pressY: Float, pulse: Float, age: Float) {
                if (lastWidth != width || lastHeight != height) {
                    lastWidth = width
                    lastHeight = height
                    fieldTransform.setScale(width/192f,height/192f)
                    field.setLocalMatrix(fieldTransform)
                    shader.setInputShader("field", field)
                    shader.setFloatUniform("surface", width, height, 0f, 0f)
                }
                val root = owner?.rootView
                if (owner != null && root != null && root.width > 0 && root.height > 0) {
                    owner.getLocationInWindow(location)
                    root.getLocationInWindow(rootLocation)
                    shader.setFloatUniform("sceneView", (location[0]-rootLocation[0]).toFloat()/root.width,
                        (location[1]-rootLocation[1]).toFloat()/root.height, width/root.width, height/root.height)
                } else {
                    shader.setFloatUniform("sceneView", 0f,.35f,1f,.18f)
                }
                shader.setFloatUniform("motion", frame.x,frame.y,frame.time,intensity)
                shader.setFloatUniform("tint", Color.red(tint)/255f, Color.green(tint)/255f, Color.blue(tint)/255f)
                shader.setFloatUniform("material", intensity, if (strong) 1f else 0f, opacity, 0f)
                shader.setFloatUniform("touch",pressX,pressY,age,pulse)
                paint.shader = shader
                canvas.drawPath(path,paint)
            }
        }

        fun backdrop(context: Context): OpticalBackdrop = object : OpticalBackdrop {
            private val shader = optics(context, R.raw.liquid_backdrop)
            private val paint = Paint()
            override fun draw(canvas: Canvas, left: Float, top: Float, width: Float, height: Float, frame: LiquidFrame, light: Float) {
                shader.setFloatUniform("surface",left,top,width,height)
                shader.setFloatUniform("motion",frame.x,frame.y,frame.time,light)
                paint.shader=shader
                canvas.drawRect(left,top,left+width,top+height,paint)
            }
        }

        fun flow(context: Context): OpticalFlow = object : OpticalFlow {
            private val shader = RuntimeShader(source(context, R.raw.liquid_flow))
            private val paint = Paint()
            override fun draw(canvas: Canvas, width: Float, height: Float, frame: LiquidFrame, ru: Float, global: Float, activity: Float) {
                shader.setFloatUniform("surface",width,height,0f,0f)
                shader.setFloatUniform("motion",frame.x,frame.y,frame.time,0f)
                val density = when (frame.quality) {
                    LiquidQuality.ULTRA -> 220f
                    LiquidQuality.ECO -> 0f
                    else -> 95f
                }
                shader.setFloatUniform("stream",ru,global,activity,density)
                paint.shader=shader
                canvas.drawRect(0f,0f,width,height,paint)
            }
        }
    }
}

/** 192² bevel maps. A two-pass chamfer transform retains each material's own silhouette. */
private object BevelFields {
    private const val SIZE = 192
    private val cache = HashMap<LiquidShape,Bitmap>()

    operator fun get(shape: LiquidShape): Bitmap = cache.getOrPut(shape) {
        val bitmap=Bitmap.createBitmap(SIZE,SIZE,Bitmap.Config.ARGB_8888)
        val path=PathParser.createPathFromPathData(shape.outline)
        Canvas(bitmap).apply {
            scale(SIZE/100f,SIZE/100f)
            drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.WHITE })
        }
        val pixels=IntArray(SIZE*SIZE)
        bitmap.getPixels(pixels,0,SIZE,0,0,SIZE,SIZE)
        val distance=IntArray(pixels.size) { if (Color.alpha(pixels[it]) >= 128) 512 else 0 }
        for(y in 0 until SIZE) for(x in 0 until SIZE) {
            val i=y*SIZE+x
            if(x>0) distance[i]=min(distance[i],distance[i-1]+3)
            if(y>0) {
                distance[i]=min(distance[i],distance[i-SIZE]+3)
                if(x>0) distance[i]=min(distance[i],distance[i-SIZE-1]+4)
                if(x<SIZE-1) distance[i]=min(distance[i],distance[i-SIZE+1]+4)
            }
        }
        for(y in SIZE-1 downTo 0) for(x in SIZE-1 downTo 0) {
            val i=y*SIZE+x
            if(x<SIZE-1) distance[i]=min(distance[i],distance[i+1]+3)
            if(y<SIZE-1) {
                distance[i]=min(distance[i],distance[i+SIZE]+3)
                if(x>0) distance[i]=min(distance[i],distance[i+SIZE-1]+4)
                if(x<SIZE-1) distance[i]=min(distance[i],distance[i+SIZE+1]+4)
            }
        }
        for(i in pixels.indices) {
            val d=(distance[i]*3).coerceAtMost(255)
            pixels[i]=Color.rgb(d,d,d)
        }
        bitmap.setPixels(pixels,0,SIZE,0,0,SIZE,SIZE)
        bitmap
    }
}
