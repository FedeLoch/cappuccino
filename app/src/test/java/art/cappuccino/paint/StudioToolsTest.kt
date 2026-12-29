package art.cappuccino.paint

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class StudioToolsTest {
    private fun red(color: Int) = (color shr 16) and 255
    private fun green(color: Int) = (color shr 8) and 255
    private fun blue(color: Int) = color and 255
    private fun near(a: Int, b: Int, by: Int = 2) =
        abs(red(a) - red(b)) <= by && abs(green(a) - green(b)) <= by && abs(blue(a) - blue(b)) <= by

    private val colors = listOf(0xFFFFFFFF, 0xFF000000, 0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0xFF1E4FA8, 0xFFF2C230, 0xFF7A7A7A, 0xFF6B4226).map { it.toInt() }

    @Test
    fun paintMixedWithItselfStaysTheSame() {
        for (color in colors) for (t in listOf(0f, 0.3f, 1f)) assertTrue("$color at $t", near(mixPigment(color, color, t), color))
    }

    @Test
    fun aMixStartsAndEndsOnItsPaints() {
        for (from in colors) for (to in colors) {
            assertTrue(near(mixPigment(from, to, 0f), from))
            assertTrue(near(mixPigment(from, to, 1f), to))
        }
    }

    @Test
    fun blueAndYellowMakeGreen() {
        val mix = mixPigment(0xFF1E4FA8.toInt(), 0xFFF2C230.toInt(), 0.5f)
        assertTrue(green(mix) > red(mix) + 20 && green(mix) > blue(mix) + 20)
    }

    @Test
    fun perceptualColorComesBackUnchanged() {
        for (color in colors) {
            val (light, chroma, hue) = toOklch(color)
            assertTrue("$color", near(fromOklch(light, chroma, hue), color, 3))
        }
    }

    @Test
    fun aRowOfThePickerIsEquallyLight() {
        for (step in 0 until 12) {
            val color = fromOklch(0.6f, 0.4f, step * 0.52f)
            assertEquals(0.6f, toOklch(color)[0], 0.01f)
        }
    }

    @Test
    fun lightStepsRunFromBrightToDark() {
        fun level(color: Int) = toOklch(color)[0]
        for (mood in LIGHT_MOODS) for (color in colors) {
            val steps = lightSteps(color, mood).map(::level)
            assertEquals(LIGHT_STEPS.size, steps.size)
            assertTrue("${mood.name} $color", steps[0] >= steps[1] && steps[1] >= steps[2] && steps[2] > steps[3])
            // Reflected light never gets as bright as the lit side.
            assertTrue("${mood.name} $color", steps[4] > steps[3] && steps[4] < steps[2] && steps[5] < steps[3])
        }
    }

    @Test
    fun poseLimbsKeepTheirLengths() {
        fun length(pose: FloatArray, a: Int, b: Int) = sqrt((0..2).sumOf { ((pose[a * 3 + it] - pose[b * 3 + it]) * (pose[a * 3 + it] - pose[b * 3 + it])).toDouble() })
        // The first four came earlier and bend their limbs freely.
        for ((name, pose) in MANNEQUIN_POSES.drop(4)) for ((from, to) in BODY_BONES) {
            assertEquals("$name $from-$to", length(STANDARD_POSE, from, to), length(pose, from, to), 0.01)
        }
    }

    @Test
    fun aSessionShowsEveryPoseBeforeRepeating() {
        val session = PoseSession(0, 30, 7L)
        val seen = List(MANNEQUIN_POSES.size) { session.next(0L).joints }
        assertEquals(MANNEQUIN_POSES.size, seen.toSet().size)
    }

    @Test
    fun pausedAndRestedTimeDoesNotCount() {
        val session = PoseSession(0, 30, 1L)
        session.next(1_000L)
        session.tick(11_000L)
        assertEquals(20, session.secondsLeft)
        session.paused = true
        session.tick(21_000L)
        session.paused = false
        session.rest()
        session.tick(500_000L)
        assertEquals(20, session.secondsLeft)
        session.tick(520_000L)
        assertTrue(session.finished)
    }

    @Test
    fun everyFilterHasOneTabAndFitsTheEngine() {
        val kinds = FILTERS + CURVES_KIND
        assertEquals(kinds.map { it.id }.sorted(), FILTER_GROUPS.flatMap { it.second }.sorted())
        for (kind in kinds) {
            assertTrue(kind.label, kind.sliders.size <= FILTER_VALUES)
            assertEquals(FILTER_VALUES, engineFilterValues(kind, FloatArray(FILTER_VALUES)).size)
            if (kind.place >= 0) assertEquals("Down", kind.sliders[kind.place + 1].label)
        }
    }

    @Test
    fun sharedBrushesKeepTheirPaperAndWetness() {
        val brush = BrushKind.WET_BRUSHES.first()
        val back = brushFromJson(brushJson(brush), "copy")
        assertEquals(brush.surface, back?.surface)
    }

    @Test
    fun sharedBrushesKeepTheirEdgeAndGrainSize() {
        val knife = BrushKind.PAINTERLY_BRUSHES.first { it.id == "palette-knife" }
        assertEquals(knife.surface, brushFromJson(brushJson(knife), "copy")?.surface)
        assertTrue(knife.surface.rough > 0f && knife.surface.scale > 1f)
    }

    @Test
    fun surfacesSavedByOlderVersionsStillRead() {
        assertEquals(BrushSurface(0.5f, 2, 0.6f), BrushSurface.from("0.5,2,0.6"))
        val torn = BrushSurface(0.1f, 6, 0.4f, 1.5f, 0.7f)
        assertEquals(torn, BrushSurface.from(torn.text()))
        assertEquals(null, BrushSurface.from("0.5,2"))
        assertEquals(null, BrushSurface.from(null))
        assertEquals(PAPERS.lastIndex, BrushSurface.from("0,99,1")?.paper)
    }

    @Test
    fun tappingTheHomeCompanionGoesAroundEveryLookYouHave() {
        fun round(owned: Boolean) = generateSequence(CompanionLook.PAINT_DROP) { nextLook(it, owned) }.take(6).toList()
        assertEquals(CompanionLook.entries + CompanionLook.PAINT_DROP, round(owned = true))
        assertEquals(false, CompanionLook.FLAT_WHITE in round(owned = false))
        assertEquals(CompanionLook.PAINT_DROP, nextLook(CompanionLook.FLAT_WHITE, false))
    }

    @Test
    fun classicBrushesHaveACleanEdgeAndRoundEnds() {
        BrushKind.PAINT_BRUSHES.forEach {
            assertEquals(it.label, BrushSurface(), it.surface)
            assertEquals("${it.label} should end round", 0f, it.taper, 0f)
        }
    }

    @Test
    fun skippedPosesNeedNoLayerAndDoNotCount() {
        val session = PoseSession(0, 30, 3L)
        assertTrue(session.needsLayer)
        session.next(0L)
        session.layer = 5
        session.next(0L)
        assertTrue(!session.needsLayer)
        session.mark()
        session.mark()
        assertTrue(session.needsLayer)
        session.next(0L)
        assertEquals(1, session.drawn)
        assertEquals(3, session.count)
    }

    @Test
    fun everyPoseFitsItsPicture() {
        for ((name, joints) in MANNEQUIN_POSES) {
            val size = StudyPose(0, joints, 0f, 0f, 0f, 0.6f).view(100)[5]
            val reach = joints.indices.maxOf { abs(joints[it] - if (it % 3 == 1) 3.75f else 0f) }
            assertTrue(name, size / 7.5f * reach <= 50f)
        }
    }
}
