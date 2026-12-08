package ua.school.windowsdesktop

import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PaintFillTest {
    @Test fun magnifierChangesScaleByFivePercentAroundClickWithoutChangingDocumentSize() {
        val canvas = IntSize(600, 400)
        val document = IntSize(1200, 800)
        val click = Offset(300f, 250f)
        val original = paintViewport(canvas, document)!!
        val documentPoint = original.toDocument(click)!!

        val zoomIn = stepPaintZoom(1f, zoomOut = false)
        assertEquals(1.05f, zoomIn, 0.0001f)
        val center = zoomCenterForClick(canvas, original, click, zoomIn)
        val enlarged = paintViewport(canvas, document, zoomIn, center)!!
        assertEquals(original.scale * 1.05f, enlarged.scale, 0.0001f)
        assertEquals(click.x, enlarged.toScreen(documentPoint).x, 0.01f)
        assertEquals(click.y, enlarged.toScreen(documentPoint).y, 0.01f)
        assertEquals(document, enlarged.document)

        val zoomOut = stepPaintZoom(zoomIn, zoomOut = true)
        assertEquals(1f, zoomOut, 0.0001f)
        assertEquals(0.25f, stepPaintZoom(0.25f, zoomOut = true), 0.0001f)
        assertEquals(5f, stepPaintZoom(5f, zoomOut = false), 0.0001f)
    }

    @Test fun coloredBmpSavesAsBmpAndCanBeOpenedAgain() {
        val original = Bitmap.createBitmap(3, 2, Bitmap.Config.ARGB_8888)
        try {
            original.eraseColor(Color.WHITE)
            original.setPixel(0, 0, Color.RED)
            original.setPixel(2, 1, Color.BLUE)
            val bytes = encodeBmp24(original)
            assertEquals('B'.code.toByte(), bytes[0])
            assertEquals('M'.code.toByte(), bytes[1])
            assertEquals(24, bytes[28].toInt())
            val reopened = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            assertNotNull(reopened)
            try {
                assertEquals(3, reopened!!.width)
                assertEquals(2, reopened.height)
                assertEquals(Color.RED, reopened.getPixel(0, 0))
                assertEquals(Color.BLUE, reopened.getPixel(2, 1))
            } finally {
                reopened?.recycle()
            }
        } finally {
            original.recycle()
        }
    }

    @Test fun bundledColoringPagesFillOnlyTheSelectedArea() {
        val assets = RuntimeEnvironment.getApplication().assets
        val insideCloud = listOf(150 to 100, 100 to 150, 200 to 150, 200 to 140, 100 to 100)
        for (number in 1..5) {
            val decoded = assets.open("coloring/$number-paint.bmp").use { BitmapFactory.decodeStream(it) }
            assertNotNull("coloring/$number-paint.bmp", decoded)
            val bitmap = decoded!!.copy(Bitmap.Config.ARGB_8888, true)
            decoded.recycle()
            try {
                val (x, y) = insideCloud[number - 1]
                assertEquals("cloud in page $number starts white", Color.WHITE, bitmap.getPixel(x, y))
                assertEquals("background in page $number starts white", Color.WHITE, bitmap.getPixel(5, 5))
                floodFill(bitmap, x, y, Color.RED)
                assertEquals("cloud in page $number is colored", Color.RED, bitmap.getPixel(x, y))
                assertEquals("background in page $number stays white", Color.WHITE, bitmap.getPixel(5, 5))
                floodFill(bitmap, x, y, Color.BLUE)
                assertEquals("cloud in page $number can be recolored", Color.BLUE, bitmap.getPixel(x, y))
                assertEquals("background in page $number still stays white", Color.WHITE, bitmap.getPixel(5, 5))
            } finally {
                bitmap.recycle()
            }
        }
    }

    @Test fun coloringPagesKeepTheirProportionsAndFillAfterViewportScaling() {
        val assets = RuntimeEnvironment.getApplication().assets
        val insideCloud = listOf(150 to 100, 100 to 150, 200 to 150, 200 to 140, 100 to 100)
        for (number in 1..5) {
            val source = assets.open("coloring/$number-paint.bmp").use { BitmapFactory.decodeStream(it) }!!
            try {
                val document = IntSize(source.width, source.height)
                for (size in listOf(IntSize(800, 600), IntSize(360, 560))) {
                    val viewport = paintViewport(size, document)!!
                    assertEquals("page $number has uniform horizontal scale", source.width * viewport.scale, size.width - 2f * viewport.left, 0.01f)
                    assertEquals("page $number has uniform vertical scale", source.height * viewport.scale, size.height - 2f * viewport.top, 0.01f)
                    val (x, y) = insideCloud[number - 1]
                    val screenPosition = viewport.toScreen(Offset(x.toFloat(), y.toFloat()))
                    val position = viewport.toDocument(screenPosition)!!
                    assertEquals(x.toFloat(), position.x, 0.01f)
                    assertEquals(y.toFloat(), position.y, 0.01f)
                    val filled = renderBitmap(document, source, listOf(PaintAction(PaintTool.FILL, listOf(position), Color.RED, 5f)))
                    try {
                        assertEquals(source.width, filled.width)
                        assertEquals(source.height, filled.height)
                        assertEquals("cloud in page $number at $size", Color.RED, filled.getPixel(position.x.toInt(), position.y.toInt()))
                        assertEquals("background in page $number at $size", Color.WHITE, filled.getPixel(2, 2))
                    } finally {
                        filled.recycle()
                    }
                }
            } finally {
                source.recycle()
            }
        }
    }
}
