package art.cappuccino.paint

import android.animation.ValueAnimator
import android.app.Activity
import android.app.ActivityManager
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.RectF
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val KEY_SIZE_STEP = 1.2f
private const val WARMUP_NOTE_DELAY_MS = 900L
private const val WARMUP_SIZE = 2048
private const val AUTOSAVE_DELAY_MS = 2500L
private const val STROKE_SAVE_DELAY_MS = 8000L
private const val PEN_NEAR_LIMIT_MS = 30000L
internal const val NAP_DELAY_MS = 90_000L
internal const val PICK_STUDIO_REFERENCES = 41
private const val PREFERENCES = "studio"
internal const val PANEL_WIDTH = 340
private const val FOCUS_TAB_ALPHA = 0.6f
private const val BUBBLE_WIDTH = 308
internal const val HIDE_BUTTON_DP = 28
private const val BUBBLE_TAIL_DP = 10

internal const val THUMBNAIL_WIDTH = 72
internal const val THUMBNAIL_HEIGHT = 48
private val LEFT_PANELS = setOf("references", "view", "tools", "sticker", "gestures", "history", "versions", "poses", "frames", "corrections")
// The bar button each panel opens from, so a panel opens on the side its button now sits.
internal val PANEL_BUTTONS = mapOf(
    "brushes" to "brushes", "erasers" to "eraser", "layers" to "layers", "references" to "references",
    "view" to "view", "tools" to "tools", "create" to "create", "sticker" to "create", "variants" to "create", "comic" to "create",
    "study" to "study", "artwork" to "artwork", "history" to "artwork", "versions" to "artwork",
    "export" to "export", "settings" to "settings", "gestures" to "settings",
)
internal const val BARS_KEY = "bars"
internal const val PICK_TIP = 45
internal const val SAVE_BRUSH = 50
internal const val PICK_BRUSH_FILE = 51
internal const val PICK_BRUSH_PHOTO = 52
internal const val TAKE_BRUSH_PHOTO = 53
internal const val PICK_LAYER_IMAGE = 46
private const val LIGHT_BALL_SIZE = 176
internal const val POSE_TICK_MS = 200L
internal const val PEEK_SIZE = 60
internal const val PICK_FONT = 48
internal const val PICK_MODEL = 49
internal const val TEXT_FIND_WIDTH = 512
const val BRUSH_TIP_SIZE = 128

class MainActivity : Activity(), ReferenceHost {
    internal lateinit var canvas: CanvasView
    internal lateinit var store: ArtworkStore
    internal lateinit var document: ArtworkDocument
    internal lateinit var companion: CompanionView

    internal val handler = Handler(Looper.getMainLooper())
    internal val saver = Executors.newSingleThreadExecutor()
    internal var figureOverlay: FigureOverlay? = null
    internal var figureWindow: PopupWindow? = null
    internal var figureFace = false
    internal var guideWindowsFollow = false
    internal var figureLandmarks = true
    internal var draggedPoint = -1
    internal var dragSpot = FloatArray(2)
    internal val modelRenderer = Executors.newSingleThreadExecutor()
    internal var modelPreview: ModelPreview? = null
    internal var modelWindow: PopupWindow? = null
    internal var modelShape = 0
    internal var modelPose = 0
    internal var modelMoving = false
    internal val modelView = FloatArray(9)
    internal val modelRequest = AtomicInteger()
    internal var modelShownRequest = 0
    internal var modelLayer = 0
    /** A reference and a figure each keep a layer of their own. */
    internal val modelLayers = IntArray(2)
    internal var modelLast = 0
    private var keptPlan: ScenePlan? = null
    /** What the dice made last, also after closing the app. */
    internal var scenePlan: ScenePlan
        get() = keptPlan ?: ScenePlan.from(preferences.getString("reference", null)).also { keptPlan = it }
        set(value) { keptPlan = value }
    internal val sceneKeeps = BooleanArray(4)
    /** The kind you were on in each group of them. */
    internal val sceneLast = HashMap<Int, Int>()
    /** Seeds you rolled away from, to go back to. */
    internal val sceneRolls = ArrayDeque<List<Int>>()
    internal var modelLive = false
    internal var modelChanges = 0
    internal var modelTouching = false
    internal val modelSettle = Runnable { drawModelLayer() }
    private val analyzer = Executors.newSingleThreadExecutor { work ->
        Thread { Thread.currentThread().priority = Thread.MIN_PRIORITY; work.run() }
    }
    private val savedFiles = HashMap<Int, String>()
    internal val recentColors = ArrayList<Int>()
    internal val chrome = ArrayList<PopupWindow>()
    internal val layerRowIds = HashMap<View, Int>()
    internal var bars = DEFAULT_BARS.map { it.toMutableList() }.toMutableList()
    internal val barButtons = HashMap<String, View>()
    internal val barViews = arrayOfNulls<LinearLayout>(3)
    internal val barWindows = arrayOfNulls<PopupWindow>(3)
    internal var moreWindow: PopupWindow? = null
    internal var barHeight = 0
    internal var pressedKey: String? = null
    internal var pressedView: View? = null
    internal var pressSpot = FloatArray(2)
    internal var liftedKey: String? = null
    internal var dropWindow: PopupWindow? = null
    internal var dropView: InkDrop? = null
    internal var slot: View? = null
    internal var slotBar = -1
    internal var slotIndex = -1
    internal val lift = Runnable { liftBarItem() }
    internal val references = LinkedHashMap<String, ReferenceWindow>()
    internal var companionWindow: PopupWindow? = null
    internal var panel: PopupWindow? = null
    internal var panelKey = ""
    internal var interfaceHidden = false
    private var unsaved = false
    internal var penDown = false
    internal var report: AnalysisReport? = null
    internal var coverNote: Tip? = null
    internal var progress: String? = null
    internal var earlier: ArtSnapshot? = null
    internal var warmup: Warmup? = null
    internal val warmupStrokes = ArrayList<FloatArray>()
    internal val undoneWarmupStrokes = ArrayList<FloatArray>()
    internal var checkingWarmup = false
    internal var warmupBar: PopupWindow? = null
    internal var warmupBarContent: FrameLayout? = null
    internal var warmupLayout = WarmupLayout(0)

    /** A line naming where the sun is, when one sun lights the whole exercise. */
    internal fun sunLine(exercise: Warmup) = singleSun(exercise.kind, warmupLayout)?.let { tr("The sun is at the %1.", tr(it.name)) }
    internal var onionSkin = true
    internal var playingFrame = -1
    internal var playStep = 0
    internal var animationBar: PopupWindow? = null
    internal var animationContent: FrameLayout? = null
    internal val nextFrame = object : Runnable {
        override fun run() {
            if (playingFrame < 0 || isDestroyed) return
            val order = playOrder(document.layers.map { it.hold }, document.playMode)
            playStep += 1
            if (playStep >= order.size) {
                if (document.playMode == PlayMode.ONCE) {
                    stopPlaying()
                    syncLayers(structural = false)
                    refreshAnimationBar()
                    return
                }
                playStep = 0
            }
            playingFrame = order.getOrElse(playStep) { 0 }
            syncLayers(structural = false)
            handler.postDelayed(this, 1000L / document.fps)
        }
    }
    @Volatile internal var latestSnapshot: ArtSnapshot? = null
    internal var earlierLoaded = false
    internal var comparison: String? = null
    internal val shapeHandles = ArrayList<PopupWindow>()
    internal var recentStrip: LinearLayout? = null
    internal var selectionMode = 0
    internal var selectionFeather = 0
    internal var selectionBar: PopupWindow? = null
    internal var sketchBar: PopupWindow? = null
    internal var sketchShape = 1
    internal var sketchTurn: android.animation.ValueAnimator? = null
    internal var lastSelectionTool = SelectionTool.LASSO
    internal val featherRadius = AtomicInteger()
    internal val transformHandles = ArrayList<PopupWindow>()
    internal var distorting = false
    internal var transformCorners: FloatArray? = null
    internal var pickerMode = 0
    private var mixerColors: IntArray? = null
    internal var lightBase = 0
    private var lightMood = 0
    internal var inks: FloatArray? = null
    internal var stickerArt: Bitmap? = null
    internal var stickerAlpha: ByteArray? = null
    @Volatile internal var stickerSmallAlpha: ByteArray? = null
    @Volatile internal var stickerRequest = 0
    internal val stickerWorker = Executors.newSingleThreadExecutor()
    internal var stickerWidth = 0
    internal var stickerHeight = 0
    internal var stickerBorder = 0.35f
    internal var stickerColor = Color.WHITE
    internal var stickerShadow = true
    internal var stickerImage: ImageView? = null
    internal var pickingReferences = false
    internal val pickedReferences = LinkedHashSet<String>()
    internal var pickingLayers = false
    internal var renamingLayer = 0
    internal lateinit var flatWhite: FlatWhiteStore
    internal var pendingFlatWhite = false
    internal var sizeRing: BrushRing? = null
    internal var sizeRingWindow: PopupWindow? = null
    private var focusTab: PopupWindow? = null
    internal var soloRestore: Set<Int>? = null
    internal var soloLayer = 0
    internal var lastTextStyle = TextStyle()
    internal var textDraft: TextDraft? = null
    internal var renameInput: EditText? = null
    internal var layerListScroll = 0
    internal var revealedLayer = 0
    internal var openLayerRow: LayerRowFrame? = null
    internal val pickedLayers = LinkedHashSet<Int>()
    internal var unreadTips = false
    internal var swatch: View? = null

    internal val tools = HashMap<String, ToolSettings>()
    internal val customBrushes = ArrayList<BrushKind>()
    internal var lastBrush = BrushKind.INK
    internal var lastEraser = BrushKind.ERASE_INK
    internal var maxLayers = 12
    internal lateinit var lassoOverlay: LassoOverlay
    internal var lassoWindow: PopupWindow? = null
    internal var pickRing: PopupWindow? = null
    internal var pickView: PickRing? = null
    internal val endPickFlash = Runnable { hidePickRing() }
    internal var hasSelection = false
    internal var tipIndex = 0
    internal var ideaIndex = 0
    internal var matchedFiles: List<File> = emptyList()
    internal var matchedScope = ReferenceScope.NEWEST
    internal var matchedBoards: Map<BoardPurpose, List<String>> = emptyMap()
    internal var referenceFilter = ""
    internal var editingMask = false
    private var previewStale = false
    private var everSaved = false
    private var journalSequence = 1
    private var saveWaitStart = 0L
    private val journalWriter = Executors.newSingleThreadExecutor()
    internal var filter = FILTERS.first()
    internal var filterValues = FloatArray(FILTER_VALUES)
    internal var filterGroup = 0
    internal var curves = List(CURVE_CHANNELS.size) { straightCurve() }
    internal var curveChannel = 0
    internal var layersButton: View? = null
    internal var symmetryHandle: PopupWindow? = null
    internal var liquifyControls: PopupWindow? = null
    internal var liquifyRingWindow: PopupWindow? = null
    internal var liquifyRing: BrushRing? = null
    internal val thumbnails = ReferenceThumbnails()
    internal var peek: CompanionView? = null
    internal var peekFrame: View? = null
    internal var peekWindow: PopupWindow? = null
    internal var peekHands: CompanionHands? = null
    internal var noteOverlay: NoteOverlay? = null
    internal var printWindow: PopupWindow? = null
    internal var printOverlay: PrintGuideOverlay? = null
    internal var noteWindow: PopupWindow? = null
    internal var peekX = 0
    internal var peekY = 0
    internal var hideMotion: ValueAnimator? = null
    internal var companionX = 0
    internal var companionY = 0
    internal var referenceMatch: ReferenceMatch? = null
    internal val referenceCache = java.util.concurrent.ConcurrentHashMap<String, VisualProfile>()
    internal var companionSection = 0
    internal var pendingBrushName = ""
    internal var pendingBrushShape: FloatArray? = null
    internal var adjustment = floatArrayOf(0f, 1f, 0f, 0f, 0f, 0f)
    internal var editingBrush: BrushKind? = null
    internal var draftTip: ByteArray? = null
    internal val figureHandles = ArrayList<PopupWindow>()
    internal var toolsButton: ImageButton? = null
    internal var brushTab: String? = null
    internal var brushPage = 0
    internal var sizeBar: BrushSlider? = null
    internal var opacityBar: BrushSlider? = null
    internal var brushCard: BrushCard? = null
    internal var brushCardWindow: PopupWindow? = null
    internal var brushMarkWindow: PopupWindow? = null
    internal var cardShowsSize = true
    internal val hideBrushCard = Runnable {
        brushCardWindow?.dismiss()
        brushCardWindow = null
        brushMarkWindow?.dismiss()
        brushMarkWindow = null
    }
    internal var brushButton: View? = null
    internal var eraserButton: View? = null
    internal var colorBeforePanel = 0
    internal var colorTab = 0
    internal var transformControls: PopupWindow? = null
    internal var viewMode = 0
    internal var guide = 0
    internal val layerThumbnails = HashMap<Int, ImageView>()
    internal val layerPreviews = HashMap<Int, Bitmap>()
    internal val perspectiveHandles = ArrayList<PopupWindow>()
    internal val perspectiveLog = PerspectiveLog()
    internal val history = EditHistory()
    internal val engineLayers = HashSet<Int>()

    internal val preferences by lazy { getSharedPreferences(PREFERENCES, MODE_PRIVATE) }
    private val saveLater = Runnable { save() }
    /** Where your last stroke ended on screen, for the companion to look at. */
    private var lastStrokeSpot: FloatArray? = null
    internal val nap = Runnable { if (!unreadTips) companion.mood = Mood.NAP }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = ArtworkStore(this)
        warmup = intent.getStringExtra(EXTRA_WARMUP)?.let { name -> WARMUPS.firstOrNull { it.kind.name == name } }
        warmupLayout = WarmupLayout(intent.getIntExtra(EXTRA_SEED, 0), intent.getIntExtra(EXTRA_LEVEL, 2))
        val artworkId = intent.getStringExtra(EXTRA_ARTWORK)
        PendingSaves.await()
        val loaded = artworkId?.let(store::load)
        if (artworkId != null && loaded == null) {
            say(tr("Couldn't open this artwork"), long = true)
            finish()
            return
        }
        val canvasWidth = loaded?.width ?: intent.getIntExtra(EXTRA_WIDTH, DEFAULT_CANVAS_WIDTH)
        val canvasHeight = loaded?.height ?: intent.getIntExtra(EXTRA_HEIGHT, DEFAULT_CANVAS_HEIGHT)
        SlowLog.file = File(filesDir, "slow.log")
        canvas = CanvasView(this, canvasWidth, canvasHeight)
        maxLayers = layerLimit(
            canvasWidth, canvasHeight,
            ActivityManager.MemoryInfo().also { getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.totalMem,
        )
        canvas.pressureGamma = preferences.getFloat("pressureGamma", 0.75f)
        canvas.snapShapes = preferences.getBoolean("snapShapes", true)
        customBrushes.addAll(store.customBrushes())
        loadRecentColors()
        flatWhite = FlatWhiteStore(this, ::flatWhiteChanged).also { it.connect() }
        setContentView(canvas)
        companion = CompanionView(this).apply {
            look = CompanionLook.valueOf(
                preferences.getString("mascot", null) ?: CompanionLook.PAINT_DROP.name,
            )
            bodyColor = canvas.brushColor
        }
        canvas.onStrokeStart = {
            hideShapeHandles()
            penDown = true
            closePanel()
            fadeChrome(0.15f)
            references.values.forEach { it.setDrawing(true) }
            smallView?.setDrawing(true)
            handler.removeCallbacks(saveLater)
            handler.removeCallbacks(nap)
        }
        canvas.onStrokeEnd = {
            penDown = false
            fadeChrome(1f)
            references.values.forEach { it.setDrawing(false) }
            smallView?.setDrawing(false)
            if (companion.mood == Mood.NAP) companion.mood = Mood.IDLE
            lastStrokeSpot?.let { companion.glance(it[0] - companionX - dp(28), it[1] - companionY - dp(28)) }
            handler.postDelayed(nap, NAP_DELAY_MS)
            markUnsaved(strokeOnly = true)
        }
        canvas.onGestureStart = {
            closePanel()
            hideShapeHandles()
        }
        canvas.onShapeSnapped = ::showShapeHandles
        canvas.onTransformMoved = ::moveTransformHandles
        canvas.onViewChanged = {
            positionHandles()
            noteOverlay?.invalidate()
            printOverlay?.invalidate()
            figureOverlay?.invalidate()
            modelPreview?.invalidate()
            correctionOverlay?.invalidate()
            warpOverlay?.invalidate()
            cloneRing?.invalidate()
            canvas.redrawLassoShape()
        }
        canvas.onFillTap = { x, y -> fillAt(x, y) }
        canvas.onQuickMenu = { x, y -> showQuickMenu(x, y) }
        applyAssist()
        canvas.onStrokeCommitted = {
            history.record(Edit.Stroke)
            poseSession?.mark()
        }
        canvas.onStrokeRecord = { brush, samples -> journalStroke(brush, samples) }
        canvas.onSketchDone = ::sketchDone
        canvas.onPenNear = { holdSaveForPen() }
        canvas.onUndoGesture = { undoEdit() }
        canvas.onRedoGesture = { redoEdit() }
        canvas.onCopyMenu = ::showCopyMenu
        canvas.penButtonAction = preferences.getInt("penButton", 0)
        warmup?.let { exercise ->
            canvas.post { if (!isDestroyed) showWarmupBar(exercise) }
            val steps = listOfNotNull(sunLine(exercise), tr(exercise.steps)).joinToString(" ")
            handler.postDelayed({ if (!isDestroyed) say(steps, long = true) }, WARMUP_NOTE_DELAY_MS)
        }
        canvas.onStrokePath = {
            checkPerspective(it)
            if (it.size >= 2) lastStrokeSpot = canvas.canvasToScreen(it[it.size - 2], it[it.size - 1])
            if (warmup != null) {
                warmupStrokes += it
                undoneWarmupStrokes.clear()
            }
        }
                canvas.onToggleInterface = { setFocusMode(!interfaceHidden) }
        canvas.onPickMove = { color, x, y -> showPickRing(color, x, y) }
        canvas.onPickEnd = { hidePickRing() }
        canvas.onLassoMove = { x, y ->
            showLassoOverlay()
            lassoOverlay.add(x, y)
        }
        canvas.onLassoDone = { finishLasso(it) }
        canvas.onLassoShape = { points ->
            showLassoOverlay()
            lassoOverlay.setPoints(points)
        }
        canvas.pickFromLayer = preferences.getBoolean("pickFromLayer", false)
        canvas.lassoShape = runCatching { LassoShape.valueOf(preferences.getString("lassoShape", null) ?: "") }.getOrDefault(LassoShape.FREEHAND)
        canvas.onLassoFill = { path, erase -> finishLassoFill(path, erase) }
        canvas.onLiquifyRing = { x, y, radius -> showLiquifyRing(x, y, radius) }
        canvas.onWandTap = { x, y -> finishWand(x, y) }
        canvas.onGradientMove = { previewGradient(it) }
        canvas.onGradientDone = { finishGradient() }
        lassoOverlay = LassoOverlay(this)
        openDocument(artworkId, loaded, canvasWidth, canvasHeight)
        // Guides first, so the toolbars open above them.
        canvas.post { showPrintGuides() }
        canvas.post { showGuideWindows() }
        canvas.post { showSmallView() }
        canvas.post { showChrome() }
        if (intent.getBooleanExtra(EXTRA_POSES, false)) {
            canvas.post { if (!isDestroyed) togglePanel("poses", ::posesPanel) }
        }
        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_SURPRISE, false)) {
            canvas.post { if (!isDestroyed) surpriseReference() }
        }
        window.insetsController?.apply {
            hide(WindowInsets.Type.systemBars())
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun openDocument(id: String?, loaded: ArtworkDocument?, width: Int, height: Int) {
        if (id == null || loaded == null) {
            val project = intent.getStringExtra(EXTRA_PROJECT).orEmpty()
            val first = LayerInfo(1, tr("Layer %1", 1))
            document = ArtworkDocument(
                UUID.randomUUID().toString(), intent.getStringExtra(EXTRA_NAME)?.ifEmpty { null } ?: tr("Untitled"),
                project, 1, 2, mutableListOf(first),
                width = width, height = height,
                print = PrintSetup.fromJson(intent.getStringExtra(EXTRA_PRINT)?.let(::JSONObject)),
            )
            engineLayers.add(1)
            canvas.act {
                NativeEngine.createLayer(it, 1)
                NativeEngine.setActiveLayer(it, 1)
            }
            warmup?.let { setUpWarmupLayers(it.kind) }
            canvas.acceptsInput = true
            return
        }
        document = loaded
        everSaved = true
        // Keeps how the artwork looked before this sitting, so it can be brought back later.
        if (warmup == null) saver.execute { runCatching { store.saveVersionIfDue(loaded.id) } }
        if (loaded.animation) canvas.post { if (!isDestroyed) showAnimationBar() }
        engineLayers.addAll(loaded.layers.map { it.id })
        engineLayers.addAll(loaded.layers.map { it.maskId }.filter { it != 0 })
        pushPerspective()
        pushFigure()
        pushSymmetry()
        saver.execute {
            for (layer in loaded.layers) {
                val pixels = store.readLayerPixels(loaded, layer.id, layer.file)
                val mask = store.readLayerPixels(loaded, layer.maskId, layer.maskFile)
                // Older artworks move to tiles on their next save, all at once.
                val older = listOf(layer.id, layer.maskId).filter { it != 0 && it !in loaded.tiles }
                layer.file?.let { savedFiles[layer.id] = it }
                layer.maskFile?.let { savedFiles[layer.maskId] = it }
                canvas.act { engine ->
                    NativeEngine.createLayer(engine, layer.id)
                    pixels?.let { NativeEngine.writeLayer(engine, layer.id, it) }
                    if (layer.sketch) loadSketch(engine, loaded, layer.id)
                    if (layer.maskId != 0) {
                        NativeEngine.createLayer(engine, layer.maskId)
                        NativeEngine.setLayerMask(engine, layer.id, layer.maskId, layer.maskEnabled)
                        mask?.let { NativeEngine.writeLayer(engine, layer.maskId, it) }
                    }
                    older.forEach { NativeEngine.markLayerDirty(engine, it) }
                }
            }
            if (loaded.layers.any { it.id !in loaded.tiles }) runOnUiThread { markUnsaved() }
            val shares = animationShares()
            canvas.act { engine ->
                loaded.layers.forEach { applyLayerProperties(engine, it, shares[it.id] ?: 1f) }
                NativeEngine.setActiveLayer(engine, loaded.activeLayer)
            }
            val journal = store.journal(id)
            journalSequence = maxOf(loaded.journalSequence, journal.latest()) + 1
            val recovered = runCatching { journal.read(loaded.journalSequence) }.getOrDefault(emptyList())
            if (recovered.isNotEmpty()) recoverStrokes(recovered)
            runOnUiThread {
                syncAlphaLock()
                canvas.acceptsInput = true
                followLayer()
                canvas.post { restoreReferences() }
            }
        }
    }

    private fun journalStroke(brush: BrushState, samples: FloatArray) {
        val entry = JournalEntry.Stroke(
            paintTarget(), brush.kind.id, brush.diameter, brush.color, brush.opacity, brush.alphaLock,
            brush.pressureGamma, samples,
        )
        writeJournal(entry)
    }

    internal fun writeJournal(entry: JournalEntry) {
        if (warmup != null) return
        val journal = store.journal(document.id)
        val sequence = journalSequence
        journalWriter.execute { runCatching { journal.append(sequence, entry) } }
    }

    /** Redraws strokes that finished after the last save, as they were before a crash. */
    private fun recoverStrokes(entries: List<JournalEntry>) {
        val brushes = BrushKind.entries + customBrushes
        val identity = FloatArray(16).also { android.opengl.Matrix.setIdentityM(it, 0) }
        val view = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        val active = document.activeLayer
        val known = engineLayers.toSet()
        // The shape, paper, and wetness you set for each brush are part of how its strokes looked.
        entries.filterIsInstance<JournalEntry.Stroke>().map { it.brushId }.distinct()
            .mapNotNull { BrushKind.find(it, brushes) }.forEach(::applyShape)
        val tips = HashMap(canvas.shapeTips)
        val follows = HashMap(canvas.followChoices)
        val surfaces = HashMap(canvas.surfaces)
        canvas.act { engine ->
            entries.forEach { entry ->
                when (entry) {
                    is JournalEntry.Stroke -> if (entry.target in known) {
                        val kind = BrushKind.find(entry.brushId, brushes) ?: BrushKind.INK
                        NativeEngine.setActiveLayer(engine, entry.target)
                        beginEngineStroke(
                            engine,
                            BrushState(
                                kind, entry.diameter, entry.color, entry.opacity, entry.alphaLock, entry.pressureGamma,
                                tip = tips[kind.id], follow = follows[kind.id], surface = surfaces[kind.id] ?: kind.surface,
                            ),
                        )
                        NativeEngine.drawFront(engine, identity, view, 16, 16, entry.samples, FloatArray(0), true)
                    }
                    is JournalEntry.Fill -> if (entry.target in known) {
                        NativeEngine.setActiveLayer(engine, entry.target)
                        NativeEngine.fillAt(
                            engine, entry.x, entry.y,
                            Color.red(entry.color) / 255f, Color.green(entry.color) / 255f, Color.blue(entry.color) / 255f,
                        )
                    }
                    is JournalEntry.ShapeFill -> if (entry.target in known) {
                        NativeEngine.setActiveLayer(engine, entry.target)
                        NativeEngine.fillPolygon(
                            engine, entry.path,
                            Color.red(entry.color) / 255f, Color.green(entry.color) / 255f, Color.blue(entry.color) / 255f,
                            entry.opacity, entry.erase, entry.alphaLock,
                        )
                    }
                    JournalEntry.Undo -> NativeEngine.undo(engine)
                    JournalEntry.Redo -> NativeEngine.redo(engine)
                }
            }
            NativeEngine.setActiveLayer(engine, active)
        }
        fun target(entry: JournalEntry) = when (entry) {
            is JournalEntry.Stroke -> entry.target
            is JournalEntry.Fill -> entry.target
            is JournalEntry.ShapeFill -> entry.target
            else -> null
        }
        val strokes = entries.filter { target(it) in known }
        runOnUiThread {
            entries.forEach { entry ->
                when (entry) {
                    JournalEntry.Undo -> history.undo()
                    JournalEntry.Redo -> history.redo()
                    else -> if (target(entry) in known) history.record(Edit.Stroke)
                }
            }
            markUnsaved()
            say(tr("Recovered %1 strokes from your last session", strokes.size), long = true)
        }
    }

    /** Waits while the pen is near the screen, so a save doesn't land as the next stroke starts. */
    private fun holdSaveForPen() {
        if (!unsaved || !handler.hasCallbacks(saveLater)) return
        val now = SystemClock.elapsedRealtime()
        if (saveWaitStart == 0L) saveWaitStart = now
        if (now - saveWaitStart > PEN_NEAR_LIMIT_MS) return
        handler.removeCallbacks(saveLater)
        handler.postDelayed(saveLater, AUTOSAVE_DELAY_MS)
    }

    /** [share] fades a layer that's an animation frame other than the current one. */
    internal fun applyLayerProperties(engine: Long, layer: LayerInfo, share: Float = 1f) {
        val group = document.groups.firstOrNull { it.id == layer.groupId }
        NativeEngine.setLayerProperties(
            engine, layer.id,
            layer.opacity * (group?.opacity ?: 1f) * share,
            layer.visible && group?.visible != false && share > 0f,
            layer.blend, layer.clip,
        )
        NativeEngine.setLayerMask(engine, layer.id, layer.maskId, layer.maskEnabled)
        val adjust = layer.adjust
        val color = adjust?.color ?: 0
        NativeEngine.setLayerAdjustment(
            engine, layer.id, adjust?.kind ?: 0, adjust?.values?.toFloatArray() ?: FloatArray(0),
            floatArrayOf(Color.red(color) / 255f, Color.green(color) / 255f, Color.blue(color) / 255f), adjust?.table(),
        )
    }

    internal var smallView: SmallView? = null

    /** Reads the drawing back at the small view's size, once the pen is up. */
    private val refreshSmallView: Runnable = object : Runnable {
        override fun run() {
            val view = smallView ?: return
            if (penDown) {
                handler.postDelayed(this, SMALL_VIEW_DELAY_MS)
                return
            }
            canvas.snapshot { engine ->
                // Read larger and averaged down, so thin lines stay whole.
                val wide = view.width * SmallView.OVERSAMPLE
                val tall = view.height * SmallView.OVERSAMPLE
                val pixels = ArtworkStore.pixelBuffer(wide, tall)
                NativeEngine.readComposite(engine, wide, tall, pixels)
                analyzer.execute {
                    val small = averagedDown(pixels, view.width, view.height, SmallView.OVERSAMPLE)
                    runOnUiThread { if (smallView === view) view.update(small) }
                }
            }
        }
    }

    /** Puts the small view up again if it was left on. Warm-ups keep the page clear. */
    private fun showSmallView() {
        smallView?.dismiss()
        smallView = null
        if (isDestroyed || warmup != null || !preferences.getBoolean(SmallView.SHOWN_KEY, false)) return
        smallView = SmallView(this, canvas, preferences, document.width, document.height).also { it.show() }
        refreshSmallView.run()
    }

    internal fun toggleSmallView() {
        preferences.edit().putBoolean(SmallView.SHOWN_KEY, smallView == null).apply()
        showSmallView()
    }

    /** Strokes wait longer, since the journal already protects them. */
    internal fun markUnsaved(strokeOnly: Boolean = false) {
        unsaved = true
        previewStale = true
        if (smallView != null) {
            handler.removeCallbacks(refreshSmallView)
            handler.postDelayed(refreshSmallView, SMALL_VIEW_DELAY_MS)
        }
        handler.removeCallbacks(saveLater)
        handler.postDelayed(saveLater, if (strokeOnly && everSaved) STROKE_SAVE_DELAY_MS else AUTOSAVE_DELAY_MS)
    }

    /** Saves changes. [withPreview] adds the sharp image used on sheets, and [then] runs afterward. */
    internal fun save(withPreview: Boolean = false, then: (() -> Unit)? = null) {
        handler.removeCallbacks(saveLater)
        // A warm-up is only practice, so it never reaches the library.
        if (warmup != null) {
            then?.let { saver.execute(it) }
            return
        }
        if (!unsaved && !withPreview) {
            then?.let { saver.execute(it) }
            return
        }
        if (penDown && then == null) {
            handler.postDelayed(saveLater, AUTOSAVE_DELAY_MS)
            return
        }
        if (withPreview) previewStale = false
        saveWaitStart = 0L
        val included = journalSequence++
        PendingSaves.started()
        unsaved = false
        val target = document
        val layers = target.layers.map { it.copy() }
        val active = target.activeLayer
        val nextId = target.nextLayerId
        val groups = target.groups.map { it.copy() }
        val nextGroup = target.nextGroupId
        val referenceSet = referenceChoice()
        if (!interfaceHidden) companion.mood = Mood.THINKING
        canvas.snapshot { engine ->
            val pixels = HashMap<Int, LayerRegion>()
            for (id in layers.flatMap { listOf(it.id, it.maskId) }) {
                if (id == 0) continue
                val changed = NativeEngine.takeLayerDirty(engine, id) ?: continue
                val area = alignToTiles(changed, target.width, target.height)
                val buffer = ArtworkStore.pixelBuffer(area[2] - area[0], area[3] - area[1])
                NativeEngine.readLayerRegion(engine, id, area[0], area[1], area[2], area[3], buffer)
                pixels[id] = LayerRegion(area[0], area[1], area[2] - area[0], area[3] - area[1], buffer)
            }
            val sketches = layers.filter { it.sketch }.associate { it.id to NativeEngine.readSketch(engine, it.id) }
            val thumbnail = ArtworkStore.pixelBuffer(ArtworkStore.THUMBNAIL_WIDTH, target.thumbnailHeight)
            NativeEngine.readComposite(engine, ArtworkStore.THUMBNAIL_WIDTH, target.thumbnailHeight, thumbnail)
            val preview = if (withPreview) {
                val height = ArtworkStore.previewHeight(target.width, target.height)
                ArtworkStore.pixelBuffer(ArtworkStore.PREVIEW_WIDTH, height).also {
                    NativeEngine.readComposite(engine, ArtworkStore.PREVIEW_WIDTH, height, it)
                }
            } else {
                null
            }
            saver.execute {
                layers.forEach {
                    it.file = savedFiles[it.id]
                    it.maskFile = savedFiles[it.maskId]
                }
                runCatching {
                    store.save(target, ArtworkSnapshot(layers, active, nextId, pixels, thumbnail, groups, nextGroup, preview, included, sketches))
                    everSaved = true
                    val journal = store.journal(target.id)
                    journalWriter.execute { journal.clear(included) }
                    store.addTimelapseFrame(target.id, thumbnail, target.thumbnailHeight)
                    layers.forEach { layer ->
                        layer.file?.let { savedFiles[layer.id] = it }
                        layer.maskFile?.let { savedFiles[layer.maskId] = it }
                    }
                }.onFailure {
                    // Those changes never reached disk, so the next save has to include them.
                    canvas.snapshot { engine -> pixels.keys.forEach { NativeEngine.markLayerDirty(engine, it) } }
                    runOnUiThread {
                        unsaved = true
                        say(tr("Couldn't save your artwork"), long = true)
                    }
                }
                PendingSaves.finished()
                then?.invoke()
                val snapshot = java.nio.ByteBuffer.allocateDirect(thumbnail.capacity()).put(thumbnail.duplicate().apply { rewind() })
                analyzer.execute { analyze(snapshot, referenceSet) }
            }
        }
    }

    /** The images the companion compares with, and why those were chosen. */
    private fun referenceChoice(): Pair<List<File>, AspectChoice> {
        val all = store.references(document.projectId)
        val project = document.projectId
        val choice = aspectReferences(
            all.map { it.name }, references.keys, store.referenceNotes(project), store.boardPurposes(project), document.followedBoards.toSet(),
        )
        val byName = all.associateBy { it.name }
        return choice.names.map(byName::getValue) to choice
    }

    /** Shortcuts for a keyboard paired with the tablet. Text fields keep their keys. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (currentFocus is EditText || canvas.transformMode) return super.onKeyDown(keyCode, event)
        val command = event.isCtrlPressed || event.isMetaPressed
        when {
            command && keyCode == KeyEvent.KEYCODE_Z && event.isShiftPressed -> redoEdit()
            command && keyCode == KeyEvent.KEYCODE_Z -> undoEdit()
            command && keyCode == KeyEvent.KEYCODE_Y -> redoEdit()
            command -> return super.onKeyDown(keyCode, event)
            keyCode == KeyEvent.KEYCODE_B -> {
                closePanel()
                selectTool(lastBrush)
            }
            keyCode == KeyEvent.KEYCODE_E -> {
                closePanel()
                selectTool(lastEraser)
            }
            keyCode == KeyEvent.KEYCODE_LEFT_BRACKET -> resizeBrush(1f / KEY_SIZE_STEP)
            keyCode == KeyEvent.KEYCODE_RIGHT_BRACKET -> resizeBrush(KEY_SIZE_STEP)
            keyCode == KeyEvent.KEYCODE_TAB -> canvas.onToggleInterface()
            keyCode == KeyEvent.KEYCODE_Q -> showQuickMenu(canvas.width / 2f, canvas.height / 2f)
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    internal val hideSizeRing = Runnable {
        sizeRingWindow?.dismiss()
        sizeRingWindow = null
        sizeRing = null
    }

    /** Hides everything but the canvas, with a small tab to bring the tools back. */
    internal fun setFocusMode(on: Boolean) {
        interfaceHidden = on
        fadeChrome(if (on) 0f else 1f)
        closePanel()
        focusTab?.dismiss()
        focusTab = null
        if (!on || isDestroyed) return
        val tab = pill().apply {
            alpha = FOCUS_TAB_ALPHA
            addView(iconButton(R.drawable.ic_view, tr("Show the tools")) { setFocusMode(false) }.apply { tooltipText = tr("Show the tools") })
        }
        focusTab = PopupWindow(tab, -2, -2).apply {
            isClippingEnabled = false
            showAtLocation(canvas, Gravity.TOP or Gravity.END, dp(12), dp(12))
        }
    }

    /** The comparison on screen, so it closes with the studio. */
    internal var comparing: android.app.Dialog? = null

    internal var correctionWindow: PopupWindow? = null
    internal var correctionOverlay: CorrectionOverlay? = null

    private fun fadeChrome(alpha: Float) {
        if (interfaceHidden && alpha > 0f) return
        if (alpha < 1f) hideBrushCard.run()
        companion.still = alpha == 0f
        peek?.still = alpha == 0f
        (chrome + listOfNotNull(companionWindow, sketchBar)).forEach {
            it.contentView.animate().alpha(alpha).setDuration(120).start()
        }
    }

    private fun currentTip(): Tip? {
        val tips = companionTips()
        return tips.getOrNull(tipIndex.mod(max(tips.size, 1)))
    }

    internal fun togglePanel(key: String, content: () -> View) {
        val reopen = panelKey != key || panel?.isShowing != true
        closePanel()
        if (!reopen) return
        showPanel(key, content())
        if (key != "companion") panel?.contentView?.let(::unfold)
    }

    /** A panel grows softly out of the corner its button is in. */
    private fun unfold(body: View) {
        val window = panel ?: return
        val spot = IntArray(2)
        body.alpha = 0f
        body.post {
            body.getLocationOnScreen(spot)
            body.pivotX = if (spot[0] + window.width / 2 < canvas.width / 2) 0f else window.width.toFloat()
            body.pivotY = 0f
            body.scaleX = 0.96f
            body.scaleY = 0.96f
            body.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(PANEL_OPEN_MS)
                .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        }
    }

    internal fun showPanel(key: String, content: View) {
        val panelWidth = dp(if (key == "companion") BUBBLE_WIDTH else PANEL_WIDTH)
        val padding = dp(if (key == "companion") 10 else 14)
        val body = ScrollView(this).apply {
            background = rounded(SURFACE, 16)
            setPadding(padding, padding, padding, padding)
            addView(content)
        }
        showNoteMarks(
            when {
                key != "companion" -> emptyList()
                warmup != null && lastWarmupNote != null -> lastWarmupMarks
                else -> currentTip()?.marks.orEmpty()
            },
        )
        val window = PopupWindow(body, panelWidth, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            isClippingEnabled = true
        }
        val leftSide = PANEL_BUTTONS[key]?.let { button ->
            val bar = bars.indexOfFirst { button in it }
            if (bar == MORE_BAR) bars.indexOfFirst { "more" in it } != 1 else bar != 1
        } ?: (key in LEFT_PANELS)
        val side = if (leftSide) Gravity.START else Gravity.END
        window.height = panelHeight(body, panelWidth)
        if (key == "companion") {
            // The bubble grows a tail toward the companion, so the note visibly comes from it.
            val tail = dp(BUBBLE_TAIL_DP)
            val spot = bubbleSpot(panelWidth + tail, window.height)
            val tailLeft = spot[0] > companionX
            val tailY = companionY + dp(28) - spot[1].toFloat()
            body.background = SpeechBubble(SURFACE, dp(16).toFloat(), tail.toFloat(), tailLeft, tailY)
            body.setPadding(padding + if (tailLeft) tail else 0, padding, padding + if (tailLeft) 0 else tail, padding)
            window.width = panelWidth + tail
            window.showAtLocation(canvas, Gravity.NO_GRAVITY, spot[0], spot[1])
        } else {
            window.showAtLocation(canvas, Gravity.TOP or side, dp(12), dp(68))
        }
        panel = window
        panelKey = key
        if (key == "view") showViewHandles()
        markBars()
    }

    internal fun panelHeight(body: View, width: Int): Int {
        body.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.UNSPECIFIED,
        )
        return minOf(dp(600), canvas.height - dp(84), body.measuredHeight)
    }

    internal fun showViewHandles() {
        showHandles()
        showFigureHandles()
        showSymmetryHandle()
    }

    internal fun closePanel() {
        if (panelKey == "layers") finishRename()
        // Opening the panel again brings the layer you're on into view.
        revealedLayer = 0
        hideHandles()
        if (panelKey == "adjust") canvas.act { NativeEngine.setAdjustment(it, false, FloatArray(6)) }
        if (panelKey == "filter") stopPlacingFilter()
        if (panelKey == "filter") canvas.act { NativeEngine.setFilter(it, false, 0, FloatArray(FILTER_VALUES), FloatArray(3)) }
        if (panelKey == "color") rememberColor()
        if (panelKey == "figure") stopEditingFigure()
        if (panelKey == "corrections") {
            canvas.guideTouch = null
            canvas.post { showCorrections() }
        }
        if (panelKey == "model") hideModel()
        panel?.dismiss()
        panel = null
        panelKey = ""
        showNoteMarks(emptyList())
        markBars()
    }

    internal fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    internal fun LinearLayout.gapped(view: View) {
        addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    private fun changeSurface(kind: BrushKind, change: (BrushSurface) -> BrushSurface) {
        preferences.edit().putString("surface-${kind.id}", change(canvas.surfaces[kind.id] ?: kind.surface).text()).apply()
        applyShape(kind)
    }

    /** The outline of the brush you're on: its tip, how that turns, its edge, and its ends. */
    internal fun LinearLayout.brushShape(active: BrushKind) {
        gapped(label(tr(active.label), 13f))
        gapped(shapeRow(active))
        val follows = canvas.followChoices[active.id] ?: active.followStroke
        gapped(
            segmented(listOf(tr("Turn with the pen"), tr("Turn with the stroke")), if (follows) 1 else 0) {
                preferences.edit().putBoolean("follow-${active.id}", it == 1).apply()
                applyShape(active)
            },
        )
        val surface = canvas.surfaces[active.id] ?: active.surface
        addView(toolSlider(tr("Edge: from clean to rough"), (surface.rough * 100).roundToInt()) { value ->
            changeSurface(active) { it.copy(rough = value / 100f) }
        })
        if (active.mode == BrushMode.PAINT) {
            addView(toolSlider(tr("Point: thins the ends of the stroke"), (canvas.brushTaper * 100).roundToInt()) {
                canvas.brushTaper = it / 100f
                preferences.edit().putFloat("taper-${active.id}", canvas.brushTaper).apply()
            })
        }
    }

    /** What fills the brush's strokes: the surface they catch on, wetness, and color variety. */
    internal fun LinearLayout.brushTexture(active: BrushKind) {
        gapped(label(tr(active.label), 13f))
        val surface = canvas.surfaces[active.id] ?: active.surface
        gapped(
            pictureGrid(if (active.ownPaper != null) PAPERS + "Photo" else PAPERS, surface.paper, 40, { NativeEngine.paperSwatch(it, dp(40), active.ownPaper) }) { paper ->
                changeSurface(active) { it.copy(paper = paper) }
                rerender("brushes", ::brushPanel)
            },
        )
        if (surface.paper > 0) {
            addView(toolSlider(tr("Grain: press harder to fill it in"), (surface.depth * 100).roundToInt()) { value ->
                changeSurface(active) { it.copy(depth = value / 100f) }
            })
            addView(toolSlider(tr("Grain size"), ((surface.scale - SMALLEST_GRAIN) / (BIGGEST_GRAIN - SMALLEST_GRAIN) * 100).roundToInt()) { value ->
                changeSurface(active) { it.copy(scale = SMALLEST_GRAIN + (BIGGEST_GRAIN - SMALLEST_GRAIN) * value / 100f) }
            })
        }
        if (active.sketch >= 0) {
            addView(toolSlider(tr("Edge: from clean to rough"), (surface.rough * 100).roundToInt()) { value ->
                changeSurface(active) { it.copy(rough = value / 100f) }
            })
            return
        }
        if (active.mode == BrushMode.PAINT && !active.isEraser) {
            addView(toolSlider(tr("Wet: mixes with the paint under it"), (surface.wet * 100).roundToInt()) { value ->
                changeSurface(active) { it.copy(wet = value / 100f) }
            })
        }
        gapped(varietyRow(active))
    }

    /** How the brush you're on answers your hand: steadiness, speed, tilt, and pressure. */
    internal fun LinearLayout.brushFeel(active: BrushKind) {
        gapped(label(tr(active.label), 13f))
        addView(toolSlider(tr("Stabilizer"), (toolFor(active).stabilizer * 100).roundToInt()) {
            toolFor(active).stabilizer = it / 100f
            canvas.stabilizerStrength = it / 100f
        })
        addView(toolSlider(tr("Speed: faster strokes get thinner"), (canvas.speedDynamics * 100).roundToInt()) {
            canvas.speedDynamics = it / 100f
            preferences.edit().putFloat("speed-${active.id}", canvas.speedDynamics).apply()
        })
        addView(toolSlider(tr("Tilt: leaning the pen widens the mark"), (canvas.tiltAmount * 100).roundToInt()) {
            canvas.tiltAmount = it / 100f
            preferences.edit().putFloat("tilt-${active.id}", canvas.tiltAmount).apply()
        })
        gapped(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(label(tr("Pressure curve"), 12f, MUTED_TEXT), LinearLayout.LayoutParams(0, -2, 1f))
                addView(
                    smallChip(tr("Reset")) {
                        preferences.edit().remove("pcurve-${active.id}").remove("pressure-${active.id}").apply()
                        canvas.pressureCurve = curveTable(pressurePoints(active))
                        rerender("brushes", ::brushPanel)
                    },
                )
            },
        )
        val points = pressurePoints(active)
        addView(
            CurvesEditor(context, points, ACCENT) {
                canvas.pressureCurve = curveTable(points)
                preferences.edit().putString("pcurve-${active.id}", curveText(points)).apply()
            },
            LinearLayout.LayoutParams(dp(180), -2).apply { gravity = Gravity.CENTER_HORIZONTAL },
        )
        gapped(label(tr("Up from the middle: light touches paint fuller. Down: you press harder for the same mark."), 12f, MUTED_TEXT))
        gapped(label(tr("Snap shapes"), 12f, MUTED_TEXT))
        addView(
            segmented(listOf(tr("Off"), tr("On")), if (canvas.snapShapes) 1 else 0) {
                canvas.snapShapes = it == 1
                preferences.edit().putBoolean("snapShapes", canvas.snapShapes).apply()
                rerender("brushes", ::brushPanel)
            },
        )
        gapped(label(tr("Hold at the end of a stroke for a clean line, ellipse, or box."), 12f, MUTED_TEXT))
        gapped(
            wrapRow(
                buildList {
                    add(smallChip(tr("Export")) { exportBrush(active) })
                    add(smallChip(tr("Import")) { importBrush() })
                    if (active.custom) {
                        add(smallChip(tr("Edit")) { openBrushEditor(active) })
                        add(smallChip(tr("Delete")) { deleteBrush(active) })
                    }
                },
            ),
        )
    }

    private fun LinearLayout.addTool(kind: BrushKind, icon: Int, detail: String, index: Int) {
        addView(
            toolCard(icon, tr(kind.label), detail, canvas.brushKind === kind) {
                canvas.selectionTool = SelectionTool.NONE
                selectTool(kind)
                closePanel()
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { if (index > 0) marginStart = dp(6) },
        )
    }

    internal var exportingBrush: BrushKind? = null
    /** The brush being made from a photo, while its panel is open. */
    internal var photoBrush: PhotoBrush? = null

    internal val pickRingShowing get() = pickRing != null
    internal val stickerReady get() = stickerAlpha != null
    internal val companionLook get() = companion.look

    /** Keeps what you can do with a selection at hand, under the canvas, while there is one. */
    internal val selectionBarShown get() = selectionBar?.isShowing == true

    internal val canvasForTest get() = canvas

    internal val modelShapes = listOf(
        Triple(0, R.drawable.ic_figure, "Figure"), Triple(1, R.drawable.ic_head, "Head"),
        Triple(6, R.drawable.ic_hand, "Hand"), Triple(2, R.drawable.ic_cube, "Box"),
        Triple(3, R.drawable.ic_sphere, "Sphere"), Triple(4, R.drawable.ic_cylinder, "Cylinder"),
        Triple(7, R.drawable.ic_cone, "Cone"), Triple(5, R.drawable.ic_model_file, "Your model"),
    )

    /** Whose body the figure, head, and hand are, 0 a woman's or 1 a man's, and how the hand is posed. */
    internal var modelBody = 0
    internal var modelHand = 0

    internal val modelSheets = mutableMapOf<Int, Bitmap>()

    /** Dots on the figure's joints, to pose it by hand. */
    internal var modelPosing = false
    internal var modelJoint = -1

    /** A pose of your own, as the engine keeps it, while modelPose is -1. */
    @Volatile internal var modelCustom: FloatArray? = null
    internal val jointDrag = java.util.concurrent.atomic.AtomicReference<FloatArray?>()

    internal var warpOverlay: WarpOverlay? = null
    internal var warpWindow: PopupWindow? = null
    internal var warpBar: PopupWindow? = null
    internal val warpValues = FloatArray(36)  // The box, left, top, right, bottom, then 16 points.

    internal var copyWindow: PopupWindow? = null
    internal var clipboardFull = false

    internal var cloneWindow: PopupWindow? = null
    internal var cloneRing: CloneRing? = null

    internal var quickWindow: PopupWindow? = null
    internal var opacityWindow: PopupWindow? = null

    /** Whatever was following touches before the filters opened, such as the clone ring. */
    internal var touchBeforeFilter: ((MotionEvent) -> Boolean)? = null

    internal fun fillAt(x: Int, y: Int) {
        val color = canvas.brushColor
        val target = paintTarget()
        canvas.act { engine ->
            val changed = NativeEngine.fillAt(
                engine, x, y, Color.red(color) / 255f, Color.green(color) / 255f, Color.blue(color) / 255f,
            )
            if (changed) {
                runOnUiThread {
                    history.record(Edit.Stroke)
                    writeJournal(JournalEntry.Fill(target, x, y, color))
                    markUnsaved()
                }
            }
        }
    }

    internal fun eraserPanel() = column().apply {
        addView(label(tr("Erasers"), 16f))
        gapped(toolGrid(BrushKind.entries.filter { it.isEraser }, TEXT_COLOR))
        gapped(label(tr("Every brush shape can erase, and each one remembers its own size and opacity."), 13f, MUTED_TEXT))
        gapped(
            wrapRow(
                listOf(
                    smallChip(tr("Erase with any brush")) {
                        closePanel()
                        showPanel("eraser", brushPicker(tr("Erase with any brush"), BrushKind::erasing))
                    },
                ),
            ),
        )
    }

    private var pickerTab = ""

    /** Every brush, by family, to use as something else: an eraser or a smudge, with its texture. */
    internal fun brushPicker(title: String, derive: (BrushKind) -> BrushKind): View = column().apply {
        addView(label(title, 16f))
        val families = BrushKind.BRUSH_FAMILIES.map { tr(it.first) to it.second } +
            if (customBrushes.isEmpty()) emptyList() else listOf(tr("Mine") to customBrushes.toList())
        val index = families.indexOfFirst { it.first == pickerTab }.coerceAtLeast(0)
        val grid = FrameLayout(context)
        fun show(at: Int) {
            pickerTab = families[at].first
            grid.removeAllViews()
            grid.addView(toolGrid(families[at].second.map(derive), TEXT_COLOR))
        }
        gapped(segmented(families.map { it.first }, index) { show(it) })
        gapped(grid)
        show(index)
    }

    /** Two paints and everything between them, mixed as pigment, with tints above and shades below. */
    internal fun LinearLayout.colorMixer() {
        val paints = mixerColors ?: intArrayOf(canvas.brushColor, recentColors.firstOrNull { it != canvas.brushColor } ?: 0xFFF2C230.toInt())
        mixerColors = paints
        gapped(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                paints.forEachIndexed { index, paint ->
                    if (index == 1) addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
                    addView(
                        View(context).apply {
                            background = rounded(paint, 24).apply { setStroke(dp(2), TEXT_COLOR) }
                            contentDescription = tr("Put your color here")
                            setOnClickListener {
                                paints[index] = canvas.brushColor
                                rerender("color", ::colorPanel)
                            }
                        },
                        LinearLayout.LayoutParams(dp(48), dp(48)),
                    )
                }
            },
        )
        mixGrid(paints[0], paints[1]).forEachIndexed { index, row -> gapped(swatchRow(row, if (index == 1) 44 else 28)) }
        gapped(label(tr("These mix like paint: blue and yellow make green. Tap a circle to put your color in it, and a square to use it."), 12f, MUTED_TEXT))
    }

    /** Your color lit: its highlight, light, halftone, and shadows under six kinds of light. */
    internal fun LinearLayout.colorInLight() {
        if (lightBase == 0) lightBase = canvas.brushColor
        val mood = LIGHT_MOODS[lightMood]
        gapped(
            tileGrid(
                LIGHT_MOODS.mapIndexed { index, choice ->
                    smallChip(tr(choice.name), index == lightMood) {
                        lightMood = index
                        rerender("color", ::colorPanel)
                    }
                },
                columns = 3,
            ),
        )
        val steps = lightSteps(lightBase, mood)
        gapped(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                val ball = Bitmap.createBitmap(lightBall(lightBase, mood, LIGHT_BALL_SIZE), LIGHT_BALL_SIZE, LIGHT_BALL_SIZE, Bitmap.Config.ARGB_8888)
                addView(
                    ImageView(context).apply {
                        setImageBitmap(ball)
                        background = rounded(SURFACE_RAISED, 12)
                        clipToOutline = true
                        contentDescription = tr("A ball of your color in this light")
                    },
                    LinearLayout.LayoutParams(dp(132), dp(132)),
                )
                addView(
                    column().apply {
                        steps.forEachIndexed { index, color ->
                            addView(
                                LinearLayout(context).apply {
                                    gravity = Gravity.CENTER_VERTICAL
                                    contentDescription = tr(LIGHT_STEPS[index])
                                    setOnClickListener {
                                        setColor(color)
                                        rerender("color", ::colorPanel)
                                    }
                                    addView(
                                        View(context).apply {
                                            background = if (color == canvas.brushColor) swatchBackground(color) else rounded(color, 6)
                                        },
                                        LinearLayout.LayoutParams(dp(40), dp(20)),
                                    )
                                    addView(label(tr(LIGHT_STEPS[index]), 12f), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
                                },
                                LinearLayout.LayoutParams(-1, dp(24)),
                            )
                        }
                    },
                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) },
                )
            },
        )
        gapped(label(tr(mood.about), 12f, MUTED_TEXT))
        gapped(
            wrapRow(
                listOf(
                    smallChip(tr("Light my color")) {
                        lightBase = canvas.brushColor
                        rerender("color", ::colorPanel)
                    },
                    smallChip(tr("Save as palette")) {
                        store.addPalette(tr(mood.name), listOf(lightBase) + steps)
                        say(tr("Saved in Palettes"))
                    },
                ),
            ),
        )
    }

    internal val renameField get() = renameInput

    internal val pickedForTest get() = pickedLayers.toSet()

    internal val layerSlots get() = document.layers.size + document.layers.count { it.maskId != 0 }

    internal val documentForTest get() = document
    internal val smallViewShownForTest get() = smallView != null
    internal fun closePanelForTest() = closePanel()
    internal val layerCount get() = document.layers.size
    internal val layerOrder get() = document.layers.map { it.id }
    internal val guideBody get() = document.body
    internal fun hideLayerForTest(index: Int) {
        editLayers(structural = false) { document.layers[index].visible = false }
    }
    internal val artworkId get() = document.id

    internal fun openActionsAndVariants() {
        showPanel("create", createPanel())
        closePanel()
        showPanel("variants", variantsPanel())
    }

    internal fun exportDesignSheet() = exportSheet()

    internal fun exportThumbnailFrames() = exportFrames()

    internal fun setBrushSize(diameter: Float) {
        canvas.brushDiameter = diameter
    }
    internal fun canvasToScreen(x: Float, y: Float) = canvas.canvasToScreen(x, y)

    /** The most see-through spot in a small copy of the canvas, from 0 to 255. */
    internal fun canvasOpacityForTest(done: (Int) -> Unit) {
        canvas.snapshot { engine ->
            val pixels = ArtworkStore.pixelBuffer(64, 64)
            NativeEngine.readComposite(engine, 64, 64, pixels)
            var lowest = 255
            for (index in 0 until 64 * 64) lowest = min(lowest, pixels.get(index * 4 + 3).toInt() and 0xFF)
            done(lowest)
        }
    }
    internal fun symmetryScreenX() = symmetrySpot()[0] + dp(18).toFloat()
    internal val currentColor get() = canvas.brushColor

    internal val practice by lazy { Practice(preferences) }

    @Volatile internal var lastWarmupNote: String? = null
    internal var warmupScore: Int? = null
    internal var scoreBefore = 0
    internal var lastWarmupMarks: List<NoteMark> = emptyList()

    internal var poseSubject = 0
    internal var poseSeconds = 60
    internal var poseLayers = true
    internal var poseSession: PoseSession? = null
    internal var poseWindow: PopupWindow? = null
    internal var poseImage: ImageView? = null
    internal var poseClock: android.widget.TextView? = null
    internal var poseBar: android.widget.ProgressBar? = null

    internal val poseTick = object : Runnable {
        override fun run() {
            val session = poseSession ?: return
            session.tick(android.os.SystemClock.elapsedRealtime())
            showPoseClock(session)
            // The pose waits for the pen, so a stroke is never cut in two.
            if (session.finished && !penDown) nextPose()
            handler.postDelayed(this, POSE_TICK_MS)
        }
    }

    internal fun setLanguage(language: Language) {
        if (language == I18n.language) return
        (application as CappuccinoApp).saveLanguage(language)
        save()
        startActivity(
            Intent(this, GalleryActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }

    /** What the companion uses this board for, and whether this artwork follows it. */
    internal fun LinearLayout.boardControls(board: String) {
        val project = document.projectId
        val uses = store.boardPurposes(project)[board].orEmpty()
        gapped(label(tr("Your companion reads this block for"), 12f, MUTED_TEXT))
        gapped(
            wrapRow(
                BoardPurpose.entries.map { purpose ->
                    smallChip(tr(purpose.label), purpose in uses) {
                        val next = when {
                            purpose in uses -> uses - purpose
                            purpose == BoardPurpose.INSPIRATION -> setOf(purpose)
                            else -> uses - BoardPurpose.INSPIRATION + purpose
                        }
                        store.setBoardPurposes(project, board, next)
                        markUnsaved()
                        rerender("references", ::referencesPanel)
                    }
                },
            ),
        )
        val following = board in document.followedBoards
        gapped(
            wrapRow(
                listOf(
                    smallChip(tr("Only for this artwork"), following) {
                        document.followedBoards = if (following) document.followedBoards - board else document.followedBoards + board
                        markUnsaved()
                        rerender("references", ::referencesPanel)
                    },
                ),
            ),
        )
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK_LAYER_IMAGE) {
            if (resultCode == RESULT_OK) data?.data?.let(::importLayerImage)
            return
        }
        if (requestCode == PICK_MODEL) {
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null) importModel(uri)
            return
        }
        if (requestCode == PICK_FONT) {
            val draft = textDraft ?: return
            textDraft = null
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null) {
                val key = importFont(this, uri)
                if (key == null) say(tr("Couldn't read this font. Pick a .ttf or .otf file.")) else draft.style = draft.style.copy(font = key)
            }
            showTextSheet(draft)
            return
        }
        if (requestCode == SAVE_BRUSH) {
            val brush = exportingBrush
            exportingBrush = null
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null && brush != null) {
                val saved = runCatching { contentResolver.openOutputStream(uri)!!.use { it.write(brushJson(brush).toByteArray()) } }.isSuccess
                say(if (saved) tr("Brush saved") else tr("Couldn't save this brush"))
            }
            return
        }
        if (requestCode == PICK_BRUSH_PHOTO || requestCode == TAKE_BRUSH_PHOTO) {
            val taken = requestCode == TAKE_BRUSH_PHOTO
            val uri = if (taken) takenPhoto() else data?.data
            if (resultCode == RESULT_OK && uri != null) openPhotoBrush(uri, taken) else if (taken) discardTakenPhoto()
            return
        }
        if (requestCode == PICK_BRUSH_FILE) {
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null) importBrushFile(uri)
            return
        }
        if (requestCode == PICK_TIP && resultCode == RESULT_OK && data?.data != null) {
            val bitmap = contentResolver.openInputStream(data.data!!)?.use(BitmapFactory::decodeStream)
            if (bitmap == null) {
                say(tr("Couldn't read this image"))
                return
            }
            draftTip = tipFrom(bitmap)
            val shape = pendingBrushShape ?: return
            val source = BrushKind(
                editingBrush?.id ?: "draft", pendingBrushName, shape[0], shape[1], shape[2], shape[3],
                shape[4], shape[5], canvas.brushDiameter,
                scatter = shape.getOrElse(6) { 0f }, sizeJitter = shape.getOrElse(7) { 0f },
                angleJitter = shape.getOrElse(8) { 0f }, shadeJitter = shape.getOrElse(9) { 0f },
                hueJitter = shape.getOrElse(10) { 0f }, strokeJitter = shape.getOrElse(11) { 0f },
            )
            closePanel()
            showPanel("brushEditor", brushEditor(source, editingBrush != null))
            return
        }
        if (requestCode != PICK_STUDIO_REFERENCES || resultCode != RESULT_OK || data == null) return
        val single = listOfNotNull(data.data)
        val multiple = data.clipData?.let { clip ->
            (0 until clip.itemCount).map { clip.getItemAt(it).uri }
        }.orEmpty()
        val project = document.projectId
        val block = referenceFilter.takeIf { it.isNotEmpty() && it != STARRED_FILTER }
        saver.execute {
            (multiple.ifEmpty { single }).forEach { uri ->
                runCatching {
                    val added = store.addReference(project, uri)
                    if (added != null && block != null) store.updateReferenceNote(project, added.name) { it.copy(board = block) }
                }
            }
            runOnUiThread {
                closePanel()
                showPanel("references", referencesPanel())
            }
        }
    }

    override fun onReferenceChanged() = rememberReferences()

    override fun onReferenceClosed(reference: ReferenceWindow) {
        references.remove(reference.state.file)
        reference.dismiss()
        rememberReferences()
        rerender("references", ::referencesPanel)
    }

    override fun onReferencePick(color: Int, screenX: Float, screenY: Float) = showPickRing(color, screenX, screenY)

    override fun onReferencePickEnd() = hidePickRing()

    override fun onReferencePalette(reference: ReferenceWindow) {
        val bitmap = reference.bitmap
        saver.execute {
            val small = Bitmap.createScaledBitmap(bitmap, 240, max(1, 240 * bitmap.height / bitmap.width), true)
            val pixels = IntArray(small.width * small.height)
            small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
            val colors = extractPalette(pixels)
            savePalette(tr("Reference colors"), colors)
            runOnUiThread {
                if (colors.isNotEmpty()) say(tr("Palette saved"))
            }
        }
    }

    override fun onReferenceToLayer(reference: ReferenceWindow) {
        if (layerSlots >= maxLayers) {
            say(tr("This canvas can hold %1 layers", maxLayers), long = true)
            return
        }
        val bitmap = reference.bitmap
        val id = document.nextLayerId++
        engineLayers.add(id)
        saver.execute {
            val pageWidth = document.width
            val pageHeight = document.height
            val page = Bitmap.createBitmap(pageWidth, pageHeight, Bitmap.Config.ARGB_8888)
            val scale = min(pageWidth / bitmap.width.toFloat(), pageHeight / bitmap.height.toFloat())
            val width = bitmap.width * scale
            val height = bitmap.height * scale
            val left = (pageWidth - width) / 2f
            val top = (pageHeight - height) / 2f
            android.graphics.Canvas(page).drawBitmap(
                bitmap, null, RectF(left, top, left + width, top + height),
                android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG),
            )
            val pixels = ArtworkStore.pixelBuffer(pageWidth, pageHeight)
            page.copyPixelsToBuffer(pixels)
            page.recycle()
            pixels.rewind()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                canvas.act { engine ->
                    NativeEngine.createLayer(engine, id)
                    NativeEngine.writeLayer(engine, id, pixels)
                    NativeEngine.markLayerDirty(engine, id)
                }
                editLayers {
                    val index = document.layers.indexOfFirst { it.id == document.activeLayer } + 1
                    document.layers.add(index, LayerInfo(id, tr("Reference %1", id)))
                    document.activeLayer = id
                }
                refreshLayers()
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        canvas.post {
            closePanel()
            showPrintGuides()
            showGuideWindows()
            rebuildChrome()
            references.values.forEach { it.refit() }
            smallView?.refit()
        }
    }

    internal fun rebuildChrome() {
        hideBrushCard.run()
        chrome.forEach { it.dismiss() }
        chrome.clear()
        companionWindow?.dismiss()
        companionWindow = null
        showChrome()
    }

    override fun onPause() {
        poseSession?.rest()
        hidePickRing()
        save(withPreview = previewStale)
        super.onPause()
    }

    override fun onDestroy() {
        flatWhite.close()
        handler.removeCallbacksAndMessages(null)
        hideMotion?.removeAllListeners()
        hideMotion?.cancel()
        closePanel()
        hideHandles()
        transformControls?.dismiss()
        selectionBar?.dismiss()
        sketchBar?.dismiss()
        sizeRingWindow?.dismiss()
        hideBrushCard.run()
        focusTab?.dismiss()
        printWindow?.dismiss()
        figureWindow?.dismiss()
        modelWindow?.dismiss()
        correctionWindow?.dismiss()
        poseWindow?.dismiss()
        smallView?.dismiss()
        comparing?.dismiss()
        modelRenderer.shutdownNow()
        noteWindow?.dismiss()
        liquifyControls?.dismiss()
        liquifyRingWindow?.dismiss()
        references.values.forEach { it.dismiss() }
        chrome.forEach { it.dismiss() }
        companionWindow?.dismiss()
        thumbnails.close()
        // A save can still be waiting for the engine. It then writes, clears its journal, and hands
        // its picture to the analyzer, so each of those stops only after the one before it.
        canvas.release {
            stickerWorker.shutdown()
            saver.execute {
                journalWriter.shutdown()
                analyzer.shutdown()
            }
            saver.shutdown()
        }
        super.onDestroy()
    }

    companion object {
        private const val SMALL_VIEW_DELAY_MS = 160L
        internal const val CORRECTIONS_KEY = "correctionsShown"
        const val EXTRA_ARTWORK = "artwork"
        const val EXTRA_PROJECT = "project"
        const val EXTRA_WIDTH = "width"
        const val EXTRA_HEIGHT = "height"
        const val EXTRA_NAME = "name"
        const val EXTRA_PRINT = "print"
        const val EXTRA_WARMUP = "warmup"
        const val EXTRA_SEED = "seed"
        const val EXTRA_LEVEL = "level"
        const val EXTRA_POSES = "poses"
        const val EXTRA_SURPRISE = "surprise"
        private const val PANEL_OPEN_MS = 150L

        /** Opens a new artwork with the pose session ready to start. */
        fun posesIntent(context: android.content.Context): Intent =
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_NAME, tr("Pose session"))
                .putExtra(EXTRA_POSES, true)

        /** Opens a fresh canvas for one warm-up exercise. Nothing drawn there is saved. */
        fun warmupIntent(context: android.content.Context, warmup: Warmup, seed: Int = kotlin.random.Random.nextInt(), level: Int = 2): Intent =
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_NAME, tr("Warm-up"))
                .putExtra(EXTRA_WIDTH, WARMUP_SIZE)
                .putExtra(EXTRA_HEIGHT, WARMUP_SIZE)
                .putExtra(EXTRA_WARMUP, warmup.kind.name)
                .putExtra(EXTRA_SEED, seed)
                .putExtra(EXTRA_LEVEL, level)
    }
}
