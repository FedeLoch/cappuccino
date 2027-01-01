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
private const val SCENE_CLOTHES = 12
private const val MOST_ROLLS_KEPT = 40
private const val HIGHEST_SEED = 1_000_000

/**
 * Where a kind starts: turn, tip, perspective, and size as a share of the canvas. Each part has its
 * own dice. [types] are the ones it can be asked for, when it comes in more than one.
 */
internal class SceneKind(val icon: Int, val title: String, val parts: List<String>, val view: FloatArray, val types: List<String> = emptyList())

private val BUILT_PARTS = listOf("Shape", "Roof", "Windows", "Details")
private val PEOPLE_PARTS = listOf("Body", "Pose", "Face", "Hands")
private val THING_PARTS = listOf("Shape", "Parts", "Details")

/** In the engine's order, as SceneKind in scene.h. */
internal val SCENE_KINDS = listOf(
    SceneKind(R.drawable.ic_house, "House", BUILT_PARTS, floatArrayOf(0.55f, 0.16f, 0.45f, 0.62f)),
    SceneKind(R.drawable.ic_building, "Building", BUILT_PARTS, floatArrayOf(0.55f, 0.12f, 0.6f, 0.66f)),
    SceneKind(R.drawable.ic_street, "Street", BUILT_PARTS, floatArrayOf(0.08f, 0.07f, 0.95f, 0.95f)),
    SceneKind(R.drawable.ic_town, "City", BUILT_PARTS, floatArrayOf(0.55f, 0.42f, 0.5f, 0.66f)),
    SceneKind(R.drawable.ic_landscape, "Scenery", listOf("Land", "Rocks", "Trees", "Details"), floatArrayOf(0.5f, 0.32f, 0.5f, 0.7f)),
    SceneKind(R.drawable.ic_figure, "Person", PEOPLE_PARTS, floatArrayOf(0.3f, 0.08f, 0.35f, 0.68f)),
    SceneKind(R.drawable.ic_people, "Lineup", PEOPLE_PARTS, floatArrayOf(0.12f, 0.06f, 0.3f, 0.66f)),
    SceneKind(R.drawable.ic_head, "Face", listOf("Head", "Features", "Expression", "Tilt"), floatArrayOf(0.35f, 0.05f, 0.35f, 0.6f)),
    SceneKind(
        R.drawable.ic_rocks, "Rocks", listOf("Shape", "Cracks", "Pile", "Details"), floatArrayOf(0.5f, 0.2f, 0.45f, 0.58f),
        listOf("Boulder", "Slabs", "Basalt", "Cairn", "Arch", "Crystals", "River stones"),
    ),
    SceneKind(
        R.drawable.ic_tree, "Tree", listOf("Trunk", "Branches", "Leaves", "Ground"), floatArrayOf(0.4f, 0.1f, 0.45f, 0.68f),
        listOf("Oak", "Pine", "Palm", "Willow", "Birch", "Bare", "Windswept", "Baobab"),
    ),
    SceneKind(
        R.drawable.ic_plant, "Plant", listOf("Shape", "Leaves", "Pot", "Details"), floatArrayOf(0.4f, 0.2f, 0.4f, 0.58f),
        listOf("Cactus", "Flowers", "Mushrooms", "Fern", "Succulent", "Big leaves", "Bamboo"),
    ),
    SceneKind(
        R.drawable.ic_lake, "Lake", listOf("Shore", "Land", "Trees", "Details"), floatArrayOf(0.5f, 0.45f, 0.5f, 0.7f),
        listOf("Mountain lake", "Pond", "Island", "Waterfall", "River", "Cove"),
    ),
    SceneKind(
        R.drawable.ic_clothes, "Clothes", listOf("Body", "Pose", "Clothes", "Folds"), floatArrayOf(0.3f, 0.08f, 0.35f, 0.68f),
        listOf("Casual", "Coat", "Dress", "Skirt", "Robe", "Cape", "Sportswear"),
    ),
    SceneKind(
        R.drawable.ic_still_life, "Still life", THING_PARTS + "Arrangement", floatArrayOf(0.45f, 0.28f, 0.5f, 0.6f),
        listOf("Fruit", "Bottles", "Vases", "Tea", "Books", "Skull"),
    ),
    SceneKind(
        R.drawable.ic_furniture, "Furniture", THING_PARTS, floatArrayOf(0.6f, 0.22f, 0.45f, 0.58f),
        listOf("Chair", "Armchair", "Table", "Bookshelf", "Bed", "Lamp", "Stool"),
    ),
    SceneKind(
        R.drawable.ic_props, "Props", THING_PARTS, floatArrayOf(0.5f, 0.2f, 0.45f, 0.56f),
        listOf("Sword", "Shield", "Axe", "Chest", "Barrel", "Lantern", "Potion", "Crown"),
    ),
)

/** The kinds side by side in the panel, by their place in SCENE_KINDS. */
internal val SCENE_GROUPS = listOf(
    "Places" to listOf(0, 1, 2, 3),
    "Nature" to listOf(4, 11, 9, 10, 8),
    "People" to listOf(5, 6, SCENE_FACE, SCENE_CLOTHES),
    "Things" to listOf(13, 14, 15),
)
private const val PEOPLE_GROUP = 2

private fun groupOf(kind: Int) = SCENE_GROUPS.indexOfFirst { kind in it.second }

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
    /** Which of its kind's types, from 1, or 0 to leave it to the dice. */
    val type: Int = 0,
) {
    /** New seeds for everything that isn't kept. */
    fun rolled(keeps: List<Boolean>, random: Random = Random) =
        copy(seeds = seeds.mapIndexed { index, seed -> if (keeps[index]) seed else random.nextInt(1, HIGHEST_SEED) })

    fun text() = (listOf(kind) + seeds + listOf(fantasy, motion, height, type)).joinToString(" ")

    companion object {
        /** Something to draw that you didn't choose, sometimes real and sometimes not. */
        fun surprise(random: Random = Random) = ScenePlan(
            random.nextInt(SCENE_KINDS.size),
            List(4) { random.nextInt(1, HIGHEST_SEED) },
            if (random.nextBoolean()) random.nextFloat() * 0.7f else 0f,
            random.nextFloat() * 0.8f,
        )

        /** Reads what [text] wrote, or starts over when it isn't one. Older ones have no type. */
        fun from(text: String?): ScenePlan {
            val values = text?.split(" ")?.map { it.toFloatOrNull() ?: return ScenePlan() }
            if (values == null || values.size !in 8..9 || values.any { !it.isFinite() } || values[0].toInt() !in SCENE_KINDS.indices) return ScenePlan()
            val kind = values[0].toInt()
            val (fantasy, motion, height) = values.subList(5, 8).map { it.coerceIn(0f, 1f) }
            val type = values.getOrElse(8) { 0f }.toInt().coerceIn(0, SCENE_KINDS[kind].types.size)
            return ScenePlan(kind, values.subList(1, 5).map { it.toInt() }, fantasy, motion, height, type)
        }
    }
}

/** Hands the plan to the 3D model, after whatever it's already doing. */
internal fun MainActivity.applyScene() {
    val plan = scenePlan
    modelRenderer.execute { NativeEngine.modelScene(plan.kind, plan.seeds.toIntArray(), plan.fantasy, plan.motion, plan.height, plan.type) }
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

internal fun MainActivity.surpriseReference() {
    scenePlan = ScenePlan.surprise()
    sceneLast[groupOf(scenePlan.kind)] = scenePlan.kind
    sceneKeeps.fill(false)
    openReference()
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
    sceneLast[groupOf(scenePlan.kind)] = scenePlan.kind
    val before = SCENE_KINDS[scenePlan.kind]
    val now = SCENE_KINDS[kind]
    layerById(modelLayer)?.let { if (it.name == tr(before.title)) it.name = tr(now.title) }
    // What's kept is about other things in another kind.
    if (now.parts != before.parts) sceneKeeps.fill(false)
    if (kind != scenePlan.kind) scenePlan = scenePlan.copy(kind = kind, type = 0)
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
    val group = groupOf(plan.kind)
    gapped(segmented(SCENE_GROUPS.map { tr(it.first) }, group) { pickSceneKind(sceneLast[it] ?: SCENE_GROUPS[it].second.first()) })
    val kinds = SCENE_GROUPS[group].second
    gapped(
        tileGrid(
            kinds.map { index -> iconTile(SCENE_KINDS[index].icon, tr(SCENE_KINDS[index].title), index == plan.kind) { pickSceneKind(index) } },
            kinds.size,
        ),
    )
    if (kind.types.isNotEmpty()) {
        gapped(
            chipRows(
                (listOf("Any") + kind.types).mapIndexed { type, name ->
                    smallChip(tr(name), type == plan.type) { changeScene(scenePlan.copy(type = type)) }.apply {
                        textSize = 11f
                        minHeight = dp(26)
                        setPadding(dp(8), dp(3), dp(8), dp(3))
                    }
                },
            ),
        )
    }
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
        slider(tr(if (face) "Round to long" else if (group == PEOPLE_GROUP) "Slim to sturdy" else "Height"), plan.height) {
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

/** Chips in as many rows as they need, so all of them show at once. */
private fun MainActivity.chipRows(chips: List<View>): View = column().apply {
    val width = dp(PANEL_WIDTH) - dp(28)
    val gap = dp(4)
    var row: LinearLayout? = null
    var left = 0
    for (chip in chips) {
        chip.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        if (chip.measuredWidth > left || row == null) {
            val first = row == null
            row = LinearLayout(context).also {
                addView(it, LinearLayout.LayoutParams(-1, -2).apply { if (!first) topMargin = gap })
            }
            left = width
        }
        row.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = gap })
        left -= chip.measuredWidth + gap
    }
}
