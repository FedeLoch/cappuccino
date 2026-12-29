package art.cappuccino.paint

import org.junit.Assert.assertEquals
import org.junit.Test

/** The web makes the same tips in web/brushes.js; these fingerprints come from there. */
class BrushTipsTest {
    private val web = mapOf(
        "calligraphy" to 2023982560, "dry-ink" to -1092238231, "stipple" to 1518361680, "sponge" to -1586936860,
        "dry-brush" to 481864840, "acrylic" to -1591356826, "dry-acrylic" to -312428304, "gouache" to -2145955288,
        "oil" to -1828501130, "crayon" to 719658100, "pastel" to 1268712979, "spatter" to -824449356,
        "noise" to 493241225, "rough-ink" to -1963841733, "rough-round" to 793774364, "grunge" to 1747734871,
        "stars" to 213266944,
    )

    // Soft tips hold gray levels, so they're compared value by value.
    private val webGray = mapOf("clouds" to 1170116521, "snow" to -1949347471)
    // Leaves, grass, and rocks are drawn with decimal math, which rounds a few edge pixels
    // differently on each side, so they're left out.

    @Test
    fun androidAndWebPaintTheSameTips() {
        for ((id, expected) in web) {
            val tip = BrushKind.entries.first { it.id == id }.tip!!
            var hash = 0
            for (value in tip) hash = hash * 31 + if (value != 0.toByte()) 1 else 0
            assertEquals(id, expected, hash)
        }
        for ((id, expected) in webGray) {
            var hash = 0
            for (value in BrushKind.entries.first { it.id == id }.tip!!) hash = hash * 31 + (value.toInt() and 0xFF)
            assertEquals(id, expected, hash)
        }
    }

    @Test
    fun everyFamilyIsNamedAndEveryBrushHasATexture() {
        assertEquals(listOf("Sketch", "Ink", "Paint", "Painterly", "Rough", "Elements"), BrushKind.BRUSH_FAMILIES.map { it.first })
        val textured = BrushKind.BRUSH_FAMILIES.first { it.first == "Rough" }.second
        assert(textured.all { it.tip != null })
    }
}
