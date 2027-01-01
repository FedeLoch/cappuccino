package art.cappuccino.paint

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.min

/** A place on the home screen's wall, in dp. */
data class WallTile(val x: Float, val y: Float, val width: Float, val height: Float)

/** Where every artwork hangs, and [spare], the space left beside an only one. */
class WallLayout(val tiles: List<WallTile>, val spare: WallTile?, val height: Float)

const val WALL_GAP = 12f
private const val WIDE_WALL = 700f // From here on there's room beside the latest artwork.
private const val MOST_BESIDE = 4

/**
 * Hangs artworks with these [ratios], width over height, on a wall this wide: the latest one big, a
 * couple of short rows beside it, and the rest in rows that end at the page's edge. Everything keeps
 * close to its own proportions. The web version has the same in wall.js.
 */
fun wallLayout(ratios: List<Float>, width: Float): WallLayout {
    if (ratios.isEmpty()) return WallLayout(emptyList(), null, 0f)
    val shapes = ratios.map { it.coerceIn(0.5f, 2.4f) }
    val tiles = ArrayList<WallTile>()

    fun sum(from: Int, count: Int) = shapes.subList(from, from + count).sum()

    fun row(from: Int, count: Int, x: Float, y: Float, across: Float, height: Float) {
        val share = (across - WALL_GAP * (count - 1)) / sum(from, count)
        var left = x
        for (i in from until from + count) {
            tiles += WallTile(left, y, share * shapes[i], height)
            left += share * shapes[i] + WALL_GAP
        }
    }

    // How tall a row is when its artworks fill it uncropped.
    fun natural(from: Int, count: Int, across: Float) = (across - WALL_GAP * (count - 1)) / sum(from, count)

    var next = 1
    var spare: WallTile? = null
    var y: Float
    if (width < WIDE_WALL) {
        y = min(width / shapes[0], width * 0.9f)
        row(0, 1, 0f, 0f, width, y)
    } else {
        y = (width * 0.363f).coerceIn(240f, 460f)
        val first = (y * shapes[0]).coerceIn(width * 0.3f, width * 0.6f)
        row(0, 1, 0f, 0f, first, y)
        val left = first + WALL_GAP
        val room = width - left
        val others = shapes.size - 1
        // One or two rows beside it, whichever crops the least.
        var least = Float.MAX_VALUE
        var above = 0
        var below = 0
        var topHeight = 0f
        for (a in 1..min(MOST_BESIDE, others)) for (b in 0..min(MOST_BESIDE, others - a)) {
            val top = natural(1, a, room)
            val bottom = if (b > 0) natural(1 + a, b, room) else 0f
            val free = y - if (b > 0) WALL_GAP else 0f
            val cost = abs(ln((top + bottom) / free)) + if (b > 0) 0.3f * abs(ln(top / bottom)) else 0f
            if (cost < least) {
                least = cost
                above = a
                below = b
                topHeight = free * top / (top + bottom)
            }
        }
        if (above > 0) {
            row(1, above, left, 0f, room, topHeight)
            if (below > 0) row(1 + above, below, left, topHeight + WALL_GAP, room, y - topHeight - WALL_GAP)
            next = 1 + above + below
        } else {
            spare = WallTile(left, 0f, room, y)
        }
    }

    val tall = if (width < WIDE_WALL) (width * 0.4f).coerceIn(110f, 260f) else (width * 0.23f).coerceIn(170f, 300f)
    while (next < shapes.size) {
        y += WALL_GAP
        var count = 1
        while (next + count < shapes.size && natural(next, count, width) > tall) count++
        val fits = natural(next, count, width)
        if (fits > tall * 1.3f) {
            // Too few to reach the edge, so they keep their size.
            row(next, count, 0f, y, tall * sum(next, count) + WALL_GAP * (count - 1), tall)
            y += tall
        } else {
            row(next, count, 0f, y, width, fits)
            y += fits
        }
        next += count
    }
    return WallLayout(tiles, spare, y)
}
