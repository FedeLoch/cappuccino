package art.cappuccino.paint

/** Cover and spine colors for sketchbooks. */
val SKETCHBOOK_COLORS = listOf(
    0xFFD85A30.toInt() to 0xFF993C1D.toInt(),
    0xFF1D9E75.toInt() to 0xFF0F6E56.toInt(),
    0xFF534AB7.toInt() to 0xFF3C3489.toInt(),
    0xFFBA7517.toInt() to 0xFF854F0B.toInt(),
    0xFFD4537E.toInt() to 0xFF993556.toInt(),
    0xFF378ADD.toInt() to 0xFF185FA5.toInt(),
)

/**
 * A color of your own is saved as this plus its red, green, and blue. Versions from before they
 * existed take any number as one of the colors above, so they still open these sketchbooks.
 */
private const val OWN_COLOR = 0x1000000
private const val DARK = 56
private const val LIGHT = 215

fun ownCover(color: Int): Int = OWN_COLOR + (color and 0xFFFFFF)

private fun channels(color: Int) = listOf(color shr 16 and 255, color shr 8 and 255, color and 255)

/** The cover and the spine: a shade of the cover, darker unless it's nearly black already. */
fun coverColors(color: Int): Pair<Int, Int> {
    if (color < OWN_COLOR) return SKETCHBOOK_COLORS[color.coerceAtLeast(0) % SKETCHBOOK_COLORS.size]
    val cover = channels(color)
    val dark = cover.max() < DARK
    val spine = cover.fold(0xFF) { shade, part ->
        (shade shl 8) or Math.round(if (dark) part + (255 - part) * 0.25f else part * 0.7f)
    }
    return (color or 0xFF000000.toInt()) to spine
}

/** Whether a cover needs an edge to stand out from the page. */
fun isPaleCover(color: Int): Boolean = color >= OWN_COLOR && channels(color).min() > LIGHT
