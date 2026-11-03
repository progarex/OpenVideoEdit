package org.libreframe.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class StaticTitleLayoutTest {
    @Test fun unicodeBidiCombiningEmojiAndCjkUseTheSameNativeRasterOnEveryRebuild() {
        for (text in listOf("العربية 123", "עברית 123", "e\u0301 a\u0323", "😀 👩‍💻", "中文 日本語", "ABC עברית 42")) {
            val title = title(text)
            for (alignment in TitleAlignment.entries) {
                val value = title.copy(alignment = alignment)
                rasterizeCorpus(value).use { first ->
                    rasterizeCorpus(value).use { second ->
                        assertEquals(text, value.text)
                        assertEquals(first.proof, second.proof)
                        assertTrue(first.bitmap.sameAs(second.bitmap))
                        assertEquals("UNKNOWN", first.proof.fallbackStatus)
                        assertTrue(first.proof.receiptText.contains("no cross-device"))
                        assertTrue(first.bitmap.allocationByteCount <= StaticTitleLayout.MAX_BITMAP_BYTES)
                    }
                }
            }
        }
    }

    @Test fun missingGlyphMalformedUnicodeAndOverflowAreBlockingWithoutTextReplacement() {
        for (text in listOf("\uDBFF\uDFFF", "\uD800", "Long manual text ".repeat(200))) {
            val value = title(text)
            val error = assertThrows(TitleLayoutException::class.java) {
                StaticTitleLayout.rasterize(value, CanvasVisual()).close()
            }
            assertTrue(error.diagnostics.isNotEmpty())
            assertEquals(text, value.text)
        }
    }

    @Test fun allOutputCanvasesHaveBoundedNativeLayoutAndSrgbColorReceipts() {
        for (aspect in CanvasAspect.entries) {
            StaticTitleLayout.rasterize(title("Manual").copy(rgb = 0x336699, bold = true), CanvasVisual(aspect)).use {
                assertEquals(aspect.width, it.bitmap.width)
                assertEquals(aspect.height, it.bitmap.height)
                assertTrue(it.proof.fontDescriptor.contains("BOLD"))
                assertTrue(it.proof.receiptText.contains("sRGB"))
                assertTrue(it.proof.inkBottom <= aspect.height)
            }
        }
    }

    @Test fun nativeEndAlignmentKeepsMeasuredBearingInsideUnchangedBox() {
        val value = title("ABC עברית 42").copy(alignment = TitleAlignment.END)
        val originalBox = value.box
        val originalText = value.text
        StaticTitleLayout.rasterize(value, CanvasVisual()).use { first ->
            StaticTitleLayout.rasterize(value, CanvasVisual()).use { second ->
                assertEquals(TITLE_RENDER_PROFILE, first.proof.profile)
                assertTrue(first.proof.inkLeft >= 128)
                assertTrue(first.proof.inkRight <= 1152)
                assertTrue(first.proof.inkTop >= 144)
                assertTrue(first.proof.inkBottom <= 576)
                assertEquals(1, first.proof.lineCount)
                assertEquals(first.proof, second.proof)
                assertTrue(first.bitmap.sameAs(second.bitmap))
                assertEquals(originalBox, value.box)
                assertEquals(originalText, value.text)
                assertEquals(.04, value.fontSize, 0.0)
                android.util.Log.i("CortoTitleLayout",
                    "NATIVE_END_BEARING padding=${first.proof.layoutPaddingLeft}/${first.proof.layoutPaddingRight} " +
                        "ink=[${first.proof.inkLeft},${first.proof.inkTop},${first.proof.inkRight},${first.proof.inkBottom}) " +
                        "box=[128,144,1152,576) profile=${first.proof.profile}")
            }
        }
    }

    @Test fun bearingPaddingCannotHideGenuineVerticalOverflowOrShrinkTheFont() {
        val value = title("ABC עברית 42").copy(alignment = TitleAlignment.END,
            box = TitleBox(.1, .2, .8, .01))
        val error = assertThrows(TitleLayoutException::class.java) {
            StaticTitleLayout.rasterize(value, CanvasVisual()).close()
        }
        assertTrue(error.diagnostics.any { it.startsWith("TITLE_OVERFLOW:") })
        assertEquals(.04, value.fontSize, 0.0)
        assertEquals("ABC עברית 42", value.text)
    }

    private fun title(text: String) = StaticTitle(UUID.randomUUID().toString(), text, 0, 100_000,
        fontSize = .04, box = TitleBox(.1, .2, .8, .6))

    private fun rasterizeCorpus(value: StaticTitle): TitleRaster = try {
        StaticTitleLayout.rasterize(value, CanvasVisual())
    } catch (error: TitleLayoutException) {
        val codePoints = value.text.codePoints().toArray().joinToString(" ") { "U+${it.toString(16)}" }
        throw AssertionError("Native title corpus item=\"${value.text}\", codePoints=$codePoints, " +
            "alignment=${value.alignment}, fontSize=${value.fontSize}, box=${value.box}: ${error.message}", error)
    }
}
