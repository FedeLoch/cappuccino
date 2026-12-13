package art.cappuccino.paint

const val ONION_SHARE = 0.25f
const val DEFAULT_FPS = 8
val ANIMATION_SPEEDS = listOf(4, 8, 12, 24)
/** How many frames on each side onion skin shows. */
val ONION_DEPTHS = listOf(1, 2, 3)
/** How strongly onion skin shows the nearest frames. */
val ONION_STRENGTHS = listOf(0.15f, 0.25f, 0.4f)
/** How long one frame can hold, in frames. */
const val MOST_HOLD = 4

/** How an animation plays: around and around, forward then back, or once through. */
enum class PlayMode(val label: String) { LOOP("Loop"), PING_PONG("Ping-pong"), ONCE("Once") }

/**
 * How much of each frame shows while animating. Every layer is a frame, from the bottom up. The
 * current one shows fully, and with [onion] on, the [depth] frames on each side show faintly so you
 * can trace them, fainter the farther they are.
 */
fun frameShares(count: Int, current: Int, onion: Boolean, depth: Int = 1, share: Float = ONION_SHARE): FloatArray =
    FloatArray(count) { index ->
        val apart = kotlin.math.abs(index - current)
        when {
            index == current -> 1f
            onion && apart <= depth -> share * (depth - apart + 1) / depth
            else -> 0f
        }
    }

/** The frames in the order one pass plays them, each repeated as long as it holds. */
fun playOrder(holds: List<Int>, mode: PlayMode): List<Int> {
    val forward = holds.indices.toList()
    val frames = if (mode == PlayMode.PING_PONG && holds.size > 2) forward + forward.drop(1).dropLast(1).reversed() else forward
    return frames.flatMap { frame -> List(holds[frame].coerceIn(1, MOST_HOLD)) { frame } }
}

/** Frame order for an exported video that plays the animation [loops] times. */
fun animationTimeline(frameCount: Int, loops: Int): List<Int> = List(frameCount * loops) { it % frameCount }

/** Frame order for an export: [loops] passes of [playOrder], or just one when it plays once. */
fun animationTimeline(holds: List<Int>, mode: PlayMode, loops: Int): List<Int> {
    val pass = playOrder(holds, mode)
    return List(if (mode == PlayMode.ONCE) 1 else loops) { pass }.flatten()
}
