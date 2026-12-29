package art.cappuccino.paint

import kotlin.math.abs
import kotlin.math.max
import kotlin.random.Random

/*
 * Timed pose practice: what to draw next, from which side and in what light, and how long is left.
 * web/figure.js does the same.
 */

/** One thing to draw: a shape of model3d.h, its joints when it's a figure, whose body, and how it's seen. */
class StudyPose(
    val shape: Int, val joints: FloatArray?,
    private val yaw: Float, private val pitch: Float, private val light: Float, private val lightHeight: Float,
    val body: Int = 0, val hand: Int = 0,
) {
    /** The view model3d.h takes, for a square picture [size] pixels on each side. */
    fun view(size: Int): FloatArray {
        // Raised arms and jumps reach further than standing does, so those poses sit back a little.
        val reach = joints?.indices?.maxOf { abs(joints[it] - if (it % 3 == 1) MIDDLE else 0f) } ?: MIDDLE
        val fill = if (shape == 0) 0.86f * MIDDLE / max(reach, MIDDLE) else if (shape == 1 || shape == 6) 0.78f else 0.6f
        return floatArrayOf(yaw, pitch, 0.4f, size / 2f, size / 2f, size * fill, light, lightHeight, 0f)
    }
}

/** Half the height of a standing figure, in heads: how far it reaches from its middle. */
private const val MIDDLE = 3.75f

/** How the hand model can be posed, in the order of HandPose in human.h. */
val HAND_POSES = listOf("At rest", "Open palm", "Fist", "Pointing", "Gripping")

/** [subject] is 0 for figures, 1 for heads, 2 for hands, and 3 for simple forms. */
class PoseSession(private val subject: Int, private val seconds: Int, seed: Long) {
    private val random = Random(seed)
    private var deck = emptyList<Int>()
    private var spent = 0L
    private var lastTick = 0L

    /** How many poses have been shown, counting the one on screen. */
    var count = 0
        private set
    var paused = false

    /** How many poses you drew something for, and whether you've drawn on this one. */
    var drawn = 0
        private set
    private var marked = false

    /** The layer this session made last, and whether you know it ran out of them. */
    var layer = 0
    var toldFull = false

    val share get() = (spent / (seconds * 1000f)).coerceIn(0f, 1f)
    val finished get() = spent >= seconds * 1000L
    val secondsLeft get() = ((seconds * 1000L - spent + 999L) / 1000L).coerceAtLeast(0L).toInt()

    fun tick(now: Long) {
        if (!paused && lastTick != 0L) spent += now - lastTick
        lastTick = now
    }

    /** Stops counting until the next tick, as while the app is in the background. */
    fun rest() {
        lastTick = 0L
    }

    /** Call when a stroke lands. A pose you skip without drawing doesn't count. */
    fun mark() {
        if (!marked) drawn++
        marked = true
    }

    /** Whether the pose coming up needs a layer: the first one does, and any after one you drew. */
    val needsLayer get() = layer == 0 || marked

    fun next(now: Long): StudyPose {
        marked = false
        count++
        spent = 0L
        lastTick = now
        fun between(low: Float, high: Float) = low + random.nextFloat() * (high - low)
        // Every pose comes up once before any repeats.
        val choices = when (subject) {
            0 -> MANNEQUIN_POSES.size
            1 -> 2
            2 -> HAND_POSES.size
            else -> FORMS.size
        }
        if (deck.isEmpty()) deck = (0 until choices).shuffled(random)
        val index = deck.first()
        deck = deck.drop(1)
        val light = between(0f, 6.2832f)
        val height = between(0.5f, 1f)
        val body = random.nextInt(2)
        return when (subject) {
            0 -> StudyPose(0, MANNEQUIN_POSES[index].second, between(-2.6f, 2.6f), between(-0.25f, 0.45f), light, height, body)
            1 -> StudyPose(1, null, between(-1.2f, 1.2f), between(-0.5f, 0.5f), light, height, body)
            2 -> StudyPose(6, null, between(-3.1f, 3.1f), between(-0.4f, 0.4f), light, height, body, index)
            else -> StudyPose(FORMS[index], null, between(-3.1f, 3.1f), between(0.1f, 0.9f), light, height)
        }
    }

    private companion object {
        /** The box, cylinder, sphere, and cone. */
        val FORMS = listOf(2, 4, 3, 7)
    }
}
