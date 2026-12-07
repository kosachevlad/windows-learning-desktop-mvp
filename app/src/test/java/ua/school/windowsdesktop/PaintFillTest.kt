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

    @Test fun coloringPagesStayInsideLinesWhenPaintScalesThemToTheCanvas() {
        val assets = RuntimeEnvironment.getApplication().assets
        val insideCloud = listOf(150 to 100, 100 to 150, 200 to 150, 200 to 140, 100 to 100)
        for (number in 1..5) {
            val source = assets.open("coloring/$number-paint.bmp").use { BitmapFactory.decodeStream(it) }!!
            try {
                for (size in listOf(IntSize(800, 600), IntSize(360, 560))) {
                    val (x, y) = insideCloud[number - 1]
                    val position = Offset(x * size.width.toFloat() / source.width, y * size.height.toFloat() / source.height)
                    val filled = renderBitmap(size, source, listOf(PaintAction(PaintTool.FILL, listOf(position), Color.RED, 5f)))
                    try {
                        assertEquals("scaled cloud in page $number at $size", Color.RED, filled.getPixel(position.x.toInt(), position.y.toInt()))
                        assertEquals("scaled background in page $number at $size", Color.WHITE, filled.getPixel(2, 2))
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
