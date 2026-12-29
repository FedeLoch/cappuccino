package art.cappuccino.paint

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TranslationsTest {
    @After
    fun backToEnglish() {
        I18n.language = Language.ENGLISH
    }

    @Test
    fun deviceLanguageIsFollowedAndSavedChoiceWins() {
        I18n.choose(null, "es")
        assertEquals(Language.SPANISH, I18n.language)
        I18n.choose("en", "es")
        assertEquals(Language.ENGLISH, I18n.language)
        I18n.choose(null, "fr")
        assertEquals(Language.ENGLISH, I18n.language)
    }

    @Test
    fun valuesFillNumberedMarks() {
        I18n.language = Language.SPANISH
        assertEquals("Capa 3", tr("Layer %1", 3))
    }

    @Test
    fun artistNamesStayTheSame() {
        I18n.language = Language.SPANISH
        assertEquals("Mi dragón", tr("Mi dragón"))
    }

    @Test
    fun everyTextInTheSourceHasSpanish() {
        val call = Regex("""\btr\(\s*"((?:[^"\\]|\\.)*)"""")
        val missing = File("src/main/java").walkTopDown().filter { it.extension == "kt" }
            .flatMap { file -> call.findAll(file.readText()).map { it.groupValues[1] } }
            .filter { it !in SPANISH }
            .toSet()
        assertTrue("Missing Spanish: $missing", missing.isEmpty())
    }

    @Test
    fun toolDemosHaveSpanishAndPlayable() {
        val demos = readDemos(File("../shared/assets/tool_demos.json").readText())
        val missing = demos.flatMap { (name, demo) -> listOf(name, demo.text) }.filter { it !in SPANISH }
        assertTrue("Missing Spanish: $missing", missing.isEmpty())
        demos.forEach { (name, demo) ->
            assertTrue("$name should draw something", demo.shapes.isNotEmpty())
            demo.shapes.forEach { shape ->
                assertTrue("$name has an uneven outline", shape.points.size >= 4 && shape.points.size % 2 == 0)
                shape.morphed?.let { assertEquals("$name blends outlines of different lengths", shape.points.size, it.size) }
                shape.keys.values.forEach { keys ->
                    val times = keys.filterIndexed { index, _ -> index % 2 == 0 }
                    assertEquals("$name has keyframes out of order", times.sorted(), times)
                }
            }
        }
    }

    @Test
    fun demoTracksHoldAtTheirEnds() {
        val keys = floatArrayOf(0.2f, 1f, 0.6f, 5f)
        assertEquals(1f, track(keys, 0f, false), 0f)
        assertEquals(3f, track(keys, 0.4f, false), 0.001f)
        assertEquals(5f, track(keys, 1f, true), 0f)
    }

    @Test
    fun catalogNamesHaveSpanish() {
        val names = BrushKind.entries.map { it.label } + BrushKind.BRUSH_FAMILIES.map { it.first } + BoardPurpose.entries.map { it.label } + REFERENCE_BLOCKS.keys + BLEND_MODES +
            Light.entries.map { it.label } + CompanionLook.entries.map { it.label } +
            GUIDES.filter { it != "None" } + CANVAS_PRESETS.map { it.label } + LIQUIFY_TOOLS + FILTERS.map { it.label } + FILTERS.map { it.about } + ADJUSTMENT_KINDS.map { it.label } + ADJUSTMENT_KINDS.flatMap { kind -> kind.sliders.map { it.label } } + LIGHT_DIRECTIONS + BODY_LANDMARKS.map { it.second } + FACE_LEVELS.map { it.second } + MANNEQUIN_POSES.map { it.first } + HAND_POSES +
            FILTERS.flatMap { kind -> kind.sliders.map { it.label } } + STARTER_PALETTES_NAMES + HARMONY_NAMES +
            WARMUPS.flatMap { listOf(it.title, it.steps, it.purpose, it.watch) } + LEVEL_NAMES + WARMUP_GROUPS + SUN_SPOTS.map { it.name } + FORM_WORDS +
            PAPERS + DAY_HOURS + VIEW_CHECKS.map { it.second } + VIEW_CHECKS.map { it.third }.filter { it.isNotEmpty() } + FILTER_GROUPS.map { it.first } +
            LIGHT_MOODS.flatMap { listOf(it.name, it.about) } + LIGHT_STEPS + (CHARACTER_LAYERS + ENVIRONMENT_LAYERS).map { it.name } +
            listOf("Palette", "Values", "Composition", "Silhouette", "Mood", "Light", "Perspective", "Next step", "Progress")
        val missing = names.filter { it !in SPANISH }
        assertTrue("Missing Spanish: $missing", missing.isEmpty())
    }
}
