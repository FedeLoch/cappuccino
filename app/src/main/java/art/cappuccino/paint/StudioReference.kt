package art.cappuccino.paint

import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

// References made by rolling dice: places, people, and faces, drawn as a 3D model. web/studio/model.js
// is the same on the web. Part of MainActivity, which holds the state.

/** The shape a reference has among the 3D models, and among the surfaces to draw on. */
internal const val SCENE_SHAPE = 8
internal const val SCENE_FACE = 7
private const val SCENE_PERSON = 5
private const val MOST_ROLLS_KEPT = 40
private const val HIGHEST_SEED = 1_000_000

/** Where a kind starts: turn, tip, perspective, and size as a share of the canvas. Each part has its own dice. */
internal class SceneKind(val icon: Int, val title: String, val parts: List<String>, val view: FloatArray)

private val BUILT_PARTS = listOf("Shape", "Roof", "Windows", "Details")
private val PEOPLE_PARTS = listOf("Body", "Pose", "Face", "Hands")

/** In the engine's order, as SceneKind in scene.h. */
internal val SCENE_KINDS = listOf(
    SceneKind(R.drawable.ic_house, "House", BUILT_PARTS, floatArrayOf(0.55f, 0.16f, 0.45f, 0.62f)),
    SceneKind(R.drawable.ic_building, "Building", BUILT_PARTS, floatArrayOf(0.55f, 0.12f, 0.6f, 0.66f)),
    SceneKind(R.drawable.ic_street, "Street", BUILT_PARTS, floatArrayOf(0.08f, 0.07f, 0.95f, 0.95f)),
    SceneKind(R.drawable.ic_town, "City", BUILT_PARTS, floatArrayOf(0.55f, 0.42f, 0.5f, 0.66f)),
    SceneKind(R.drawable.ic_landscape, "Nature", listOf("Land", "Rocks", "Trees", "Details"), floatArrayOf(0.5f, 0.32f, 0.5f, 0.7f)),
    SceneKind(R.drawable.ic_figure, "Person", PEOPLE_PARTS, floatArrayOf(0.3f, 0.08f, 0.35f, 0.68f)),
    SceneKind(R.drawable.ic_people, "Lineup", PEOPLE_PARTS, floatArrayOf(0.12f, 0.06f, 0.3f, 0.66f)),
    SceneKind(R.drawable.ic_head, "Face", listOf("Head", "Features", "Expression", "Tilt"), floatArrayOf(0.35f, 0.05f, 0.35f, 0.6f)),
)

/**
 * What a reference shows: a seed for each thing the dice decides, and how far it strays from real
 * measures, from 0 to 1. The same plan always gives the same reference.
 */
internal data class ScenePlan(
    val kind: Int = 0,
    val seeds: List<Int> = listOf(11, 4, 7, 5),
    val fantasy: Float = 0f,
    val motion: Float = 0f,
    val height: Float = 0.35f,
) {
    /** New seeds for everything that isn't kept. */
    fun rolled(keeps: List<Boolean>, random: Random = Random) =
        copy(seeds = seeds.mapIndexed { index, seed -> if (keeps[index]) seed else random.nextInt(1, HIGHEST_SEED) })

    fun text() = (listOf(kind) + seeds + listOf(fantasy, motion, height)).joinToString(" ")

    companion object {
        /** Reads what [text] wrote, or starts over when it isn't one. */
        fun from(text: String?): ScenePlan {
            val values = text?.split(" ")?.map { it.toFloatOrNull() ?: return ScenePlan() }
            if (values?.size != 8 || values.any { !it.isFinite() } || values[0].toInt() !in SCENE_KINDS.indices) return ScenePlan()
            val (fantasy, motion, height) = values.drop(5).map { it.coerceIn(0f, 1f) }
            return ScenePlan(values[0].toInt(), values.subList(1, 5).map { it.toInt() }, fantasy, motion, height)
        }
    }
}

/** Hands the plan to the 3D model, after whatever it's already doing. */
internal fun MainActivity.applyScene() {
    val plan = scenePlan
    modelRenderer.execute { NativeEngine.modelScene(plan.kind, plan.seeds.toIntArray(), plan.fantasy, plan.motion, plan.height) }
    preferences.edit().putString("reference", plan.text()).apply()
}

internal fun MainActivity.resetSceneView() {
    val (yaw, pitch, lens, share) = SCENE_KINDS[scenePlan.kind].view
    modelView[0] = yaw
    modelView[1] = pitch
    modelView[2] = lens
    // To the left, since the panel covers the right. A tall canvas has no room for that.
    modelView[3] = document.width * if (document.width > document.height) 0.34f else 0.5f
    modelView[4] = document.height / 2f
    modelView[5] = min(document.width.toFloat(), document.height * 1.2f) * share
    modelView[6] = 0.95f
    modelView[7] = 0.55f
}

internal fun MainActivity.openReference() {
    applyScene()
    openModel(SCENE_SHAPE)
}

internal fun MainActivity.changeScene(plan: ScenePlan) {
    scenePlan = plan
    applyScene()
    changeModel(now = true)
    rerender("model", ::modelPanel)
}

internal fun MainActivity.rollScene() {
    sceneRolls.addLast(scenePlan.seeds)
    if (sceneRolls.size > MOST_ROLLS_KEPT) sceneRolls.removeFirst()
    changeScene(scenePlan.rolled(sceneKeeps.toList()))
}

private fun MainActivity.pickSceneKind(kind: Int) {
    val before = SCENE_KINDS[scenePlan.kind]
    val now = SCENE_KINDS[kind]
    layerById(modelLayer)?.let { if (it.name == tr(before.title)) it.name = tr(now.title) }
    // What's kept is about other things in another kind.
    if (now.parts != before.parts) sceneKeeps.fill(false)
    scenePlan = scenePlan.copy(kind = kind)
    resetSceneView()
    changeScene(scenePlan)
}

/** Leaves the reference hidden and opens a 3D layer with it as the surface, seen from the same side. */
internal fun MainActivity.drawOnScene() {
    val reference = modelLayer
    val yaw = modelView[0]
    val pitch = modelView[1]
    closePanel()
    val first = document.layers.none { it.sketch }
    val count = document.layers.size
    addSketchLayer()
    if (document.layers.size == count) return
    if (first) turnSketchTo(yaw, pitch)
    pickSurface(SCENE_SHAPE)
    editLayers(structural = false) { layerById(reference)?.visible = false }
}

/** The dice and what they decide, above the controls every 3D model has. */
internal fun MainActivity.sceneControls(into: LinearLayout) = with(into) {
    val plan = scenePlan
    val kind = SCENE_KINDS[plan.kind]
    gapped(
        tileGrid(
            SCENE_KINDS.mapIndexed { index, each -> iconTile(each.icon, tr(each.title), index == plan.kind) { pickSceneKind(index) } },
        ),
    )
    gapped(
        LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(diceButton(), LinearLayout.LayoutParams(0, dp(44), 1f))
            addView(
                iconButton(R.drawable.ic_undo, tr("Previous roll")) {
                    val seeds = sceneRolls.removeLastOrNull() ?: return@iconButton
                    changeScene(scenePlan.copy(seeds = seeds))
                }.apply {
                    isEnabled = sceneRolls.isNotEmpty()
                    alpha = if (isEnabled) 1f else 0.35f
                },
                LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(8) },
            )
        },
    )
    gapped(label(tr("Keep what you like. The dice changes the rest."), 12f, MUTED_TEXT))
    gapped(
        wrapRow(
            kind.parts.mapIndexed { index, part ->
                smallChip(tr(part), sceneKeeps[index]) {
                    sceneKeeps[index] = !sceneKeeps[index]
                    rerender("model", ::modelPanel)
                }
            },
        ),
    )
    fun slider(name: String, value: Float, change: (Float) -> ScenePlan) = toolSlider(name, (value * 100).roundToInt()) {
        scenePlan = change(it / 100f)
        applyScene()
        changeModel()
    }
    addView(slider(tr("Proportions: from real to fantastic"), plan.fantasy) { scenePlan.copy(fantasy = it) })
    val face = plan.kind == SCENE_FACE
    sideBySide(
        this,
        slider(tr(if (face) "Calm to expressive" else "Still to dynamic"), plan.motion) { scenePlan.copy(motion = it) },
        slider(tr(if (face) "Round to long" else if (plan.kind >= SCENE_PERSON) "Slim to sturdy" else "Height"), plan.height) {
            scenePlan.copy(height = it)
        },
    )
}

private fun MainActivity.diceButton(): View = LinearLayout(this).apply {
    gravity = Gravity.CENTER
    background = rounded(ACCENT, 14)
    contentDescription = tr("Roll another")
    pressable()
    setOnClickListener { rollScene() }
    addView(ImageView(context).apply { setImageResource(R.drawable.ic_dice) }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(8) })
    addView(label(tr("Roll another"), 14f))
}
