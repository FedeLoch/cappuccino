package art.cappuccino.paint

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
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
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.SeekBar
import java.io.File
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private const val MIN_BRUSH = 4
private const val MAX_BRUSH = 300
private const val KEY_SIZE_STEP = 1.2f
private const val FINISH_NOTE_DELAY_MS = 3500L
private const val WARMUP_NOTE_DELAY_MS = 900L
private const val WARMUP_SIZE = 2048
private const val WARMUP_READ_WIDTH = 512
private const val CHEER_MS = 3500L
private const val WARMUP_BAR_DP = 620
private const val ANIMATION_SIDE = 1280
private const val ANIMATION_SECONDS = 6
private const val AUTOSAVE_DELAY_MS = 2500L
private const val STROKE_SAVE_DELAY_MS = 8000L
private const val PEN_NEAR_LIMIT_MS = 30000L
private const val NAP_DELAY_MS = 90_000L
private const val PICK_REFERENCES = 41
private const val REFERENCE_SIZE = 2048
private const val PREFERENCES = "studio"
private const val PANEL_WIDTH = 340
private const val DROP_SIZE = 28
private const val DROP_LIFT = 40
private const val LOCKED_ALPHA = 0.45f
private const val RECENT_BRUSHES = 4
private const val SIZE_RING_MS = 700L
private const val FOCUS_TAB_ALPHA = 0.6f
private const val BUBBLE_WIDTH = 308
private const val HIDE_BUTTON_DP = 28
private const val BUBBLE_TAIL_DP = 10

// At full strength, a selection's edge fades over a twentieth of the canvas's longer side.
private const val FEATHER_SHARE = 4000
private const val THUMBNAIL_WIDTH = 72
private const val THUMBNAIL_HEIGHT = 48
private const val LAYER_ROW = 56
private const val LAYER_GAP = 4
private const val FILTER_STEPS = 240
private const val RETIRED_LAYERS = 6
private val LEFT_PANELS = setOf("references", "view", "tools", "sticker", "gestures", "history", "versions", "poses")
// The bar button each panel opens from, so a panel opens on the side its button now sits.
private val PANEL_BUTTONS = mapOf(
    "brushes" to "brushes", "erasers" to "eraser", "layers" to "layers", "references" to "references",
    "view" to "view", "tools" to "tools", "create" to "create", "sticker" to "create", "variants" to "create",
    "study" to "study", "artwork" to "artwork", "history" to "artwork", "versions" to "artwork",
    "export" to "export", "settings" to "settings", "gestures" to "settings",
)
// The bar button to light for a panel: its own, or the one whose panel opened it.
private val PANEL_MARKS = PANEL_BUTTONS + mapOf(
    "filter" to "layers", "adjust" to "layers", "adjustment" to "layers", "figure" to "study", "model" to "study", "poses" to "study",
)
private const val BARS_KEY = "bars"
private const val QUICK_KEY = "quickMenu"
// The Curves line's color for each channel: value, red, green, blue.
private val CURVE_COLORS = listOf(TEXT_COLOR, 0xFFE0604A.toInt(), 0xFF6BBF6A.toInt(), 0xFF5B8FE0.toInt())
private const val ASSIST_KEY = "drawingAssist"
private const val TWO_FINGER_TAP_MS = 350L
private const val QUICK_SIZE = 200
private const val QUICK_RING = 68
private const val LIFT_MS = 380L
private const val DELETE_COLOR = 0xFFA33A2C.toInt()
private const val DROP_WIDTH = 56
private const val DROP_HEIGHT = 70
private const val PICK_TIP = 45
private const val CLONE_START_DP = 140
private const val SAVE_BRUSH = 50
private const val PICK_BRUSH_FILE = 51
private const val PICK_LAYER_IMAGE = 46
private const val PICK_FLASH_MS = 700L
private const val QUICK_COLORS = 4
private const val BLEND_LIST_WIDTH = 180
private const val LIGHT_BALL_SIZE = 176
private const val POSE_SIZE = 440
private const val POSE_TICK_MS = 200L
private val POSE_TIMES = listOf(30, 60, 120, 300)
private const val STICKER_SIDE = 1024
private const val STICKER_PREVIEW = 300
private const val STICKER_PREVIEW_STEP = 4
private const val MAX_BORDER = 0.05f
private const val SHADOW_ALPHA = 90
private const val NEW_SITTING_MS = 6L * 60 * 60 * 1000
private const val PEEK_SIZE = 60
private const val PEEK_OVERLAP = 24
private const val PEEK_TILT = 10f
private const val HANDS_WIDTH = 24
private const val HANDS_OVERLAP = 19
private const val HANDS_OVERHANG = 1
private const val HIDE_MS = 480L
private const val HIDE_HOP_DP = 26
private const val REFERENCE_PROFILE_SIZE = 240
private const val DEFAULT_TEXT_SIZE = 0.05f
private const val TEXT_PREVIEW_HEIGHT = 110
private const val PREFLIGHT_WIDTH = 800
private const val PICK_FONT = 48
private const val PICK_MODEL = 49
private const val MODEL_FILE_LIMIT = 40 * 1024 * 1024
private const val SOFT_LIGHT_BLEND = 6
// The color variety preview: a fixed seed, so the strip doesn't flicker as you slide.
private const val VARIETY_PREVIEW_SEED = 5L
private const val VARIETY_PREVIEW_TONES = 9
// Whether the figure guide stays over the canvas after its panel closes.
private const val FIGURE_KEEP = "figureKeep"
// The 3D preview's longest side, so turning the model stays smooth, and lighter while dragging.
private const val MODEL_PREVIEW_SIZE = 1024
private const val MODEL_DRAG_PREVIEW_SIZE = 480
// How long a slider rests before the model is drawn into its layer.
private const val MODEL_SETTLE_MS = 300L
private const val TEXT_FIND_WIDTH = 512
const val BRUSH_TIP_SIZE = 128

class MainActivity : Activity(), ReferenceHost {
    private lateinit var canvas: CanvasView
    private lateinit var store: ArtworkStore
    private lateinit var document: ArtworkDocument
    private lateinit var companion: CompanionView

    private val handler = Handler(Looper.getMainLooper())
    private val saver = Executors.newSingleThreadExecutor()
    private var figureOverlay: FigureOverlay? = null
    private var figureWindow: PopupWindow? = null
    private var figureFace = false
    private var guideWindowsFollow = false
    private var figureLandmarks = true
    private var draggedPoint = -1
    private var dragSpot = FloatArray(2)
    private val modelRenderer = Executors.newSingleThreadExecutor()
    private var modelPreview: ModelPreview? = null
    private var modelWindow: PopupWindow? = null
    private var modelShape = 0
    private var modelPose = 0
    internal var modelMoving = false
    private val modelView = FloatArray(9)
    private val modelRequest = AtomicInteger()
    private var modelShownRequest = 0
    private var modelLayer = 0
    private var modelLive = false
    private var modelChanges = 0
    private var modelTouching = false
    private val modelSettle = Runnable { drawModelLayer() }
    private val analyzer = Executors.newSingleThreadExecutor { work ->
        Thread { Thread.currentThread().priority = Thread.MIN_PRIORITY; work.run() }
    }
    private val savedFiles = HashMap<Int, String>()
    private val recentColors = ArrayList<Int>()
    private val chrome = ArrayList<PopupWindow>()
    private val layerRowIds = HashMap<View, Int>()
    private var bars = DEFAULT_BARS.map { it.toMutableList() }.toMutableList()
    private val barButtons = HashMap<String, View>()
    private val barViews = arrayOfNulls<LinearLayout>(3)
    private val barWindows = arrayOfNulls<PopupWindow>(3)
    private var moreWindow: PopupWindow? = null
    private var barHeight = 0
    private var pressedKey: String? = null
    private var pressedView: View? = null
    private var pressSpot = FloatArray(2)
    private var liftedKey: String? = null
    private var dropWindow: PopupWindow? = null
    private var dropView: InkDrop? = null
    private var slot: View? = null
    private var slotBar = -1
    private var slotIndex = -1
    private val lift = Runnable { liftBarItem() }
    private val references = LinkedHashMap<String, ReferenceWindow>()
    private var companionWindow: PopupWindow? = null
    private var panel: PopupWindow? = null
    private var panelKey = ""
    private var interfaceHidden = false
    private var unsaved = false
    private var penDown = false
    private var report: AnalysisReport? = null
    private var coverNote: Tip? = null
    private var progress: String? = null
    private var earlier: ArtSnapshot? = null
    private var warmup: Warmup? = null
    private val warmupStrokes = ArrayList<FloatArray>()
    private val undoneWarmupStrokes = ArrayList<FloatArray>()
    private var checkingWarmup = false
    private var warmupBar: PopupWindow? = null
    private var warmupBarContent: FrameLayout? = null
    private var warmupLayout = WarmupLayout(0)

    /** A line naming where the sun is, when one sun lights the whole exercise. */
    private fun sunLine(exercise: Warmup) = singleSun(exercise.kind, warmupLayout)?.let { tr("The sun is at the %1.", tr(it.name)) }
    private var onionSkin = true
    private var playingFrame = -1
    private var playStep = 0
    private var animationBar: PopupWindow? = null
    private var animationContent: FrameLayout? = null
    private val nextFrame = object : Runnable {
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
    @Volatile private var latestSnapshot: ArtSnapshot? = null
    private var earlierLoaded = false
    private var comparison: String? = null
    private val shapeHandles = ArrayList<PopupWindow>()
    private var recentStrip: LinearLayout? = null
    private var selectionMode = 0
    private var selectionFeather = 0
    private var selectionBar: PopupWindow? = null
    private var lastSelectionTool = SelectionTool.LASSO
    private val featherRadius = AtomicInteger()
    private val transformHandles = ArrayList<PopupWindow>()
    private var distorting = false
    private var transformCorners: FloatArray? = null
    private var pickerMode = 0
    private var mixerColors: IntArray? = null
    private var lightBase = 0
    private var lightMood = 0
    private var inks: FloatArray? = null
    private var stickerArt: Bitmap? = null
    private var stickerAlpha: ByteArray? = null
    @Volatile private var stickerSmallAlpha: ByteArray? = null
    @Volatile private var stickerRequest = 0
    private val stickerWorker = Executors.newSingleThreadExecutor()
    private var stickerWidth = 0
    private var stickerHeight = 0
    private var stickerBorder = 0.35f
    private var stickerColor = Color.WHITE
    private var stickerShadow = true
    private var stickerImage: ImageView? = null
    private var pickingReferences = false
    private val pickedReferences = LinkedHashSet<String>()
    private var pickingLayers = false
    private var renamingLayer = 0
    private lateinit var flatWhite: FlatWhiteStore
    private var pendingFlatWhite = false
    private var sizeRing: BrushRing? = null
    private var sizeRingWindow: PopupWindow? = null
    private var focusTab: PopupWindow? = null
    private var soloRestore: Set<Int>? = null
    private var soloLayer = 0
    private var lastTextStyle = TextStyle()
    private var textDraft: TextDraft? = null
    private var renameInput: EditText? = null
    private var layerListScroll = 0
    private var revealedLayer = 0
    private var openLayerRow: LayerRowFrame? = null
    private val pickedLayers = LinkedHashSet<Int>()
    private var unreadTips = false
    private var swatch: View? = null

    private val tools = HashMap<String, ToolSettings>()
    private val customBrushes = ArrayList<BrushKind>()
    private var lastBrush = BrushKind.INK
    private var lastEraser = BrushKind.ERASE_INK
    private var maxLayers = 12
    private lateinit var lassoOverlay: LassoOverlay
    private var lassoWindow: PopupWindow? = null
    private var pickRing: PopupWindow? = null
    private var pickView: PickRing? = null
    private val endPickFlash = Runnable { hidePickRing() }
    private var hasSelection = false
    private var tipIndex = 0
    private var ideaIndex = 0
    private var matchedFiles: List<File> = emptyList()
    private var matchedScope = ReferenceScope.NEWEST
    private var matchedBoards: Map<BoardPurpose, List<String>> = emptyMap()
    private var referenceFilter = ""
    private var editingMask = false
    private var previewStale = false
    private var everSaved = false
    private var journalSequence = 1
    private var saveWaitStart = 0L
    private val journalWriter = Executors.newSingleThreadExecutor()
    private var filter = FILTERS.first()
    private var filterValues = FloatArray(FILTER_VALUES)
    private var filterGroup = 0
    private var curves = List(CURVE_CHANNELS.size) { straightCurve() }
    private var curveChannel = 0
    private var layersButton: View? = null
    private var symmetryHandle: PopupWindow? = null
    private var liquifyControls: PopupWindow? = null
    private var liquifyRingWindow: PopupWindow? = null
    private var liquifyRing: BrushRing? = null
    private val thumbnails = ReferenceThumbnails()
    private var peek: CompanionView? = null
    private var peekFrame: View? = null
    private var peekWindow: PopupWindow? = null
    private var peekHands: CompanionHands? = null
    private var noteOverlay: NoteOverlay? = null
    private var printWindow: PopupWindow? = null
    private var printOverlay: PrintGuideOverlay? = null
    private var noteWindow: PopupWindow? = null
    private var peekX = 0
    private var peekY = 0
    private var hideMotion: ValueAnimator? = null
    private var companionX = 0
    private var companionY = 0
    private var referenceMatch: ReferenceMatch? = null
    private val referenceCache = java.util.concurrent.ConcurrentHashMap<String, VisualProfile>()
    private var companionSection = 0
    private var pendingBrushName = ""
    private var pendingBrushShape: FloatArray? = null
    private var adjustment = floatArrayOf(0f, 1f, 0f, 0f, 0f, 0f)
    private var editingBrush: BrushKind? = null
    private var draftTip: ByteArray? = null
    private val figureHandles = ArrayList<PopupWindow>()
    private var toolsButton: ImageButton? = null
    private var brushTab: String? = null
    private var brushPage = 0
    private var sizeBar: SeekBar? = null
    private var opacityBar: SeekBar? = null
    private var brushButton: View? = null
    private var eraserButton: View? = null
    private var colorBeforePanel = 0
    private var colorTab = 0
    private var transformControls: PopupWindow? = null
    private var viewMode = 0
    private var guide = 0
    private val layerThumbnails = HashMap<Int, ImageView>()
    private val layerPreviews = HashMap<Int, Bitmap>()
    private val perspectiveHandles = ArrayList<PopupWindow>()
    private val perspectiveLog = PerspectiveLog()
    private val history = EditHistory()
    private val engineLayers = HashSet<Int>()

    private val preferences by lazy { getSharedPreferences(PREFERENCES, MODE_PRIVATE) }
    private val saveLater = Runnable { save() }
    /** Where your last stroke ended on screen, for the companion to look at. */
    private var lastStrokeSpot: FloatArray? = null
    private val nap = Runnable { if (!unreadTips) companion.mood = Mood.NAP }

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
            handler.removeCallbacks(saveLater)
            handler.removeCallbacks(nap)
        }
        canvas.onStrokeEnd = {
            penDown = false
            fadeChrome(1f)
            references.values.forEach { it.setDrawing(false) }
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
        canvas.post { showChrome() }
        if (intent.getBooleanExtra(EXTRA_POSES, false)) {
            canvas.post { if (!isDestroyed) togglePanel("poses", ::posesPanel) }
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

    private fun writeJournal(entry: JournalEntry) {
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
    private fun applyLayerProperties(engine: Long, layer: LayerInfo, share: Float = 1f) {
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

    /** Strokes wait longer, since the journal already protects them. */
    private fun markUnsaved(strokeOnly: Boolean = false) {
        unsaved = true
        previewStale = true
        handler.removeCallbacks(saveLater)
        handler.postDelayed(saveLater, if (strokeOnly && everSaved) STROKE_SAVE_DELAY_MS else AUTOSAVE_DELAY_MS)
    }

    /** Saves changes. [withPreview] adds the sharp image used on sheets, and [then] runs afterward. */
    private fun save(withPreview: Boolean = false, then: (() -> Unit)? = null) {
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
                    store.save(target, ArtworkSnapshot(layers, active, nextId, pixels, thumbnail, groups, nextGroup, preview, included))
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

    private fun referenceProfiles(files: List<File>): List<VisualProfile> = files.mapNotNull { file ->
        referenceCache.getOrPut(file.name) {
            val bitmap = decodeReference(file, REFERENCE_PROFILE_SIZE) ?: return@mapNotNull null
            val small = Bitmap.createScaledBitmap(
                bitmap, REFERENCE_PROFILE_SIZE, max(1, REFERENCE_PROFILE_SIZE * bitmap.height / bitmap.width), true,
            )
            val pixels = IntArray(small.width * small.height)
            small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
            profileImage(pixels, small.width, small.height)
        }
    }

    private fun analyze(thumbnail: java.nio.ByteBuffer, referenceSet: Pair<List<File>, AspectChoice>) {
        val (files, choice) = referenceSet
        thumbnail.rewind()
        val raw = thumbnail.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
        val pixels = IntArray(raw.remaining())
        raw.get(pixels)
        for (index in pixels.indices) {
            val value = pixels[index]
            pixels[index] = (0xFF shl 24) or
                ((value and 0xFF) shl 16) or (value and 0xFF00) or ((value shr 16) and 0xFF)
        }
        val result = analyzeArtwork(
            pixels, ArtworkStore.THUMBNAIL_WIDTH, document.thumbnailHeight, document.light.takeIf { it != Light.OFF }?.degrees,
        )
        val now = ArtSnapshot(System.currentTimeMillis(), result.contrast, result.coverage, result.colored)
        latestSnapshot = now
        if (!earlierLoaded && warmup == null) {
            earlierLoaded = true
            store.saveFirstSnapshot(document.id, now)
            val saved = store.snapshot(document.id)
            if (saved == null || now.time - saved.time >= NEW_SITTING_MS) {
                store.saveSnapshot(document.id, now)
                earlier = saved
            }
        }
        val note = earlier?.let { progressNote(it, now) }
        val cover = document.print?.let { coverRead(it, pixels, ArtworkStore.THUMBNAIL_WIDTH, document.thumbnailHeight) }
        val artProfile = profileImage(pixels, ArtworkStore.THUMBNAIL_WIDTH, document.thumbnailHeight)
        val profiles = referenceProfiles(files)
        val matched = if (profiles.size == files.size) compareWithReferences(artProfile, profiles, choice.aspects) else compareWithReferences(artProfile, profiles)
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            val changed = result.tips.map { it.text } != report?.tips?.map { it.text } || cover?.text != coverNote?.text ||
                matched?.summary != referenceMatch?.summary
            report = result
            coverNote = cover
            progress = note
            referenceMatch = matched
            matchedFiles = files
            matchedScope = choice.scope
            matchedBoards = choice.boards
            if (changed && result.tips.isNotEmpty()) unreadTips = true
            result.tips.firstOrNull { it.topic in WARMUP_TOPICS }?.takeIf { warmup == null }?.let {
                preferences.edit().putString("warmupTopic", it.topic).apply()
            }
            if (unreadTips) peek?.mood = Mood.TIP
            companion.mood = if (unreadTips) Mood.TIP else Mood.IDLE
        }
    }

    internal fun setColor(color: Int) {
        canvas.brushColor = color
        companion.bodyColor = color
        peek?.bodyColor = color
        peekHands?.bodyColor = color
        swatch?.background = swatchBackground(color)
        if (canvas.brushKind.isEraser) selectTool(lastBrush)
    }

    /** A brush's pressure curve; one never changed starts from its old soft-to-firm setting. */
    private fun pressurePoints(kind: BrushKind): MutableList<FloatArray> =
        curveFromText(preferences.getString("pcurve-${kind.id}", null))
            ?: gammaCurve(preferences.getFloat("pressure-${kind.id}", preferences.getFloat("pressureGamma", 0.75f)))

    /** Gives the canvas the shape and turning you picked for [kind], if you picked any. */
    private fun applyShape(kind: BrushKind) {
        val shape = preferences.getString("shape-${kind.id}", null)
        if (shape == null || shape == BRUSH_SHAPES.first()) canvas.shapeTips.remove(kind.id) else canvas.shapeTips[kind.id] = shapeTip(shape, 1f - kind.hardness)
        if (preferences.contains("follow-${kind.id}")) {
            canvas.followChoices[kind.id] = preferences.getBoolean("follow-${kind.id}", false)
        } else {
            canvas.followChoices.remove(kind.id)
        }
        val surface = preferences.getString("surface-${kind.id}", null)?.split(",")?.mapNotNull { it.toFloatOrNull() }
        if (surface?.size == 3) {
            canvas.surfaces[kind.id] = BrushSurface(surface[0], surface[1].toInt().coerceIn(PAPERS.indices), surface[2])
        } else {
            canvas.surfaces.remove(kind.id)
        }
    }

    /** The shapes a brush can paint with, each as a small picture of its tip. */
    private fun shapeRow(kind: BrushKind): View {
        val current = preferences.getString("shape-${kind.id}", null) ?: BRUSH_SHAPES.first()
        val grid = GridLayout(this).apply { columnCount = 5 }
        BRUSH_SHAPES.forEach { shape ->
            val tip = if (shape == BRUSH_SHAPES.first()) kind.tip ?: shapeTip("Round", 1f - kind.hardness) else shapeTip(shape, 1f - kind.hardness)
            val picture = Bitmap.createBitmap(BRUSH_TIP_SIZE, BRUSH_TIP_SIZE, Bitmap.Config.ARGB_8888).apply {
                setPixels(IntArray(tip.size) { Color.argb(tip[it].toInt() and 0xFF, 241, 239, 232) }, 0, BRUSH_TIP_SIZE, 0, 0, BRUSH_TIP_SIZE, BRUSH_TIP_SIZE)
            }
            grid.addView(
                LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    background = rounded(SURFACE_RAISED, 10).apply { if (shape == current) setStroke(dp(2), ACCENT) }
                    setPadding(dp(4), dp(6), dp(4), dp(4))
                    contentDescription = tr(shape)
                    addView(ImageView(context).apply { setImageBitmap(picture) }, LinearLayout.LayoutParams(dp(30), dp(30)))
                    addView(label(tr(shape), 10f, MUTED_TEXT).apply { gravity = Gravity.CENTER; maxLines = 1 })
                    setOnClickListener {
                        preferences.edit().putString("shape-${kind.id}", shape).apply()
                        applyShape(kind)
                        rerender("brushes", ::brushPanel)
                    }
                },
                GridLayout.LayoutParams().apply {
                    width = dp(52)
                    setMargins(dp(2), dp(2), dp(2), dp(2))
                },
            )
        }
        return grid
    }

    private fun toolFor(kind: BrushKind) = tools.getOrPut(kind.id) { ToolSettings(kind.defaultSize) }

    internal fun selectTool(kind: BrushKind) {
        val settings = toolFor(kind)
        canvas.brushKind = kind
        canvas.brushDiameter = settings.diameter
        canvas.brushOpacity = settings.opacity
        canvas.stabilizerStrength = settings.stabilizer
        canvas.colorVariety = preferences.getFloat("variety-${kind.id}", 0f)
        canvas.brushTaper = preferences.getFloat("taper-${kind.id}", kind.taper)
        // The pressure curve does what the engine's soft-to-firm setting did, so that stays straight.
        canvas.pressureCurve = curveTable(pressurePoints(kind))
        canvas.pressureGamma = 1f
        if (kind.mode == BrushMode.CLONE) showCloneRing() else hideCloneRing()
        applyShape(kind)
        canvas.speedDynamics = preferences.getFloat("speed-${kind.id}", 0f)
        canvas.tiltAmount = preferences.getFloat("tilt-${kind.id}", 1f)
        if (kind.isEraser) {
            lastEraser = kind
            canvas.eraserKind = kind
        } else if (!kind.isTool) {
            lastBrush = kind
            rememberBrush(kind)
        }
        sizeBar?.progress = sizeProgress()
        opacityBar?.progress = (settings.opacity * 1000f).roundToInt()
        markTools()
    }

    /**
     * Lights each bar button that's in use: the tool you paint with, the button whose panel is
     * open, More while its bar shows, and Layers in the accent while you paint on a mask.
     */
    private fun markBars() {
        val kind = canvas.brushKind
        val open = PANEL_MARKS[panelKey].takeIf { panel?.isShowing == true }
        barButtons.forEach { (key, button) ->
            val inUse = key == open || when (key) {
                "brushes" -> !kind.isEraser && !kind.isTool
                "eraser" -> kind.isEraser
                "tools" -> hasSelection || kind.isTool
                // More stays lit while a panel from its bar is open, since that button is tucked away.
                "more" -> moreWindow?.isShowing == true || (open != null && open in bars[MORE_BAR])
                else -> false
            }
            button.background = when {
                key == "layers" && editingMask -> rounded(ACCENT, 18)
                inUse -> rounded(SURFACE_RAISED, 18)
                else -> null
            }
        }
    }

    private fun markTools() {
        markBars()
        toolsButton?.setImageResource(
            when {
                canvas.selectionTool == SelectionTool.WAND -> R.drawable.ic_wand
                canvas.selectionTool == SelectionTool.LASSO -> R.drawable.ic_select
                canvas.brushKind.mode == BrushMode.SMUDGE -> R.drawable.ic_smudge
                canvas.brushKind === BrushKind.CLONE -> R.drawable.ic_clone
                canvas.brushKind === BrushKind.FILL -> R.drawable.ic_fill
                canvas.brushKind === BrushKind.GRADIENT -> R.drawable.ic_gradient
                canvas.brushKind === BrushKind.LASSO_FILL -> R.drawable.ic_lasso_fill
                else -> R.drawable.ic_select
            },
        )
    }

    private fun swatchBackground(color: Int) = rounded(color, 12).apply {
        setStroke(dp(2), TEXT_COLOR)
    }

    private fun rememberColor() {
        recentColors.remove(canvas.brushColor)
        recentColors.add(0, canvas.brushColor)
        if (recentColors.size > 8) recentColors.removeAt(recentColors.size - 1)
        // Kept between sessions, so your colors are still there tomorrow.
        preferences.edit().putString("recentColors", recentColors.joinToString(",")).apply()
        showRecentColors()
    }

    private fun loadRecentColors() {
        recentColors.clear()
        preferences.getString("recentColors", null)?.split(',')?.mapNotNull { it.toIntOrNull() }?.let(recentColors::addAll)
    }

    /** The last few brushes you drew with, newest first. */
    private fun recentBrushes(): List<BrushKind> {
        val all = BrushKind.BRUSH_FAMILIES.flatMap { it.second } + customBrushes
        return preferences.getString("recentBrushes", null).orEmpty().split(',')
            .mapNotNull { id -> all.firstOrNull { it.id == id } }
    }

    private fun rememberBrush(kind: BrushKind) {
        val ids = (listOf(kind.id) + recentBrushes().map { it.id }.filter { it != kind.id }).take(RECENT_BRUSHES)
        preferences.edit().putString("recentBrushes", ids.joinToString(",")).apply()
    }

    private fun showRecentColors() {
        val strip = recentStrip ?: return
        strip.visibility = if (recentColors.isEmpty()) View.INVISIBLE else View.VISIBLE
        for (index in 0 until strip.childCount) {
            val dot = strip.getChildAt(index)
            val color = recentColors.getOrNull(index)
            dot.visibility = if (color == null) View.INVISIBLE else View.VISIBLE
            if (color == null) continue
            dot.background = rounded(color, 11).apply { setStroke(dp(1), TEXT_COLOR) }
            dot.contentDescription = tr("Use this color")
            dot.setOnClickListener { setColor(color) }
        }
    }

    /** Dragging a color out of [source] and letting go over the canvas fills the area there. */
    @SuppressLint("ClickableViewAccessibility")
    private fun dropColorFrom(source: View, color: () -> Int?) {
        val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop * 2
        val size = dp(DROP_SIZE)
        // The drop sits above the finger, so you can see where it lands.
        val lift = dp(DROP_LIFT)
        var startX = 0f
        var startY = 0f
        var drop: PopupWindow? = null
        source.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startY = event.rawY
                    drop = null
                }
                MotionEvent.ACTION_MOVE -> {
                    val picked = color() ?: return@setOnTouchListener true
                    if (drop == null && hypot(event.rawX - startX, event.rawY - startY) > slop) {
                        closePanel()
                        val dot = View(this).apply { background = rounded(picked, DROP_SIZE / 2).apply { setStroke(dp(2), TEXT_COLOR) } }
                        drop = PopupWindow(dot, size, size).apply {
                            isClippingEnabled = false
                            isTouchable = false
                            showAtLocation(canvas, Gravity.NO_GRAVITY, event.rawX.toInt() - size / 2, event.rawY.toInt() - lift - size / 2)
                        }
                    }
                    drop?.update(event.rawX.toInt() - size / 2, event.rawY.toInt() - lift - size / 2, -1, -1)
                }
                MotionEvent.ACTION_UP -> {
                    val shown = drop
                    drop = null
                    if (shown == null) {
                        view.performClick()
                    } else {
                        shown.dismiss()
                        dropColorAt(color() ?: return@setOnTouchListener true, event.rawX, event.rawY - lift)
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    drop?.dismiss()
                    drop = null
                }
            }
            true
        }
    }

    internal fun dropColorAt(color: Int, rawX: Float, rawY: Float) {
        val origin = IntArray(2).also(canvas::getLocationOnScreen)
        val x = rawX - origin[0]
        val y = rawY - origin[1]
        if (x !in 0f..canvas.width.toFloat() || y !in 0f..canvas.height.toFloat()) return
        val spot = canvas.screenToCanvas(x, y)
        if (spot[0] !in 0f..document.width.toFloat() || spot[1] !in 0f..document.height.toFloat()) return
        setColor(color)
        rememberColor()
        fillAt(spot[0].toInt(), spot[1].toInt())
    }

    private fun place(content: View, gravity: Int, x: Int, y: Int) {
        val window = PopupWindow(
            content, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { isClippingEnabled = false }
        window.showAtLocation(canvas, gravity, x, y)
        chrome.add(window)
    }

    /** A bar button by key, ready to tap, or to hold and carry to another bar. */
    @SuppressLint("ClickableViewAccessibility")
    private fun barButton(key: String): View {
        fun group(panel: String, content: () -> View) = {
            hideMoreBar()
            togglePanel(panel, content)
        }
        val (icon, title, action) = when (key) {
            "projects" -> Triple(R.drawable.ic_gallery, "Projects") {
                save()
                startActivity(
                    Intent(this@MainActivity, GalleryActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                )
                finish()
            }
            "more" -> Triple(R.drawable.ic_actions, "More") { toggleMoreBar() }
            "references" -> Triple(R.drawable.ic_references, "References", group("references", ::referencesPanel))
            "view" -> Triple(R.drawable.ic_view, "Art direction", group("view", ::viewPanel))
            "tools" -> Triple(R.drawable.ic_select, "Tools", group("tools", ::toolsPanel))
            "brushes" -> Triple(R.drawable.ic_brush, "Brushes") {
                hideMoreBar()
                if (canvas.brushKind.isEraser || canvas.brushKind.isTool) {
                    closePanel()
                    selectTool(lastBrush)
                } else {
                    togglePanel("brushes", ::brushPanel)
                }
            }
            "eraser" -> Triple(R.drawable.ic_eraser, "Eraser") {
                hideMoreBar()
                if (canvas.brushKind.isEraser) {
                    togglePanel("erasers", ::eraserPanel)
                } else {
                    closePanel()
                    selectTool(lastEraser)
                }
            }
            "layers" -> Triple(R.drawable.ic_layers, "Layers", group("layers", ::layersPanel))
            "create" -> Triple(R.drawable.ic_create, "Create", group("create", ::createPanel))
            "study" -> Triple(R.drawable.ic_figure, "Study", group("study", ::studyPanel))
            "artwork" -> Triple(R.drawable.ic_rename, "Artwork", group("artwork", ::artworkPanel))
            "export" -> Triple(R.drawable.ic_export, "Export", group("export", ::exportPanel))
            "quick" -> Triple(R.drawable.ic_quick, "QuickMenu") {
                hideMoreBar()
                closePanel()
                showQuickMenu(canvas.width / 2f, canvas.height / 2f)
            }
            else -> Triple(R.drawable.ic_settings, "Settings", group("settings", ::settingsPanel))
        }
        val button = iconButton(icon, tr(title)) { action() }
        button.tag = key
        button.setOnTouchListener { view, event -> barTouch(view, key, event) }
        // Holding a bar button lifts it, so its demo waits for the pen to rest on it.
        button.setOnLongClickListener(null)
        button.isLongClickable = false
        button.explained(tr(title), hold = false)
        when (key) {
            "brushes" -> brushButton = button
            "eraser" -> eraserButton = button
            "layers" -> layersButton = button
            "tools" -> toolsButton = button
        }
        return button
    }

    private fun toggleMoreBar() = if (moreWindow?.isShowing == true) hideMoreBar() else showMoreBar()

    /** The bar under More, opening below whichever bar holds More. */
    private fun showMoreBar() {
        if (moreWindow?.isShowing == true || isDestroyed) return
        closePanel()
        val host = bars.indexOfFirst { "more" in it }
        val bar = pill().apply {
            bars[MORE_BAR].forEach { key ->
                val button = barButtons.getValue(key)
                (button.parent as? ViewGroup)?.removeView(button)
                addView(button)
            }
        }
        val window = PopupWindow(bar, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            isClippingEnabled = false
            showAtLocation(canvas, Gravity.TOP or (if (host == 1) Gravity.END else Gravity.START), dp(12), dp(12) + barHeight + dp(8))
        }
        chrome.add(window)
        moreWindow = window
        barViews[MORE_BAR] = bar
        barWindows[MORE_BAR] = window
        if (interfaceHidden) bar.alpha = 0f
        markBars()
    }

    private fun hideMoreBar() {
        val window = moreWindow ?: return
        if (liftedKey != null) return
        window.dismiss()
        chrome.remove(window)
        moreWindow = null
        barViews[MORE_BAR] = null
        barWindows[MORE_BAR] = null
        markBars()
    }

    /** Holding a button lifts it as a drop of ink; it can then be carried to any bar. */
    private fun barTouch(view: View, key: String, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressedKey = key
                pressedView = view
                pressSpot = floatArrayOf(event.rawX, event.rawY)
                handler.postDelayed(lift, LIFT_MS)
            }
            MotionEvent.ACTION_MOVE -> {
                if (liftedKey == null) {
                    if (hypot(event.rawX - pressSpot[0], event.rawY - pressSpot[1]) > dp(10)) handler.removeCallbacks(lift)
                    return false
                }
                carryDrop(event.rawX, event.rawY)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(lift)
                if (liftedKey != null) {
                    landDrop(event.actionMasked == MotionEvent.ACTION_CANCEL)
                    return true
                }
            }
        }
        return false
    }

    private fun liftBarItem() {
        val key = pressedKey ?: return
        val view = pressedView ?: return
        liftedKey = key
        view.isPressed = false
        view.cancelLongPress()
        view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        closePanel()
        // The bar under More opens too, so it can take the drop.
        showMoreBar()
        val drop = InkDrop(this, (view as ImageButton).drawable.constantState?.newDrawable()?.mutate())
        dropView = drop
        dropWindow = PopupWindow(drop, dp(DROP_WIDTH), dp(DROP_HEIGHT)).apply {
            isTouchable = false
            isClippingEnabled = false
            showAtLocation(canvas, Gravity.NO_GRAVITY, 0, 0)
        }
        drop.scaleX = 0.4f
        drop.scaleY = 0.4f
        drop.animate().scaleX(1f).scaleY(1f).setInterpolator(android.view.animation.OvershootInterpolator(2.5f)).setDuration(220).start()
        // The other buttons close the gap it leaves.
        view.visibility = View.GONE
        barViews.indices.forEach(::resizeBar)
        carryDrop(pressSpot[0], pressSpot[1])
    }

    private fun resizeBar(index: Int) {
        val bar = barViews[index] ?: return
        val window = barWindows[index] ?: return
        bar.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        window.update(bar.measuredWidth, bar.measuredHeight)
    }

    private fun carryDrop(x: Float, y: Float) {
        val drop = dropView ?: return
        val origin = IntArray(2).also(canvas::getLocationOnScreen)
        // Held above the finger, so the finger doesn't cover it, or below it near the top edge,
        // swaying as it's carried.
        val left = (x - origin[0] - dp(DROP_WIDTH) / 2f).roundToInt()
        val above = (y - origin[1] - dp(DROP_HEIGHT) - dp(12)).roundToInt()
        val top = if (above >= 0) above else (y - origin[1] + dp(20)).roundToInt()
        dropWindow?.update(left, top, -1, -1)
        drop.rotation = ((x - pressSpot[0]) * 0.6f).coerceIn(-14f, 14f)
        pressSpot = floatArrayOf(x, y)
        // Where it would land: the bar under it, and the spot between buttons.
        var target = -1
        var index = -1
        val reach = dp(28)
        for (bar in barViews.indices) {
            val view = barViews[bar] ?: continue
            val at = IntArray(2).also(view::getLocationOnScreen)
            if (x < at[0] - reach || x > at[0] + view.width + reach || y < at[1] - reach || y > at[1] + view.height + reach) continue
            target = bar
            index = (0 until view.childCount).map(view::getChildAt).count { child ->
                child !== slot && child.tag is String && child.visibility == View.VISIBLE &&
                    IntArray(2).also(child::getLocationOnScreen)[0] + child.width / 2f < x
            }
            break
        }
        if (target == slotBar && index == slotIndex) return
        (slot?.parent as? ViewGroup)?.removeView(slot)
        val old = slotBar
        slotBar = target
        slotIndex = index
        if (target >= 0) {
            val bar = barViews[target]!!
            val place = View(this).apply { background = rounded(SURFACE_RAISED, 22) }
            slot = place
            // Before the button now at that spot, or after the last one, ahead of the color.
            val buttons = (0 until bar.childCount).map(bar::getChildAt).filter { it.tag is String && it.visibility == View.VISIBLE }
            val at = buttons.getOrNull(index)?.let(bar::indexOfChild)
                ?: buttons.lastOrNull()?.let { bar.indexOfChild(it) + 1 } ?: 0
            bar.addView(place, at, LinearLayout.LayoutParams(dp(44), dp(44)))
            resizeBar(target)
        }
        if (old >= 0 && old != target) resizeBar(old)
    }

    private fun landDrop(cancelled: Boolean) {
        val key = liftedKey ?: return
        liftedKey = null
        dropWindow?.dismiss()
        dropWindow = null
        dropView = null
        (slot?.parent as? ViewGroup)?.removeView(slot)
        slot = null
        val target = slotBar
        val index = slotIndex
        slotBar = -1
        slotIndex = -1
        if (!cancelled && target >= 0) {
            val moved = moveBarItem(bars, key, target, index)
            if (moved == null) {
                say(tr("Each bar keeps at least one tool."))
            } else {
                preferences.edit().putString(BARS_KEY, writeBars(moved)).apply()
            }
        }
        rebuildChrome()
        if (target == MORE_BAR) showMoreBar()
    }

    private fun showChrome() {
        if (isDestroyed) return
        hideMotion?.removeAllListeners()
        hideMotion?.cancel()
        bars = readBars(preferences.getString(BARS_KEY, null)).map { it.toMutableList() }.toMutableList()
        barButtons.clear()
        BAR_KEYS.forEach { key -> barButtons[key] = barButton(key) }
        moreWindow = null
        barViews.fill(null)
        barWindows.fill(null)
        val left = pill().apply { bars[0].forEach { addView(barButtons.getValue(it)) } }
        left.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        barHeight = left.measuredHeight
        showPeek(
            dp(12) + left.measuredWidth - dp(PEEK_OVERLAP),
            dp(12) + left.measuredHeight / 2 - dp(PEEK_SIZE) / 2,
        )
        place(left, Gravity.TOP or Gravity.START, dp(12), dp(12))
        barViews[0] = left
        barWindows[0] = chrome.last()
        showPeekHands(dp(12) + left.measuredWidth - dp(HANDS_OVERLAP), dp(12) - dp(HANDS_OVERHANG), left.measuredHeight + dp(HANDS_OVERHANG) * 2)

        val colorButton = View(this).apply {
            background = swatchBackground(canvas.brushColor)
            contentDescription = tr("Color")
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply {
                setMargins(dp(10), dp(10), dp(10), dp(10))
            }
            setOnClickListener {
                colorBeforePanel = canvas.brushColor
                togglePanel("color", ::colorPanel)
            }
        }
        swatch = colorButton
        dropColorFrom(colorButton) { canvas.brushColor }
        val right = pill().apply {
            bars[1].forEach { addView(barButtons.getValue(it)) }
            addView(colorButton)
        }
        place(right, Gravity.TOP or Gravity.END, dp(12), dp(12))
        barViews[1] = right
        barWindows[1] = chrome.last()

        val sliders = pill(vertical = true).apply {
            addView(verticalSlider(tr("Brush size"), sizeProgress(), { sizeBar = it }) {
                val share = it / 1000f
                canvas.brushDiameter = MIN_BRUSH + (MAX_BRUSH - MIN_BRUSH) * share * share
                toolFor(canvas.brushKind).diameter = canvas.brushDiameter
                showSizeRing()
            })
            addView(verticalSlider(tr("Brush opacity"), (canvas.brushOpacity * 1000f).roundToInt(), { opacityBar = it }) {
                canvas.brushOpacity = max(it, 10) / 1000f
                toolFor(canvas.brushKind).opacity = canvas.brushOpacity
            })
        }
        place(sliders, Gravity.START or Gravity.CENTER_VERTICAL, dp(6), 0)
        sliders.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val strip = pill(vertical = true).apply {
            setPadding(dp(5), dp(5), dp(5), dp(5))
            repeat(QUICK_COLORS) { index ->
                val dot = View(context)
                dropColorFrom(dot) { recentColors.getOrNull(index) }
                addView(dot, LinearLayout.LayoutParams(dp(22), dp(22)).apply { setMargins(0, dp(2), 0, dp(2)) })
            }
        }
        recentStrip = strip
        strip.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        place(strip, Gravity.START or Gravity.CENTER_VERTICAL, dp(9), (sliders.measuredHeight + strip.measuredHeight) / 2 + dp(8))
        showRecentColors()
        selectTool(canvas.brushKind)
        markMaskEditing()
        if (preferences.getBoolean("companion", true)) showCompanion()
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

    private fun resizeBrush(factor: Float) {
        canvas.brushDiameter = (canvas.brushDiameter * factor).coerceIn(MIN_BRUSH.toFloat(), MAX_BRUSH.toFloat())
        toolFor(canvas.brushKind).diameter = canvas.brushDiameter
        sizeBar?.progress = sizeProgress()
        showSizeRing()
    }

    private fun sizeProgress(): Int {
        val share = (canvas.brushDiameter - MIN_BRUSH) / (MAX_BRUSH - MIN_BRUSH)
        return (kotlin.math.sqrt(share) * 1000f).roundToInt()
    }

    private fun verticalSlider(
        name: String,
        value: Int,
        created: (SeekBar) -> Unit,
        change: (Int) -> Unit,
    ): View {
        val length = dp(150)
        val bar = SeekBar(this).apply {
            max = 1000
            progress = value
            rotation = -90f
            contentDescription = name
            progressTintList = ColorStateList.valueOf(ACCENT)
            thumbTintList = ColorStateList.valueOf(ACCENT)
            progressBackgroundTintList = ColorStateList.valueOf(Color.GRAY)
            onChange(change)
        }
        created(bar)
        return FrameLayout(this).apply {
            clipChildren = false
            layoutParams = LinearLayout.LayoutParams(dp(36), length + dp(8))
            addView(bar, FrameLayout.LayoutParams(length, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
    }

    /** While the size slider moves, a ring in the middle of the screen shows the brush's real size. */
    private fun showSizeRing() {
        val ring = sizeRing ?: BrushRing(this).also { view ->
            sizeRing = view
            sizeRingWindow = PopupWindow(view, canvas.width, canvas.height).apply {
                isTouchable = false
                isClippingEnabled = false
                showAtLocation(canvas, Gravity.NO_GRAVITY, 0, 0)
            }
        }
        ring.move(canvas.width / 2f, canvas.height / 2f, canvas.brushDiameter / 2f * canvas.viewZoom)
        handler.removeCallbacks(hideSizeRing)
        handler.postDelayed(hideSizeRing, SIZE_RING_MS)
    }

    private val hideSizeRing = Runnable {
        sizeRingWindow?.dismiss()
        sizeRingWindow = null
        sizeRing = null
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showCompanion() {
        val size = dp(56)
        val window = PopupWindow(companion, size, size).apply { isClippingEnabled = false }
        var x = preferences.getInt("companionX", dp(12)).coerceIn(0, max(0, canvas.width - size))
        var y = preferences.getInt("companionY", canvas.height - size - dp(12))
            .coerceIn(0, max(0, canvas.height - size))
        companionX = x
        companionY = y
        var startX = 0f
        var startY = 0f
        var originX = x
        var originY = y
        var dragged = false
        companion.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startY = event.rawY
                    originX = x
                    originY = y
                    dragged = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - startX
                    val dy = event.rawY - startY
                    if (abs(dx) + abs(dy) > dp(8)) dragged = true
                    if (dragged) {
                        x = (originX + dx).toInt().coerceIn(0, canvas.width - size)
                        y = (originY + dy).toInt().coerceIn(0, canvas.height - size)
                        companionX = x
                        companionY = y
                        window.update(x, y, -1, -1)
                        if (panelKey == "companion") closePanel()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (dragged) {
                        preferences.edit().putInt("companionX", x).putInt("companionY", y).apply()
                    } else {
                        unreadTips = false
                        companion.mood = Mood.IDLE
                        togglePanel("companion", ::companionPanel)
                    }
                }
            }
            true
        }
        window.showAtLocation(canvas, Gravity.NO_GRAVITY, x, y)
        companionWindow = window
        handler.postDelayed(nap, NAP_DELAY_MS)
    }

    /**
     * A resting companion peeking from behind the toolbar's top right corner. Its window opens
     * first, so the toolbar stays in front of it. Tap it to wake the companion.
     */
    private fun showPeek(x: Int, y: Int) {
        val resting = CompanionView(this).apply {
            look = companion.look
            bodyColor = canvas.brushColor
            mood = if (unreadTips) Mood.TIP else Mood.IDLE
            peekShare = 1f
            rotation = PEEK_TILT
        }
        peek = resting
        val hidden = !preferences.getBoolean("companion", true)
        val frame = FrameLayout(this).apply {
            contentDescription = tr("Wake your companion")
            visibility = if (hidden) View.VISIBLE else View.INVISIBLE
            addView(resting, FrameLayout.LayoutParams(dp(PEEK_SIZE), dp(PEEK_SIZE), Gravity.CENTER))
            setOnClickListener { setCompanionVisible(true) }
        }
        peekFrame = frame
        peekX = x
        peekY = y
        peekWindow = PopupWindow(frame, dp(PEEK_SIZE), dp(PEEK_SIZE)).apply {
            isClippingEnabled = false
            isTouchable = hidden
            showAtLocation(canvas, Gravity.NO_GRAVITY, x, y)
        }
        peekWindow?.let(chrome::add)
    }

    /** Holds the toolbar from above it, so this window opens after the toolbar's. */
    private fun showPeekHands(x: Int, y: Int, height: Int) {
        val hands = CompanionHands(this).apply {
            look = companion.look
            bodyColor = canvas.brushColor
            visibility = if (preferences.getBoolean("companion", true)) View.INVISIBLE else View.VISIBLE
        }
        peekHands = hands
        PopupWindow(hands, dp(HANDS_WIDTH), height).apply {
            isTouchable = false
            isClippingEnabled = false
            showAtLocation(canvas, Gravity.NO_GRAVITY, x, y)
            chrome.add(this)
        }
    }

    private fun setCompanionVisible(visible: Boolean) {
        preferences.edit().putBoolean("companion", visible).apply()
        peek?.look = companion.look
        peek?.bodyColor = canvas.brushColor
        peek?.mood = if (unreadTips) Mood.TIP else Mood.IDLE
        peekHands?.look = companion.look
        peekHands?.bodyColor = canvas.brushColor
        peekHands?.visibility = View.INVISIBLE
        peekFrame?.visibility = View.VISIBLE
        peekWindow?.let {
            it.isTouchable = false
            it.update()
        }
        companionWindow?.dismiss()
        companionWindow = null
        closePanel()
        moveCompanion(hiding = !visible) {
            if (visible) {
                peekFrame?.visibility = View.INVISIBLE
                peekWindow?.update(peekX, peekY, -1, -1)
                showCompanion()
            } else {
                peekHands?.visibility = View.VISIBLE
                peekWindow?.let {
                    it.isTouchable = true
                    it.update()
                }
            }
        }
    }

    /**
     * Hops between the companion's spot and the toolbar in the window below the toolbar, so it
     * really goes behind it. Its hands appear only once it has arrived.
     */
    private fun moveCompanion(hiding: Boolean, arrived: () -> Unit) {
        val size = dp(56)
        val restX = preferences.getInt("companionX", dp(12)).coerceIn(0, max(0, canvas.width - size)) - (dp(PEEK_SIZE) - size) / 2
        val restY = preferences.getInt("companionY", canvas.height - size - dp(12))
            .coerceIn(0, max(0, canvas.height - size)) - (dp(PEEK_SIZE) - size) / 2
        hideMotion?.removeAllListeners()
        hideMotion?.cancel()
        hideMotion = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = HIDE_MS
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                val share = if (hiding) it.animatedFraction else 1f - it.animatedFraction
                val hop = sin(it.animatedFraction * PI.toFloat()) * dp(HIDE_HOP_DP)
                peekWindow?.update(
                    (restX + (peekX - restX) * share).toInt(),
                    (restY + (peekY - restY) * share - hop).toInt(),
                    -1, -1,
                )
                peek?.peekShare = share
                peek?.rotation = PEEK_TILT * share
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = arrived()
            })
            start()
        }
    }

    /** A small dot inside a larger touch area, so it stays quiet but easy to grab. */
    private fun quietHandle() = android.graphics.drawable.InsetDrawable(
        rounded(Color.WHITE, 7).apply { setStroke(dp(2), ROAST) },
        dp(11),
    )

    private fun hideShapeHandles() {
        shapeHandles.forEach { it.dismiss() }
        shapeHandles.clear()
    }

    /** Two handles that stay on a snapped shape until the next stroke, so it can still be adjusted. */
    private fun showShapeHandles(kind: BrushKind, shape: FloatArray, pressure: Float) {
        hideShapeHandles()
        val size = dp(36)
        var current = shape
        var anchors = shapeAnchors(shape)
        fun place(window: PopupWindow, end: Int) {
            val spot = canvas.canvasToScreen(anchors[end], anchors[end + 1])
            window.update(spot[0].toInt() - size / 2, spot[1].toInt() - size / 2, -1, -1)
        }
        listOf(0, 2).forEach { end ->
            val handle = View(this).apply {
                background = quietHandle()
                contentDescription = tr("Adjust shape")
            }
            val window = PopupWindow(handle, size, size).apply { isClippingEnabled = false }
            handle.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_MOVE -> {
                        val point = canvas.screenToCanvas(event.rawX, event.rawY)
                        anchors = anchors.copyOf().also {
                            it[end] = point[0]
                            it[end + 1] = point[1]
                        }
                        place(window, end)
                    }
                    MotionEvent.ACTION_UP -> {
                        current = reshapeShape(current, shapeAnchors(current), anchors)
                        undoEdit()
                        canvas.redrawShape(kind, current, pressure)
                    }
                }
                true
            }
            val spot = canvas.canvasToScreen(anchors[end], anchors[end + 1])
            window.showAtLocation(canvas, Gravity.NO_GRAVITY, spot[0].toInt() - size / 2, spot[1].toInt() - size / 2)
            shapeHandles.add(window)
        }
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

    /**
     * A new size for the canvas: crop or extend it around an anchor, or scale everything. The
     * result opens as a new variation, so this artwork stays as it is.
     */
    private fun showCanvasSize() {
        closePanel()
        val dialog = android.app.Dialog(this)
        var scaleMode = false
        var anchor = 4
        var widthText = document.width.toString()
        var heightText = document.height.toString()
        var cropBox: IntArray? = null
        val body = column().apply {
            background = rounded(SURFACE, 20)
            setPadding(dp(20), dp(18), dp(20), dp(18))
        }
        fun render() {
            body.removeAllViews()
            body.addView(label(tr("Canvas size"), 18f))
            body.gapped(
                segmented(listOf(tr("Crop or extend"), tr("Scale")), if (scaleMode) 1 else 0) {
                    scaleMode = it == 1
                    cropBox = null
                    render()
                },
            )
            fun field(value: String, hintText: String, change: (String) -> Unit) = EditText(this).apply {
                setText(value)
                hint = hintText
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                setTextColor(TEXT_COLOR)
                setHintTextColor(MUTED_TEXT)
                background = rounded(SURFACE_RAISED, 10)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) = Unit
                    override fun afterTextChanged(text: android.text.Editable?) = change(text.toString())
                })
            }
            lateinit var heightField: EditText
            lateinit var widthField: EditText
            widthField = field(widthText, tr("Width in pixels")) {
                widthText = it
                cropBox = null
                // Scaling keeps the proportions, so the height follows the width.
                if (scaleMode && widthField.hasFocus()) {
                    it.toIntOrNull()?.let { w -> heightText = max(1, w * document.height / document.width).toString(); heightField.setText(heightText) }
                }
            }
            heightField = field(heightText, tr("Height in pixels")) {
                heightText = it
                cropBox = null
                if (scaleMode && heightField.hasFocus()) {
                    it.toIntOrNull()?.let { h -> widthText = max(1, h * document.width / document.height).toString(); widthField.setText(widthText) }
                }
            }
            body.gapped(
                LinearLayout(this).apply {
                    addView(widthField, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(heightField, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
                },
            )
            if (!scaleMode) {
                body.gapped(label(tr("Where the current picture sits"), 12f, MUTED_TEXT))
                body.gapped(
                    tileGrid(
                        List(9) { index ->
                            label(if (index == anchor) "●" else "○", 16f).apply {
                                gravity = Gravity.CENTER
                                minHeight = dp(36)
                                background = rounded(if (index == anchor) ACCENT else SURFACE_RAISED, 8)
                                setOnClickListener {
                                    anchor = index
                                    cropBox = null
                                    render()
                                }
                            }
                        },
                        columns = 3,
                    ).apply { layoutParams = LinearLayout.LayoutParams(dp(150), -2) },
                )
                if (hasSelection) {
                    body.gapped(
                        smallChip(tr("Crop to selection")) {
                            canvas.act { engine ->
                                val bounds = NativeEngine.selectionBounds(engine)
                                runOnUiThread {
                                    if (bounds == null) return@runOnUiThread
                                    cropBox = bounds
                                    widthText = (bounds[2] - bounds[0]).toString()
                                    heightText = (bounds[3] - bounds[1]).toString()
                                    render()
                                }
                            }
                        },
                    )
                }
            }
            body.gapped(label(tr("Opens as a new variation. This artwork stays as it is."), 12f, MUTED_TEXT))
            body.gapped(
                LinearLayout(this).apply {
                    gravity = Gravity.END
                    addView(smallChip(tr("Cancel")) { dialog.dismiss() })
                    addView(
                        smallChip(tr("Make it"), true) {
                            val w = widthText.toIntOrNull()
                            val h = heightText.toIntOrNull()
                            if (w == null || h == null || w !in 64..MAX_CANVAS_SIDE || h !in 64..MAX_CANVAS_SIDE) {
                                say(tr("Use sizes from 64 to %1 pixels", MAX_CANVAS_SIDE))
                                return@smallChip
                            }
                            dialog.dismiss()
                            val box = cropBox
                            val left = when {
                                scaleMode -> 0
                                box != null -> -box[0]
                                else -> ((w - document.width) * (anchor % 3)) / 2
                            }
                            val top = when {
                                scaleMode -> 0
                                box != null -> -box[1]
                                else -> ((h - document.height) * (anchor / 3)) / 2
                            }
                            resizeCanvas(w, h, scaleMode, left, top)
                        },
                        LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) },
                    )
                },
            )
        }
        render()
        dialog.setContentView(ScrollView(this).apply { addView(body) })
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setLayout(min(dp(440), resources.displayMetrics.widthPixels - dp(32)), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()
    }

    /**
     * Writes every layer and mask at the new size, cropped or extended so the old canvas's corner
     * lands at [left], [top], or scaled to fit, then opens the result.
     */
    internal fun resizeCanvas(width: Int, height: Int, scale: Boolean, left: Int, top: Int) {
        val oldWidth = document.width
        val oldHeight = document.height
        val ids = document.layers.flatMap { listOfNotNull(it.id, it.maskId.takeIf { mask -> mask != 0 }) }
        val name = "${document.name} ${width}×$height"
        val source = document
        say(tr("Making the new canvas"))
        fun reshape(buffer: java.nio.ByteBuffer, fromWidth: Int, fromHeight: Int, toWidth: Int, toHeight: Int): java.nio.ByteBuffer {
            val before = Bitmap.createBitmap(fromWidth, fromHeight, Bitmap.Config.ARGB_8888)
            buffer.rewind()
            before.copyPixelsFromBuffer(buffer)
            val after = Bitmap.createBitmap(toWidth, toHeight, Bitmap.Config.ARGB_8888)
            val painter = android.graphics.Canvas(after)
            if (scale) {
                painter.drawBitmap(before, null, android.graphics.Rect(0, 0, toWidth, toHeight), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            } else {
                // Positions are in canvas pixels, so a smaller copy such as the thumbnail scales them down.
                val x = left.toFloat() * toWidth / width
                val y = top.toFloat() * toHeight / height
                val place = android.graphics.RectF(x, y, x + oldWidth.toFloat() * toWidth / width, y + oldHeight.toFloat() * toHeight / height)
                painter.drawBitmap(before, null, place, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            }
            before.recycle()
            val out = ArtworkStore.pixelBuffer(toWidth, toHeight)
            after.copyPixelsToBuffer(out)
            after.recycle()
            out.rewind()
            return out
        }
        save(withPreview = true) {
            canvas.snapshot { engine ->
                val pixels = runCatching {
                    ids.associateWith { id ->
                        val buffer = ArtworkStore.pixelBuffer(oldWidth, oldHeight)
                        NativeEngine.readLayer(engine, id, buffer)
                        reshape(buffer, oldWidth, oldHeight, width, height)
                    }
                }.getOrNull()
                val thumbWidth = ArtworkStore.THUMBNAIL_WIDTH
                val thumbOld = ArtworkStore.thumbnailHeight(oldWidth, oldHeight)
                val composite = ArtworkStore.pixelBuffer(thumbWidth, thumbOld)
                NativeEngine.readComposite(engine, thumbWidth, thumbOld, composite)
                saver.execute {
                    val made = pixels?.let {
                        runCatching {
                            val thumbnail = reshape(composite, thumbWidth, thumbOld, thumbWidth, ArtworkStore.thumbnailHeight(width, height))
                            store.saveResized(source, name, width, height, it, thumbnail)
                        }.getOrNull()
                    }
                    runOnUiThread {
                        if (made == null) say(tr("Couldn't make a canvas that size. Try a smaller one.")) else openVariation(made)
                    }
                }
            }
        }
    }

    /** Drags back and forth through every stroke and layer change, live. */
    private fun historyPanel(): View = column().apply {
        addView(label(tr("History"), 16f))
        val total = history.undoCount + history.redoCount
        if (total == 0) {
            gapped(label(tr("Nothing to step through yet. Draw something first."), 13f, MUTED_TEXT))
            return@apply
        }
        val step = label(tr("Step %1 of %2", history.undoCount, total), 13f, MUTED_TEXT)
        gapped(step)
        gapped(
            SeekBar(context).apply {
                max = total
                progress = history.undoCount
                contentDescription = tr("History")
                progressTintList = ColorStateList.valueOf(ACCENT)
                thumbTintList = ColorStateList.valueOf(ACCENT)
                onChange { target ->
                    // Stops if a step can't move right now, such as while liquify is open.
                    while (history.undoCount > target) {
                        val before = history.undoCount
                        undoEdit()
                        if (history.undoCount == before) break
                    }
                    while (history.undoCount < target && history.redoCount > 0) {
                        val before = history.undoCount
                        redoEdit()
                        if (history.undoCount == before) break
                    }
                    step.text = tr("Step %1 of %2", history.undoCount, total)
                }
            },
        )
        gapped(label(tr("Drawing anything new clears the steps ahead of you."), 12f, MUTED_TEXT))
    }

    /** Earlier sittings of this artwork, kept when it was opened. */
    private fun versionsPanel(): View = column().apply {
        addView(label(tr("Earlier versions"), 16f))
        val versions = store.versions(document.id)
        if (versions.isEmpty()) {
            gapped(label(tr("A version is kept each time you come back to this artwork, so check again next time."), 13f, MUTED_TEXT))
            return@apply
        }
        gapped(label(tr("Tap one to open it as a new variation. This artwork stays as it is."), 12f, MUTED_TEXT))
        val format = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
        versions.forEach { (time, picture) ->
            val label = format.format(java.util.Date(time))
            gapped(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    background = rounded(SURFACE_RAISED, 10)
                    setPadding(dp(6), dp(6), dp(10), dp(6))
                    contentDescription = label
                    addView(
                        ImageView(context).apply {
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            background = rounded(Color.WHITE, 4)
                            clipToOutline = true
                            BitmapFactory.decodeFile(picture.path, BitmapFactory.Options().apply { inSampleSize = 4 })?.let(::setImageBitmap)
                        },
                        LinearLayout.LayoutParams(dp(THUMBNAIL_WIDTH), dp(THUMBNAIL_HEIGHT)),
                    )
                    addView(label(label, 14f), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
                    setOnClickListener {
                        closePanel()
                        val id = document.id
                        save {
                            val copy = store.restoreVersion(id, time, label)
                            runOnUiThread { if (copy != null) openVariation(copy) else say(tr("Couldn't open this version")) }
                        }
                    }
                },
            )
        }
    }

    private fun gesturesPanel(): View = column().apply {
        addView(label(tr("Gestures and shortcuts"), 16f))
        val rows = listOf(
            tr("Hold or hover over a tool") to tr("Plays a short demo of what it does."),
            tr("Tap with two fingers") to tr("Undo. Hold them down to keep undoing."),
            tr("Tap with three fingers") to tr("Redo. Hold them down to keep redoing."),
            tr("Tap with four fingers") to tr("Hide or show the tools."),
            tr("Pinch and turn") to tr("Zoom and rotate the canvas. A quick pinch inward fits it again, and nearly straight settles straight."),
            tr("Hold a finger or the pen still") to tr("Pick a color from the canvas or a reference."),
            tr("Hold the pen at the end of a stroke") to tr("Turns it into a clean line, ellipse, or box."),
            tr("Drag a color onto the canvas") to tr("Fills the area where you let go."),
            tr("Tap the name of your layer") to tr("Rename it right there."),
            tr("Slide a layer sideways") to tr("Left to duplicate or delete it, right to choose several."),
            tr("Hold a layer and drag") to tr("Moves it up or down the list."),
            tr("Double-tap a reference") to tr("Fits the whole image again. Two fingers zoom and turn it."),
            tr("Pen side button") to tr("Picks a color, erases, or undoes. Choose in this menu."),
            tr("Hold a bar button") to tr("Lifts it like a drop of ink, to carry to another bar."),
            tr("Keyboard") to tr("B brush, E eraser, [ and ] size, Tab hides the tools, Ctrl+Z undo, Ctrl+Shift+Z or Ctrl+Y redo."),
        )
        rows.forEach { (gesture, effect) ->
            gapped(
                column().apply {
                    addView(label(gesture, 14f))
                    addView(label(effect, 12f, MUTED_TEXT))
                },
            )
        }
    }

    private fun fadeChrome(alpha: Float) {
        if (interfaceHidden && alpha > 0f) return
        companion.still = alpha == 0f
        peek?.still = alpha == 0f
        (chrome + listOfNotNull(companionWindow)).forEach {
            it.contentView.animate().alpha(alpha).setDuration(120).start()
        }
    }

    /** The overlay exists only while a note is open, so drawing never pays for it. */
    private fun showNoteMarks(marks: List<NoteMark>) {
        if (marks.isEmpty()) {
            noteWindow?.dismiss()
            noteWindow = null
            noteOverlay = null
            return
        }
        val overlay = noteOverlay ?: NoteOverlay(this, document.width, document.height, canvas::canvasToScreen).also {
            noteOverlay = it
            noteWindow = PopupWindow(it, canvas.width, canvas.height).apply {
                isTouchable = false
                isClippingEnabled = false
                showAtLocation(canvas, Gravity.NO_GRAVITY, 0, 0)
            }
        }
        overlay.show(marks)
    }

    private fun currentTip(): Tip? {
        val tips = companionTips()
        return tips.getOrNull(tipIndex.mod(max(tips.size, 1)))
    }

    private fun togglePanel(key: String, content: () -> View) {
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

    private fun showPanel(key: String, content: View) {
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

    private fun panelHeight(body: View, width: Int): Int {
        body.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.UNSPECIFIED,
        )
        return minOf(dp(600), canvas.height - dp(84), body.measuredHeight)
    }

    private fun showViewHandles() {
        showHandles()
        showFigureHandles()
        showSymmetryHandle()
    }

    /** Places the bubble beside the companion, on whichever side has room. */
    private fun bubbleSpot(width: Int, height: Int): IntArray {
        val size = dp(56)
        val gap = dp(2)
        val right = companionX + size + gap
        val x = if (right + width <= canvas.width) right else max(0, companionX - gap - width)
        val y = (companionY + size / 2 - height / 2).coerceIn(0, max(0, canvas.height - height))
        return intArrayOf(x, y)
    }

    private fun closePanel() {
        if (panelKey == "layers") finishRename()
        // Opening the panel again brings the layer you're on into view.
        revealedLayer = 0
        hideHandles()
        if (panelKey == "adjust") canvas.act { NativeEngine.setAdjustment(it, false, FloatArray(6)) }
        if (panelKey == "filter") stopPlacingFilter()
        if (panelKey == "filter") canvas.act { NativeEngine.setFilter(it, false, 0, FloatArray(FILTER_VALUES), FloatArray(3)) }
        if (panelKey == "color") rememberColor()
        if (panelKey == "figure") stopEditingFigure()
        if (panelKey == "model") hideModel()
        panel?.dismiss()
        panel = null
        panelKey = ""
        showNoteMarks(emptyList())
        markBars()
    }

    private fun mutedNotes() = preferences.getStringSet("mutedNotes", emptySet()).orEmpty()

    private fun mutedTopics(): Map<String, Int> =
        preferences.getString("mutedTopics", "").orEmpty().split('|').filter { it.contains('=') }
            .associate { it.substringBefore('=') to (it.substringAfter('=').toIntOrNull() ?: 0) }

    private fun muteNote(tip: Tip) {
        val topics = mutedTopics().toMutableMap()
        topics[tip.topic] = (topics[tip.topic] ?: 0) + 1
        preferences.edit()
            .putStringSet("mutedNotes", mutedNotes() + tip.text)
            .putString("mutedTopics", topics.entries.joinToString("|") { "${it.key}=${it.value}" })
            .apply()
        companionSection = 0
        rerender("companion", ::companionPanel)
    }

    private fun compareVariations(family: List<ArtworkInfo>) {
        saver.execute {
            val readable = family.mapNotNull { art ->
                val bitmap = BitmapFactory.decodeFile(store.thumbnail(art.id).path) ?: return@mapNotNull null
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                art to analyzeArtwork(pixels, bitmap.width, bitmap.height)
            }
            val best = readable.getOrNull(clearestAtASmallSize(readable.map { it.second }))?.first
            runOnUiThread {
                comparison = best?.let { tr("%1 reads clearest at a small size. Its lights and darks separate the most.", it.name) }
                companionSection = 6
                rerender("companion", ::companionPanel)
            }
        }
    }

    private fun companionTips(): List<Tip> = withoutMuted(allTips(), mutedNotes(), mutedTopics())

    private fun allTips(): List<Tip> = listOfNotNull(
        progress?.let { Tip("Progress", it) },
        coverNote,
        referenceMatch?.let {
            Tip(
                "Your references",
                listOfNotNull(
                    it.summary, it.advice,
                    matchedBoards[it.weakest]?.firstOrNull()?.let { board -> tr("From your %1 references.", tr(board)) },
                ).joinToString(" "),
                it.why,
                if (it.marksCanvas) {
                    listOf(NoteMark(tr("Furthest from your reference"), MarkShape.RING, it.farthest.first, it.farthest.second, 0.07f))
                } else {
                    emptyList()
                },
                NoteAction.OPEN_REFERENCE,
            )
        },
        perspectiveLog.summary()?.let {
            Tip(
                "Perspective", it, tr("A straight line counts as drifted when it's over 4° from the guide."),
                perspectiveLog.driftedLine?.let { line ->
                    listOf(
                        NoteMark(
                            tr("This line drifts"), MarkShape.LINE,
                            line[0] / document.width, line[1] / document.height,
                            line[2] / document.width, line[3] / document.height,
                        ),
                    )
                }.orEmpty(),
                NoteAction.OPEN_GUIDES,
            )
        },
    ) + report?.tips.orEmpty()

    private fun companionPanel(): View = FrameLayout(this).apply {
        addView(companionNote())
        addView(
            iconButton(R.drawable.ic_hidden, tr("Hide companion")) { setCompanionVisible(false) }.apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding(dp(6), dp(6), dp(6), dp(6))
                tooltipText = contentDescription
            },
            FrameLayout.LayoutParams(dp(HIDE_BUTTON_DP), dp(HIDE_BUTTON_DP), Gravity.TOP or Gravity.END),
        )
    }

    private fun companionNote(): View = warmupFeedbackNote() ?: column().apply {
        // Keeps the first lines clear of the hide button in the corner.
        fun beside(view: View) = view.apply { setPaddingRelative(0, 0, dp(HIDE_BUTTON_DP), 0) }
        val tips = companionTips()
        val tip = tips.getOrNull(tipIndex.mod(max(tips.size, 1)))
        if (tip == null) {
            addView(beside(label(tr("Draw a little more, then pause. I'll have a note for you."), 14f)))
        } else {
            addView(beside(noteHeader(tip, tips)))
            gapped(label(tip.text, 15f).apply { setLineSpacing(0f, 1.1f) })
            // What to do about the note comes first; everything else about it sits quietly below.
            gapped(
                wrapRow(
                    listOfNotNull(
                        noteChip(tip),
                        smallChip(tr("Next")) {
                            tipIndex++
                            rerender("companion", ::companionPanel)
                        }.takeIf { tips.size > 1 },
                    ),
                ),
            )
            gapped(View(context).apply { setBackgroundColor(SURFACE_RAISED) }.also { it.minimumHeight = dp(1) })
        }
        val actions = ArrayList<View>()
        if (tip?.why?.isNotEmpty() == true) {
            actions += smallChip(tr("Why"), companionSection == 1) {
                companionSection = if (companionSection == 1) 0 else 1
                rerender("companion", ::companionPanel)
            }
        }
        if (referenceMatch != null) {
            actions += smallChip(tr("Match"), companionSection == 3) {
                companionSection = if (companionSection == 3) 0 else 3
                rerender("companion", ::companionPanel)
            }
        }
        if (report?.ideas?.isNotEmpty() == true) {
            actions += smallChip(tr("Idea"), companionSection == 5) {
                if (companionSection == 5) ideaIndex++
                companionSection = 5
                rerender("companion", ::companionPanel)
            }
        }
        actions += smallChip(tr("Companion"), companionSection == 2) {
            companionSection = if (companionSection == 2) 0 else 2
            rerender("companion", ::companionPanel)
        }
        gapped(wrapRow(actions))
        report?.ideas?.takeIf { companionSection == 5 && it.isNotEmpty() }?.let { ideas ->
            val idea = ideas[ideaIndex.mod(ideas.size)]
            gapped(label(tr("Idea"), 12f, MUTED_TEXT))
            addView(label(idea.text, 14f))
            val brush = (BrushKind.entries + customBrushes).firstOrNull { it.id == idea.brushId }
            if (brush != null || idea.accentHue != null) {
                gapped(
                    wrapRow(
                        listOf(
                            smallChip(tr("Try it"), true) {
                                brush?.let(::selectTool)
                                idea.accentHue?.let { hue ->
                                    flashPickRing(
                                        Color.HSVToColor(floatArrayOf(hue, 0.7f, 0.85f)),
                                        companionX + dp(28).toFloat(),
                                        companionY.toFloat(),
                                    )
                                }
                                closePanel()
                            },
                        ),
                    ),
                )
            }
        }
        val match = referenceMatch
        if (companionSection == 3 && match != null) {
            gapped(
                label(
                    when (matchedScope) {
                        ReferenceScope.OPEN -> tr("Compared with your open references")
                        ReferenceScope.BOARDS -> tr("Compared with: %1", matchedBoards.values.flatten().distinct().joinToString(", ") { tr(it) })
                        ReferenceScope.STARRED -> tr("Compared with your starred references")
                        ReferenceScope.NEWEST -> tr("Compared with your %1 newest references", matchedFiles.size)
                    },
                    12f, MUTED_TEXT,
                ),
            )
            match.areas.forEach { area ->
                gapped(
                    LinearLayout(context).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(label(tr(area.name), 13f, MUTED_TEXT), LinearLayout.LayoutParams(dp(96), -2))
                        addView(
                            android.widget.ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                                max = 100
                                progress = (area.score * 100).roundToInt()
                                progressTintList = ColorStateList.valueOf(ACCENT)
                                contentDescription = tr("%1 match", tr(area.name))
                            },
                            LinearLayout.LayoutParams(0, -2, 1f),
                        )
                    },
                )
            }
            if (match.colors.isNotEmpty()) {
                gapped(label(tr("Colors to try"), 13f, MUTED_TEXT))
                addView(
                    LinearLayout(context).apply {
                        match.colors.forEach { color ->
                            addView(
                                View(context).apply {
                                    background = rounded(color, 8)
                                    contentDescription = tr("Use this color")
                                    setOnClickListener { spot ->
                                        val place = IntArray(2).also(spot::getLocationOnScreen)
                                        flashPickRing(color, place[0] + spot.width / 2f, place[1].toFloat())
                                    }
                                },
                                LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(3) },
                            )
                        }
                    },
                )
            }
        }
        if (companionSection == 1 && tip != null) {
            gapped(label(tip.why, 13f, MUTED_TEXT))
            val current = report
            val images = ArrayList<Pair<String, Bitmap?>>()
            if (tip.topic == "Your references" && match != null) {
                images += tr("Yours") to BitmapFactory.decodeFile(store.thumbnail(document.id).path)
                images += tr("Closest reference") to matchedFiles.getOrNull(match.closest)?.let { decodeReference(it, dp(150)) }
            } else if (current != null && (tip.topic == "Values" || tip.topic == "Silhouette")) {
                val pixels = if (tip.topic == "Values") current.values else current.silhouette
                images += tr("Preview") to Bitmap.createBitmap(pixels, current.width, current.height, Bitmap.Config.ARGB_8888)
            }
            if (images.isNotEmpty()) {
                gapped(
                    LinearLayout(context).apply {
                        images.forEach { (name, bitmap) ->
                            addView(
                                column().apply {
                                    addView(label(name, 12f, MUTED_TEXT))
                                    addView(
                                        ImageView(context).apply {
                                            setImageBitmap(bitmap)
                                            scaleType = ImageView.ScaleType.FIT_START
                                            contentDescription = name
                                        },
                                        LinearLayout.LayoutParams(-1, dp(96)),
                                    )
                                },
                                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(4) },
                            )
                        }
                    },
                )
            }
        }
        if (companionSection == 6) comparison?.let { gapped(label(it, 14f)) }
        if (companionSection == 2) {
            val family = store.variations(document.id)
            gapped(
                wrapRow(
                    listOfNotNull(
                        tip?.let { note -> smallChip(tr("Not useful")) { muteNote(note) } },
                        if (family.size > 1) smallChip(tr("Compare")) { compareVariations(family) } else null,
                    ) +
                        (
                            if (mutedNotes().isEmpty()) {
                                emptyList()
                            } else {
                                listOf(
                                    smallChip(tr("Bring notes back")) {
                                        preferences.edit().remove("mutedNotes").remove("mutedTopics").apply()
                                        rerender("companion", ::companionPanel)
                                    },
                                )
                            }
                        ),
                ),
            )
            gapped(
                LinearLayout(context).apply {
                    CompanionLook.entries.forEach { look ->
                        addView(
                            FrameLayout(context).apply {
                                if (companion.look == look) background = rounded(SURFACE_RAISED, 12)
                                val locked = isLocked(look)
                                contentDescription = if (locked) tr("%1, locked", tr(look.label)) else tr(look.label)
                                setOnClickListener { if (locked) offerFlatWhite() else chooseCompanion(look) }
                                val preview = CompanionView(context).also {
                                    it.look = look
                                    it.still = true
                                    it.bodyColor = canvas.brushColor
                                    it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                    if (locked) it.alpha = LOCKED_ALPHA
                                }
                                addView(preview, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER))
                                if (locked) {
                                    addView(
                                        ImageView(context).apply {
                                            setImageResource(R.drawable.ic_lock)
                                            background = rounded(SURFACE, 9)
                                            setPadding(dp(2), dp(2), dp(2), dp(2))
                                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                        },
                                        FrameLayout.LayoutParams(dp(18), dp(18), Gravity.BOTTOM or Gravity.END),
                                    )
                                }
                            },
                            LinearLayout.LayoutParams(0, dp(48), 1f),
                        )
                    }
                },
            )
        }
    }

    /** What the note is about, and a dot for each note there is, with this one lit. */
    private fun noteHeader(tip: Tip, tips: List<Tip>): View = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(
            ImageView(context).apply {
                setImageResource(topicIcon(tip.topic))
                background = rounded(SURFACE_RAISED, 14)
                setPadding(dp(6), dp(6), dp(6), dp(6))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            LinearLayout.LayoutParams(dp(28), dp(28)),
        )
        addView(label(tr(tip.topic), 13f), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        if (tips.size > 1) {
            val current = tips.indexOf(tip)
            addView(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    contentDescription = tr("Note %1 of %2", current + 1, tips.size)
                    tips.indices.forEach { index ->
                        addView(
                            View(context).apply { background = rounded(if (index == current) ACCENT else MUTED_TEXT, 3).apply { alpha = if (index == current) 255 else 110 } },
                            LinearLayout.LayoutParams(dp(if (index == current) 12 else 5), dp(5)).apply { marginStart = dp(4) },
                        )
                    }
                },
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) },
            )
        }
    }

    private fun topicIcon(topic: String) = when (topic) {
        "Palette" -> R.drawable.ic_palette
        "Values" -> R.drawable.ic_adjust
        "Light" -> R.drawable.ic_fx_light
        "Silhouette" -> R.drawable.ic_figure
        "Your references" -> R.drawable.ic_references
        "Next step" -> R.drawable.ic_brush
        "Composition", "Perspective" -> R.drawable.ic_view
        else -> R.drawable.ic_companion
    }

    /** One tap from a note to the tool that helps with it. */
    private fun noteChip(tip: Tip): View? {
        fun toggle(active: Boolean, on: String, off: String, change: () -> Unit) = smallChip(if (active) off else on, true) {
            change()
            canvas.post { applyViewOptions() }
            rerender("companion", ::companionPanel)
        }
        fun open(name: String, run: () -> Unit) = smallChip(name, true) {
            closePanel()
            run()
        }
        return when (tip.action) {
            NoteAction.SEE_VALUES -> toggle(viewMode == 1, tr("See in gray"), tr("Back to color")) {
                viewMode = if (viewMode == 1) 0 else 1
            }
            NoteAction.CHECK_SHAPES -> toggle(viewMode == 2, tr("See big shapes"), tr("Back to color")) {
                viewMode = if (viewMode == 2) 0 else 2
            }
            NoteAction.SHOW_THIRDS -> toggle(guide == 1, tr("Show thirds"), tr("Hide thirds")) {
                guide = if (guide == 1) 0 else 1
            }
            NoteAction.OPEN_COLORS -> open(tr("Open colors")) {
                colorBeforePanel = canvas.brushColor
                showPanel("color", colorPanel())
            }
            NoteAction.OPEN_GUIDES -> open(tr("Open guides")) { showPanel("view", viewPanel()) }
            NoteAction.BLOCK_IN -> open(tr("Use Chalk")) {
                BrushKind.entries.firstOrNull { it.id == "chalk" }?.let(::selectTool)
            }
            NoteAction.SHADOW_LAYER -> open(tr("Add a shadow layer")) {
                addLayer()
                activeLayer()?.let { layer -> editLayers(structural = false) { layer.blend = 1 } }
            }
            NoteAction.OPEN_REFERENCE -> {
                val file = referenceMatch?.let { matchedFiles.getOrNull(it.closest) }
                if (file == null || references.containsKey(file.name)) null else open(tr("Open this reference")) { toggleReference(file) }
            }
            null -> null
        }
    }

    /** The Flat white waits for its purchase, unless it's already your companion from an earlier version. */
    private fun isLocked(look: CompanionLook) =
        look == CompanionLook.FLAT_WHITE && !flatWhite.owned && companion.look != CompanionLook.FLAT_WHITE

    /** Shows the Flat white steaming, and offers it through Google Play. */
    private fun offerFlatWhite() {
        val dialog = android.app.Dialog(this)
        val body = column().apply {
            background = rounded(SURFACE, 20)
            setPadding(dp(22), dp(20), dp(22), dp(20))
            gravity = Gravity.CENTER_HORIZONTAL
            addView(
                CompanionView(context).apply {
                    look = CompanionLook.FLAT_WHITE
                    bodyColor = canvas.brushColor
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LinearLayout.LayoutParams(dp(96), dp(96)),
            )
            gapped(label(tr("Flat white"), 18f).apply { gravity = Gravity.CENTER })
            gapped(
                label(tr("A steaming flat white that keeps you company, even while it hides. Buying it supports Cappuccino, which stays free and ad-free for everyone."), 14f, MUTED_TEXT)
                    .apply { gravity = Gravity.CENTER },
            )
            val price = flatWhite.price
            gapped(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER
                    addView(smallChip(tr("Not now")) { dialog.dismiss() })
                    if (price != null) {
                        addView(
                            smallChip(tr("Support Cappuccino · %1", price), true) {
                                dialog.dismiss()
                                pendingFlatWhite = true
                                if (!flatWhite.buy(this@MainActivity)) say(tr("Google Play couldn't open the purchase. Try again in a moment."))
                            },
                            LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) },
                        )
                    }
                },
            )
            if (price == null) gapped(label(tr("Buying it needs Google Play. Install Cappuccino from the Play Store, then try again."), 12f, MUTED_TEXT).apply { gravity = Gravity.CENTER })
        }
        dialog.setContentView(body)
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setLayout(min(dp(400), resources.displayMetrics.widthPixels - dp(32)), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()
    }

    /** Once Play confirms the purchase, the Flat white joins you right away. */
    private fun flatWhiteChanged() = runOnUiThread {
        if (isDestroyed) return@runOnUiThread
        if (flatWhite.owned && pendingFlatWhite) {
            pendingFlatWhite = false
            chooseCompanion(CompanionLook.FLAT_WHITE)
            say(tr("Thank you for supporting Cappuccino!"), long = true)
        }
        rerender("companion", ::companionPanel)
    }

    private fun chooseCompanion(look: CompanionLook) {
        companion.look = look
        preferences.edit().putString("mascot", look.name).apply()
        peek?.look = look
        peekHands?.look = look
        rerender("companion", ::companionPanel)
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun LinearLayout.gapped(view: View) {
        addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    private fun wrapRow(views: List<View>) = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        addView(
            LinearLayout(context).apply {
                views.forEach {
                    addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
                }
            },
        )
    }

    private fun toolGrid(
        kinds: List<BrushKind>,
        previewColor: Int,
        favorites: Set<String> = emptySet(),
    ) = GridLayout(this).apply {
        columnCount = 2
        kinds.forEach { kind ->
            val selected = canvas.brushKind == kind
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = rounded(SURFACE_RAISED, 12).apply { if (selected) setStroke(dp(2), ACCENT) }
                    setPadding(dp(8), dp(4), dp(8), dp(8))
                    setOnClickListener {
                        selectTool(kind)
                        closePanel()
                    }
                    if (!kind.isEraser) {
                        setOnLongClickListener {
                            toggleFavorite(kind)
                            true
                        }
                    }
                    addView(BrushPreview(context, kind, previewColor), LinearLayout.LayoutParams(-1, dp(48)))
                    addView(label(if (kind.id in favorites) "★ ${tr(kind.label)}" else tr(kind.label), 13f))
                },
                GridLayout.LayoutParams().apply {
                    width = dp(150)
                    setMargins(dp(3), dp(3), dp(3), dp(3))
                },
            )
        }
    }

    private fun favoriteIds(): Set<String> = preferences.getStringSet("favorites", emptySet()).orEmpty()

    private fun toggleFavorite(kind: BrushKind) {
        val favorites = favoriteIds().toMutableSet()
        if (!favorites.remove(kind.id)) favorites.add(kind.id)
        preferences.edit().putStringSet("favorites", favorites).apply()
        rerender("brushes", ::brushPanel)
    }

    private fun brushFamilies(): List<Pair<String, List<BrushKind>>> {
        val favorites = favoriteIds()
        val all = BrushKind.BRUSH_FAMILIES.flatMap { it.second } + customBrushes
        return buildList {
            if (favorites.isNotEmpty()) add("★" to all.filter { it.id in favorites })
            BrushKind.BRUSH_FAMILIES.forEach { (name, kinds) -> add(tr(name) to kinds) }
            if (customBrushes.isNotEmpty()) add(tr("Mine") to customBrushes.toList())
        }
    }

    private fun brushPanel(): View = column().apply {
        addView(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(label(tr("Brushes"), 16f), LinearLayout.LayoutParams(0, -2, 1f))
                addView(iconButton(R.drawable.ic_add, tr("New brush")) { openBrushEditor(null) })
            },
        )
        val active = canvas.brushKind
        // Picking a brush and tuning it are side by side, so neither waits at the bottom of a scroll.
        addView(
            segmented(listOf(tr("Library"), tr("Look"), tr("Feel")), brushPage) {
                brushPage = it
                rerender("brushes", ::brushPanel)
            },
        )
        if (brushPage == 1) {
            brushPaint(active)
            return@apply
        }
        if (brushPage == 2) {
            brushFeel(active)
            return@apply
        }
        val recent = recentBrushes()
        if (recent.size > 1) {
            gapped(
                wrapRow(
                    recent.map { kind ->
                        smallChip(tr(kind.label), kind === active) {
                            selectTool(kind)
                            rerender("brushes", ::brushPanel)
                        }
                    },
                ),
            )
        }
        val families = brushFamilies()
        val family = families.firstOrNull { it.first == brushTab }
            ?: families.firstOrNull { active in it.second }
            ?: families.first()
        gapped(
            segmented(families.map { it.first }, families.indexOf(family)) {
                brushTab = families[it].first
                rerender("brushes", ::brushPanel)
            },
        )
        val color = if (Color.luminance(canvas.brushColor) < 0.08f) TEXT_COLOR else canvas.brushColor
        gapped(toolGrid(family.second, color, favoriteIds()))
        gapped(label(tr("Hold a brush to add it to ★."), 12f, MUTED_TEXT))
    }

    /** What the brush you're on puts down: its color variety, tip, wetness, and paper. */
    private fun LinearLayout.brushPaint(active: BrushKind) {
        gapped(label(tr(active.label), 13f))
        gapped(varietyRow(active))
        gapped(label(tr("Shape"), 12f, MUTED_TEXT))
        addView(shapeRow(active))
        val follows = canvas.followChoices[active.id] ?: active.followStroke
        gapped(
            segmented(listOf(tr("Turn with the pen"), tr("Turn with the stroke")), if (follows) 1 else 0) {
                preferences.edit().putBoolean("follow-${active.id}", it == 1).apply()
                applyShape(active)
            },
        )
        fun change(surface: BrushSurface) {
            preferences.edit().putString("surface-${active.id}", "${surface.wet},${surface.paper},${surface.depth}").apply()
            applyShape(active)
        }
        fun surface() = canvas.surfaces[active.id] ?: active.surface
        if (active.mode == BrushMode.PAINT) {
            addView(toolSlider(tr("Wet: mixes with the paint under it"), (surface().wet * 100).roundToInt()) {
                change(surface().copy(wet = it / 100f))
            })
        }
        gapped(label(tr("Paper"), 12f, MUTED_TEXT))
        addView(
            segmented(PAPERS.map { tr(it) }, surface().paper) {
                change(surface().copy(paper = it))
                rerender("brushes", ::brushPanel)
            },
        )
        if (surface().paper > 0) {
            addView(toolSlider(tr("Grain: press harder to fill it in"), (surface().depth * 100).roundToInt()) {
                change(surface().copy(depth = it / 100f))
            })
        }
    }

    /** How the brush you're on answers your hand: steadiness, taper, speed, tilt, and pressure. */
    private fun LinearLayout.brushFeel(active: BrushKind) {
        gapped(label(tr(active.label), 13f))
        addView(toolSlider(tr("Stabilizer"), (toolFor(active).stabilizer * 100).roundToInt()) {
            toolFor(active).stabilizer = it / 100f
            canvas.stabilizerStrength = it / 100f
        })
        addView(toolSlider(tr("Taper"), (canvas.brushTaper * 100).roundToInt()) {
            canvas.brushTaper = it / 100f
            preferences.edit().putFloat("taper-${active.id}", canvas.brushTaper).apply()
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

    private fun toolSlider(name: String, value: Int, change: (Int) -> Unit): View = column().apply {
        gapped(label(name, 12f, MUTED_TEXT))
        addView(
            SeekBar(context).apply {
                max = 100
                progress = value
                contentDescription = name
                progressTintList = ColorStateList.valueOf(ACCENT)
                thumbTintList = ColorStateList.valueOf(ACCENT)
                onChange(change)
            },
        )
    }

    /**
     * Color variety: how far each stroke and dab of this brush strays into close tones of your
     * color, with a strip of the tones it can reach.
     */
    private fun varietyRow(kind: BrushKind): View = column().apply {
        val value = label("${(canvas.colorVariety * 100).roundToInt()}%", 12f)
        val strip = LinearLayout(context)
        fun showTones() {
            strip.removeAllViews()
            val random = java.util.Random(VARIETY_PREVIEW_SEED)
            repeat(VARIETY_PREVIEW_TONES) {
                strip.addView(
                    View(context).apply { background = rounded(kind.strokeColor(canvas.brushColor, random, canvas.colorVariety), 6) },
                    LinearLayout.LayoutParams(0, dp(14), 1f).apply { if (it > 0) marginStart = dp(3) },
                )
            }
        }
        addView(
            LinearLayout(context).apply {
                addView(label(tr("Color variety"), 12f, MUTED_TEXT), LinearLayout.LayoutParams(0, -2, 1f))
                addView(value)
            },
        )
        addView(
            SeekBar(context).apply {
                max = 100
                progress = (canvas.colorVariety * 100).roundToInt()
                contentDescription = tr("Color variety")
                progressTintList = ColorStateList.valueOf(ACCENT)
                thumbTintList = ColorStateList.valueOf(ACCENT)
                onChange {
                    canvas.colorVariety = it / 100f
                    value.text = "$it%"
                    preferences.edit().putFloat("variety-${kind.id}", canvas.colorVariety).apply()
                    showTones()
                }
            },
        )
        showTones()
        addView(strip, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(4), dp(2), dp(4), 0) })
    }

    private var exportingBrush: BrushKind? = null

    private fun exportBrush(brush: BrushKind) {
        exportingBrush = brush
        startActivityForResult(
            Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                .putExtra(Intent.EXTRA_TITLE, "${tr(brush.label)}.$BRUSH_EXTENSION"),
            SAVE_BRUSH,
        )
    }

    private fun importBrush() {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),
            PICK_BRUSH_FILE,
        )
    }

    /** Adds the brushes in a Cappuccino brush file, or a Procreate .brush or .brushset. */
    private fun importBrushFile(uri: android.net.Uri) {
        val bytes = runCatching { contentResolver.openInputStream(uri)!!.use { it.readBytes() } }.getOrNull()
        val fileName = runCatching {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull().orEmpty().substringBeforeLast('.').ifBlank { tr("Imported brush") }
        val found = ArrayList<BrushKind>()
        if (bytes != null) {
            brushFromJson(String(bytes), UUID.randomUUID().toString())?.let(found::add)
            if (found.isEmpty()) {
                val shapes = procreateBrushes(bytes)
                shapes.forEachIndexed { index, brush ->
                    val bitmap = BitmapFactory.decodeByteArray(brush.shape, 0, brush.shape.size) ?: return@forEachIndexed
                    val label = if (shapes.size == 1) fileName else "$fileName ${index + 1}"
                    found.add(procreateBrush(UUID.randomUUID().toString(), label, tipFrom(bitmap, whitePaints = true), brush.hasGrain))
                }
            }
        }
        if (found.isEmpty()) {
            say(tr("Couldn't read this brush. Pick a .cappbrush, .brush, or .brushset file."), long = true)
            return
        }
        found.forEach {
            store.saveBrush(it)
            customBrushes.add(it)
        }
        selectTool(found.first())
        brushTab = tr("Mine")
        brushPage = 0
        say(if (found.size == 1) tr("Added %1 to Mine", found.first().label) else tr("Added %1 brushes to Mine", found.size))
        rerender("brushes", ::brushPanel)
    }

    private fun deleteBrush(brush: BrushKind) {
        store.deleteBrush(brush.id)
        customBrushes.removeAll { it.id == brush.id }
        selectTool(BrushKind.INK)
        rerender("brushes", ::brushPanel)
    }

    private fun openBrushEditor(base: BrushKind?) {
        editingBrush = base
        draftTip = base?.tip
        closePanel()
        showPanel("brushEditor", brushEditor(base ?: BrushKind.INK, base != null))
    }

    private fun draftBrush(source: BrushKind, name: String, shape: FloatArray) = BrushKind(
        editingBrush?.id ?: UUID.randomUUID().toString(), name.ifBlank { tr("My brush") },
        shape[0], shape[1], shape[2], shape[3], shape[4], shape[5], source.defaultSize,
        tip = draftTip, custom = true,
        scatter = shape.getOrElse(6) { 0f }, sizeJitter = shape.getOrElse(7) { 0f },
        angleJitter = shape.getOrElse(8) { 0f }, shadeJitter = shape.getOrElse(9) { 0f },
        hueJitter = shape.getOrElse(10) { 0f }, strokeJitter = shape.getOrElse(11) { 0f },
        surface = canvas.surfaces[source.id] ?: source.surface,
    )

    private fun brushEditor(source: BrushKind, editing: Boolean): View = column().apply {
        addView(label(if (editing) tr("Edit brush") else tr("New brush"), 16f))
        val shape = floatArrayOf(
            source.minScale, source.spacing, source.flow, source.pressureFlow, source.hardness, source.grain,
            source.scatter, source.sizeJitter, source.angleJitter, source.shadeJitter,
            source.hueJitter, source.strokeJitter,
        )
        val name = EditText(context).apply {
            setText(if (editing) source.label else "")
            hint = tr("Brush name")
            setTextColor(TEXT_COLOR)
            setHintTextColor(MUTED_TEXT)
            isSingleLine = true
        }
        gapped(name)
        val preview = FrameLayout(context)
        fun refresh() {
            preview.removeAllViews()
            preview.addView(BrushPreview(context, draftBrush(source, name.text.toString(), shape), TEXT_COLOR))
        }
        refresh()
        gapped(preview.apply { minimumHeight = dp(64) })
        preview.layoutParams.height = dp(64)
        listOf(
            Triple(tr("Size taper"), 0, 1f),
            Triple(tr("Spacing"), 1, 0.5f),
            Triple(tr("Flow"), 2, 1f),
            Triple(tr("Pressure fade"), 3, 1f),
            Triple(tr("Hardness"), 4, 1f),
            Triple(tr("Grain"), 5, 1f),
            Triple(tr("Scatter"), 6, 2f),
            Triple(tr("Size variation"), 7, 1f),
            Triple(tr("Angle variation"), 8, 1f),
            Triple(tr("Shade variation"), 9, 1f),
            Triple(tr("Hue variation"), 10, 1f),
            Triple(tr("Color per stroke"), 11, 1f),
        ).forEach { (title, index, range) ->
            addView(toolSlider(title, (shape[index] / range * 100).roundToInt()) {
                shape[index] = maxOf(if (index >= 6) 0f else 0.02f, it / 100f * range)
                refresh()
            })
        }
        gapped(
            wrapRow(
                listOf(
                    smallChip(if (draftTip == null) tr("Import tip") else tr("Replace tip")) {
                        pendingBrushName = name.text.toString()
                        pendingBrushShape = shape
                        startActivityForResult(
                            Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"),
                            PICK_TIP,
                        )
                    },
                    smallChip(tr("Save"), true) {
                        val brush = draftBrush(source, name.text.toString(), shape)
                        store.saveBrush(brush)
                        customBrushes.removeAll { it.id == brush.id }
                        customBrushes.add(brush)
                        closePanel()
                        selectTool(brush)
                    },
                ),
            ),
        )
    }

    /** A tip from an image: dark paints, or with [whitePaints], light paints, as Procreate shapes do. */
    private fun tipFrom(bitmap: Bitmap, whitePaints: Boolean = false): ByteArray {
        val size = BRUSH_TIP_SIZE
        val scaled = Bitmap.createScaledBitmap(bitmap, size, size, true)
        val pixels = IntArray(size * size)
        scaled.getPixels(pixels, 0, size, 0, 0, size, size)
        return ByteArray(size * size) { index ->
            val pixel = pixels[index]
            val light = Color.luminance(pixel or Color.BLACK)
            ((if (whitePaints) light else 1f - light) * Color.alpha(pixel)).toInt().toByte()
        }
    }

    private fun showPickRing(color: Int, x: Float, y: Float) {
        val size = dp(112)
        val ring = pickView ?: PickRing(this, canvas.brushColor).also { view ->
            pickView = view
            pickRing = PopupWindow(view, size, size).apply {
                isClippingEnabled = false
                isTouchable = false
                showAtLocation(canvas, Gravity.NO_GRAVITY, x.toInt() - size / 2, max(0, y.toInt() - size - dp(24)))
            }
        }
        ring.picked = color
        pickRing?.update(x.toInt() - size / 2, max(0, y.toInt() - size - dp(24)), -1, -1)
    }

    /** Shows the ring for a moment when a color comes from a tap, not a held pick. */
    private fun flashPickRing(color: Int, x: Float, y: Float) {
        showPickRing(color, x, y)
        setColor(color)
        handler.removeCallbacks(endPickFlash)
        handler.postDelayed(endPickFlash, PICK_FLASH_MS)
    }

    internal val pickRingShowing get() = pickRing != null
    internal val stickerReady get() = stickerAlpha != null
    internal fun topLayer() = document.layers.lastOrNull()
    internal fun deleteLayerBelowForTest() {
        document.layers.firstOrNull { !it.sticker }?.let {
            editLayers(structural = false) { it.visible = false }
        }
    }
    internal val companionLook get() = companion.look

    private fun hidePickRing() {
        handler.removeCallbacks(endPickFlash)
        pickView?.let {
            setColor(it.picked)
            rememberColor()
        }
        pickRing?.dismiss()
        pickRing = null
        pickView = null
    }

    private fun toolsPanel(): View = column().apply {
        addView(label(tr("Tools"), 16f))
        val selecting = canvas.selectionTool != SelectionTool.NONE
        val paintTools = listOf(
            Triple(BrushKind.SMUDGE, R.drawable.ic_smudge, tr("Blend colors")),
            Triple(BrushKind.CLONE, R.drawable.ic_clone, tr("Paint with another spot")),
            Triple(BrushKind.FILL, R.drawable.ic_fill, tr("Fill an area")),
            Triple(BrushKind.GRADIENT, R.drawable.ic_gradient, tr("Fade a color")),
            Triple(BrushKind.LASSO_FILL, R.drawable.ic_lasso_fill, tr("Fill a shape you draw")),
        )
        gapped(
            tileGrid(
                paintTools.map { (kind, icon, _) ->
                    val chosen = canvas.brushKind === kind || (kind === BrushKind.SMUDGE && canvas.brushKind.mode == BrushMode.SMUDGE)
                    iconTile(icon, tr(kind.label), !selecting && chosen) {
                        canvas.selectionTool = SelectionTool.NONE
                        selectTool(kind)
                        closePanel()
                    }
                } + listOf(
                    iconTile(R.drawable.ic_select, tr("Lasso"), canvas.selectionTool == SelectionTool.LASSO) {
                        startSelection(SelectionTool.LASSO)
                    },
                    iconTile(R.drawable.ic_wand, tr("Magic wand"), canvas.selectionTool == SelectionTool.WAND) {
                        startSelection(SelectionTool.WAND)
                    },
                ),
                columns = 3,
            ),
        )
        gapped(
            wrapRow(
                listOf(
                    smallChip(
                        if (canvas.brushKind.mode == BrushMode.SMUDGE && canvas.brushKind !== BrushKind.SMUDGE) {
                            tr("Smudging with %1", tr(canvas.brushKind.label))
                        } else {
                            tr("Smudge with a brush")
                        },
                    ) {
                        closePanel()
                        showPanel("tools", brushPicker(tr("Smudge with a brush"), BrushKind::smudging))
                    },
                ),
            ),
        )
        if (canvas.brushKind === BrushKind.CLONE) {
            gapped(label(tr("Drag the ring to where you want to copy from, then paint. It keeps the same distance from your brush."), 12f, MUTED_TEXT))
        }
        // The outline shape applies to the lasso and the lasso fill.
        gapped(label(tr("Lasso shape"), 12f, MUTED_TEXT))
        addView(
            segmented(LassoShape.entries.map { tr(it.label) }, canvas.lassoShape.ordinal) { index ->
                hideLasso()
                canvas.lassoShape = LassoShape.entries[index]
                preferences.edit().putString("lassoShape", canvas.lassoShape.name).apply()
                rerender("tools", ::toolsPanel)
            },
        )
        // One line on what the tool in use does, instead of a caption on every tile.
        val detail = when {
            canvas.selectionTool == SelectionTool.LASSO -> tr("Draw around an area")
            canvas.selectionTool == SelectionTool.WAND -> tr("Pick a color area")
            else -> paintTools.firstOrNull { it.first === canvas.brushKind }?.third
        }
        detail?.let { gapped(label(it, 12f, MUTED_TEXT)) }
    }

    internal fun startSelection(tool: SelectionTool, mode: Int = 0) {
        lastSelectionTool = tool
        selectionMode = mode
        canvas.selectionTool = tool
        markTools()
        closePanel()
        showSelectionBar()
        say(if (tool == SelectionTool.WAND) tr("Tap a color area with your pen") else lassoHint())
    }

    private fun lassoHint() = when (canvas.lassoShape) {
        LassoShape.FREEHAND -> tr("Draw around an area with your pen")
        LassoShape.POLYGON -> tr("Tap each corner with your pen, then tap the first one again to close")
        else -> tr("Drag across an area with your pen")
    }

    /** Arms the last selection tool to grow or trim the selection, or puts it away on a second tap. */
    private fun armSelection(mode: Int) {
        if (canvas.selectionTool != SelectionTool.NONE && selectionMode == mode) {
            canvas.selectionTool = SelectionTool.NONE
            selectionMode = 0
            markTools()
            showSelectionBar()
        } else {
            startSelection(lastSelectionTool, mode)
        }
    }

    /** Keeps what you can do with a selection at hand, under the canvas, while there is one. */
    internal val selectionBarShown get() = selectionBar?.isShowing == true

    internal val canvasForTest get() = canvas

    private fun showSelectionBar() {
        selectionBar?.dismiss()
        selectionBar = null
        if (!hasSelection || isDestroyed) return
        val armed = canvas.selectionTool != SelectionTool.NONE
        fun button(icon: Int, name: String, on: Boolean = false, action: () -> Unit) =
            iconButton(icon, name) { action() }.apply {
                tooltipText = name
                if (on) background = rounded(ACCENT, 18)
            }
        val bar = pill().apply {
            setPadding(dp(8), dp(2), dp(8), dp(2))
            addView(button(R.drawable.ic_add, tr("Add to selection"), armed && selectionMode == 1) { armSelection(1) })
            addView(button(R.drawable.ic_subtract, tr("Remove from selection"), armed && selectionMode == 2) { armSelection(2) })
            addView(label(tr("Soft edge"), 12f, MUTED_TEXT), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            addView(
                SeekBar(context).apply {
                    max = 100
                    progress = selectionFeather
                    contentDescription = tr("Soft edge")
                    progressTintList = ColorStateList.valueOf(ACCENT)
                    thumbTintList = ColorStateList.valueOf(ACCENT)
                    onChange { value ->
                        selectionFeather = value
                        featherSelection(value * max(document.width, document.height) / FEATHER_SHARE)
                    }
                },
                LinearLayout.LayoutParams(dp(120), -2),
            )
            addView(button(R.drawable.ic_transform, tr("Transform")) { selectionToLayer(cut = true, transform = true) })
            addView(button(R.drawable.ic_copy, tr("Copy to layer")) { selectionToLayer(cut = false, transform = false) })
            addView(button(R.drawable.ic_cut, tr("Cut to layer")) { selectionToLayer(cut = true, transform = false) })
            addView(button(R.drawable.ic_invert, tr("Invert")) { canvas.act { NativeEngine.invertSelection(it) } })
            addView(button(R.drawable.ic_close, tr("Clear selection")) { clearSelection() })
        }
        selectionBar = PopupWindow(bar, -2, -2).apply {
            showAtLocation(canvas, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, dp(24))
        }
    }

    /** Fades the selection's edge over about twice [radius] canvas pixels. */
    internal fun featherSelection(radius: Int) {
        featherRadius.set(radius)
        canvas.act { NativeEngine.setSelectionFeather(it, featherRadius.get()) }
    }

    private fun markSelection(active: Boolean) {
        hasSelection = active
        selectionMode = 0
        markTools()
        showSelectionBar()
    }

    /** Selects everything drawn on [layer], so it can be moved, copied, or painted inside. */
    internal fun selectWholeLayer(layer: LayerInfo) {
        setEditingMask(false)
        closePanel()
        canvas.selectionTool = SelectionTool.NONE
        val id = layer.id
        canvas.act { engine ->
            val selected = NativeEngine.selectLayer(engine, id, 0)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (selected) markSelection(true) else say(tr("This layer is empty"))
            }
        }
    }

    internal fun clearSelection() {
        canvas.act { NativeEngine.clearSelection(it) }
        markSelection(false)
        closePanel()
    }

    private fun hideLasso() {
        lassoWindow?.dismiss()
        lassoWindow = null
        lassoOverlay.clear()
    }

    private fun finishLassoFill(path: FloatArray, erase: Boolean) {
        hideLasso()
        val color = canvas.brushColor
        val opacity = canvas.brushOpacity
        val lock = canvas.alphaLock
        val target = paintTarget()
        canvas.act { engine ->
            val changed = NativeEngine.fillPolygon(
                engine, path, Color.red(color) / 255f, Color.green(color) / 255f, Color.blue(color) / 255f,
                opacity, erase, lock,
            )
            if (changed) {
                runOnUiThread {
                    history.record(Edit.Stroke)
                    writeJournal(JournalEntry.ShapeFill(target, color, opacity, erase, lock, path))
                    markUnsaved()
                }
            }
        }
    }

    internal fun finishLasso(path: FloatArray) {
        canvas.selectionTool = SelectionTool.NONE
        hideLasso()
        val mode = selectionMode
        canvas.act { NativeEngine.setSelectionPolygon(it, path, mode) }
        markSelection(if (mode == 0) path.size >= 6 else hasSelection)
    }

    private fun finishWand(x: Int, y: Int) {
        canvas.selectionTool = SelectionTool.NONE
        val mode = selectionMode
        canvas.act { NativeEngine.selectColorAt(it, x, y, 40, mode) }
        markSelection(true)
    }

    private fun showLassoOverlay() {
        if (lassoWindow != null) return
        lassoWindow = PopupWindow(lassoOverlay, canvas.width, canvas.height).apply {
            isTouchable = false
            isClippingEnabled = false
            showAtLocation(canvas, Gravity.NO_GRAVITY, 0, 0)
        }
    }

    internal fun selectionToLayer(cut: Boolean, transform: Boolean) {
        if (onAdjustment()) return
        if (layerSlots >= maxLayers) {
            say(tr("This canvas can hold %1 layers", maxLayers), long = true)
            return
        }
        setEditingMask(false)
        val id = document.nextLayerId++
        engineLayers.add(id)
        canvas.act { NativeEngine.copySelectionToLayer(it, id, cut) }
        editLayers(pixels = cut) {
            val index = document.layers.indexOfFirst { it.id == document.activeLayer } + 1
            document.layers.add(index, LayerInfo(id, tr("Selection %1", id)))
            document.activeLayer = id
        }
        clearSelection()
        if (transform) startTransform()
    }

    private fun previewGradient(points: FloatArray) {
        val color = canvas.brushColor
        val rgb = floatArrayOf(Color.red(color) / 255f, Color.green(color) / 255f, Color.blue(color) / 255f)
        canvas.act { NativeEngine.setGradientPreview(it, true, points, rgb) }
    }

    private fun finishGradient() {
        canvas.act { NativeEngine.commitGradient(it) }
        history.record(Edit.Stroke)
        markUnsaved()
    }

    private fun adjustPanel(): View = column().apply {
        addView(label(tr("Adjust layer"), 16f))
        adjustment = floatArrayOf(0f, 1f, 0f, 0f, 0f, 0f)
        pushAdjustment()
        fun slider(title: String, index: Int, low: Float, high: Float, start: Int) {
            addView(toolSlider(title, start) {
                adjustment[index] = low + (high - low) * it / 100f
                pushAdjustment()
            })
        }
        slider(tr("Hue"), 0, -0.5f, 0.5f, 50)
        slider(tr("Saturation"), 1, 0f, 2f, 50)
        slider(tr("Brightness"), 2, -0.5f, 0.5f, 50)
        slider(tr("Shadows"), 3, -0.5f, 0.5f, 50)
        slider(tr("Midtones"), 4, -0.5f, 0.5f, 50)
        slider(tr("Highlights"), 5, -0.5f, 0.5f, 50)
        gapped(
            wrapRow(
                listOf(
                    smallChip(tr("Cancel")) { closePanel() },
                    smallChip(tr("Apply"), true) {
                        panelKey = ""
                        panel?.dismiss()
                        applyAdjustment()
                    },
                ),
            ),
        )
    }

    private fun filterPanel(): View = column().apply {
        addView(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(label(tr("Filters"), 16f), LinearLayout.LayoutParams(0, -2, 1f))
                // Which layer it lands on, since the panel covers the layer list.
                activeLayer()?.let { layer ->
                    addView(
                        label(layer.name, 12f, MUTED_TEXT).apply {
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.END
                            maxWidth = dp(140)
                        },
                    )
                }
            },
        )
        val kinds = (FILTERS + CURVES_KIND).associateBy { it.id }
        gapped(
            segmented(FILTER_GROUPS.map { tr(it.first) }, filterGroup) {
                filterGroup = it
                chooseFilter(kinds.getValue(FILTER_GROUPS[it].second.first()))
            },
        )
        gapped(tileGrid(FILTER_GROUPS[filterGroup].second.map(kinds::getValue).map { kind -> iconTile(filterIcon(kind), tr(kind.label), kind === filter) { chooseFilter(kind) } }))
        gapped(label(tr(filter.about), 12f, MUTED_TEXT))
        if (filter === CURVES_KIND) {
            gapped(
                segmented(CURVE_CHANNELS.map { tr(it) }, curveChannel) {
                    curveChannel = it
                    rerender("filter", ::filterPanel)
                },
            )
            gapped(
                CurvesEditor(context, curves[curveChannel], CURVE_COLORS[curveChannel]) { pushFilter() },
            )
        }
        // Its place on the canvas is set by dragging there, so those two need no sliders.
        val placed = if (filter.place >= 0) filter.place..filter.place + 1 else IntRange.EMPTY
        filter.sliders.forEachIndexed { index, slider -> if (index !in placed) addView(filterSlider(slider, index)) }
        if (filter.usesColor) {
            gapped(label(tr("Color"), 12f, MUTED_TEXT))
            gapped(filterColors())
        }
        gapped(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(compareChip())
                addView(smallChip(tr("Reset")) { chooseFilter(filter) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
                addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
                addView(smallChip(tr("Cancel")) { closePanel() })
                addView(
                    smallChip(tr("Apply"), true) {
                        panelKey = ""
                        panel?.dismiss()
                        stopPlacingFilter()
                        commitFilter()
                    },
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) },
                )
            },
        )
    }

    private fun filterIcon(kind: FilterKind) = when (kind.id) {
        1 -> R.drawable.ic_fx_blur
        2 -> R.drawable.ic_fx_motion
        3 -> R.drawable.ic_fx_sharpen
        4 -> R.drawable.ic_fx_noise
        5 -> R.drawable.ic_fx_gradient_map
        6 -> R.drawable.ic_fx_levels
        7 -> R.drawable.ic_fx_depth
        8 -> R.drawable.ic_fx_light
        10 -> R.drawable.ic_fx_balance
        11 -> R.drawable.ic_fx_recolor
        12 -> R.drawable.ic_fx_bloom
        13 -> R.drawable.ic_fx_halftone
        14 -> R.drawable.ic_fx_chromatic
        15 -> R.drawable.ic_fx_glitch
        16 -> R.drawable.ic_fx_zoom
        17 -> R.drawable.ic_fx_lamp
        18 -> R.drawable.ic_fx_rim
        19 -> R.drawable.ic_fx_rays
        20 -> R.drawable.ic_fx_shadow
        21 -> R.drawable.ic_fx_daylight
        22 -> R.drawable.ic_fx_paper
        23 -> R.drawable.ic_fx_impasto
        24 -> R.drawable.ic_fx_watercolor
        25 -> R.drawable.ic_fx_hue
        else -> R.drawable.ic_fx_curves
    }

    /** A slider with its name on the left and its value, in pixels, degrees, or percent, on the right. */
    private fun filterSlider(
        slider: FilterSlider, index: Int, values: FloatArray = filterValues, push: () -> Unit = ::pushFilter,
    ): View = column().apply {
        val span = slider.high - slider.low
        val value = label(tr(filterValueText(slider, values[index])), 12f)
        gapped(
            LinearLayout(context).apply {
                addView(label(tr(slider.label), 12f, MUTED_TEXT), LinearLayout.LayoutParams(0, -2, 1f))
                addView(value)
            },
        )
        addView(
            SeekBar(context).apply {
                max = FILTER_STEPS
                progress = ((values[index] - slider.low) / span * FILTER_STEPS).roundToInt()
                contentDescription = tr(slider.label)
                progressTintList = ColorStateList.valueOf(ACCENT)
                thumbTintList = ColorStateList.valueOf(ACCENT)
                onChange {
                    values[index] = slider.low + span * it / FILTER_STEPS
                    value.text = tr(filterValueText(slider, values[index]))
                    push()
                }
            },
        )
    }

    /** Your color and recent ones, for the filters that tint; picking one updates the preview. */
    private fun filterColors(): View = colorRow(canvas.brushColor) { color ->
        setColor(color)
        pushFilter()
        rerender("filter", ::filterPanel)
    }

    /** [current], your color, and recent ones, with [current] marked. */
    private fun colorRow(current: Int, pick: (Int) -> Unit): View = LinearLayout(this).apply {
        (listOf(current, canvas.brushColor) + recentColors).distinct().take(8).forEach { color ->
            addView(
                View(context).apply {
                    background = if (color == current) swatchBackground(color) else rounded(color, 12)
                    contentDescription = tr("Color swatch")
                    setOnClickListener { pick(color) }
                },
                LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(8) },
            )
        }
    }

    /** Held down, shows the layer as it was; let go and the filter is back. */
    @SuppressLint("ClickableViewAccessibility")
    private fun compareChip(show: (Boolean) -> Unit = { showFilter(it) }): View = smallChip(tr("Compare")) { }.apply {
        contentDescription = tr("Hold to see the layer without the filter")
        setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    background = rounded(ACCENT, 14)
                    show(false)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    background = rounded(SURFACE_RAISED, 14)
                    show(true)
                }
            }
            true
        }
    }

    /** Moves a filter's lamp, or whatever else it places, with one finger while its panel is open. */
    private fun filterTouch(event: MotionEvent): Boolean {
        val place = filter.place
        if (panelKey != "filter" || place < 0) return touchBeforeFilter?.invoke(event) ?: false
        if (event.pointerCount > 1) return true
        val spot = canvas.screenToCanvas(event.x, event.y)
        filterValues[place] = (spot[0] / document.width).coerceIn(0f, 1f)
        filterValues[place + 1] = (spot[1] / document.height).coerceIn(0f, 1f)
        pushFilter()
        if (event.actionMasked == MotionEvent.ACTION_UP) rerender("filter", ::filterPanel)
        return true
    }

    private fun chooseFilter(kind: FilterKind) {
        if (kind === CURVES_KIND) {
            curves = List(CURVE_CHANNELS.size) { straightCurve() }
            curveChannel = 0
        }
        filter = kind
        filterGroup = FILTER_GROUPS.indexOfFirst { kind.id in it.second }.coerceAtLeast(0)
        filterValues = FloatArray(FILTER_VALUES).also { values -> kind.sliders.forEachIndexed { i, s -> values[i] = s.start } }
        pushFilter()
        rerender("filter", ::filterPanel)
    }

    // --- Adjustment layers -----------------------------------------------------------------------

    /**
     * Adds a layer that recolors everything below it and stays editable. A selection limits where it
     * shows, as with masks: its own paint hides it.
     */
    internal fun addAdjustment(kind: FilterKind = HUE_KIND) {
        if (layerSlots >= maxLayers) {
            say(tr("This canvas can hold %1 layers", maxLayers), long = true)
            return
        }
        setEditingMask(false)
        val id = document.nextLayerId++
        engineLayers.add(id)
        canvas.act {
            NativeEngine.createLayer(it, id)
            NativeEngine.hideOutsideSelection(it, id)
            NativeEngine.clearSelection(it)
        }
        markSelection(false)
        editLayers {
            val active = activeLayer()
            val index = document.layers.indexOfLast { it.id == active?.id } + 1
            document.layers.add(
                index,
                LayerInfo(id, tr(kind.label), groupId = active?.groupId ?: 0, adjust = Adjustment.of(kind, canvas.brushColor)),
            )
            document.activeLayer = id
        }
        openAdjustment()
    }

    internal fun openAdjustment() {
        if (activeLayer()?.adjust == null) return
        closePanel()
        curveChannel = 0
        showPanel("adjustment", adjustmentPanel())
    }

    /** Changes the active adjustment. A run of changes, such as a slider drag, undoes in one step. */
    internal fun setAdjustmentLayer(adjust: Adjustment) {
        val id = activeLayer()?.takeIf { it.adjust != null }?.id ?: return
        editLayers(mergeKey = "adjust$id-${adjust.kind}", structural = false) { layerById(id)?.adjust = adjust }
    }

    private fun chooseAdjustment(kind: FilterKind) {
        val layer = activeLayer() ?: return
        val before = ADJUSTMENT_KINDS.firstOrNull { it.id == layer.adjust?.kind }
        editLayers(structural = false) {
            // It keeps a name you gave it, and otherwise goes by what it does.
            if (before != null && layer.name == tr(before.label)) layer.name = tr(kind.label)
            layer.adjust = Adjustment.of(kind, layer.adjust?.color ?: canvas.brushColor)
        }
        curveChannel = 0
        rerender("adjustment", ::adjustmentPanel)
    }

    /** True, with a word about it, when the active layer has no paint of its own to work on. */
    private fun onAdjustment(): Boolean {
        if (activeLayer()?.adjust == null) return false
        say(tr("This layer only changes color. Pick a layer with paint first."))
        return true
    }

    private fun adjustmentPanel(): View = column().apply {
        val layer = activeLayer() ?: return@apply
        val adjust = layer.adjust ?: return@apply
        val kind = ADJUSTMENT_KINDS.first { it.id == adjust.kind }
        addView(label(tr("Adjustment layer"), 16f))
        gapped(label(tr("Recolors everything below it. Paint on it to hide the effect, and erase to bring it back."), 12f, MUTED_TEXT))
        gapped(tileGrid(ADJUSTMENT_KINDS.map { each -> iconTile(filterIcon(each), tr(each.label), each === kind) { if (each !== kind) chooseAdjustment(each) } }, columns = 4))
        if (kind === CURVES_KIND) {
            gapped(
                segmented(CURVE_CHANNELS.map { tr(it) }, curveChannel) {
                    curveChannel = it
                    rerender("adjustment", ::adjustmentPanel)
                },
            )
            val lines = adjust.curves.map { line -> line.map { it.toFloatArray() }.toMutableList() }
            gapped(
                CurvesEditor(context, lines[curveChannel], CURVE_COLORS[curveChannel]) {
                    setAdjustmentLayer(adjust.with(curves = lines.map { line -> line.map { it.toList() } }))
                },
            )
        }
        val values = adjust.values.toFloatArray()
        fun push() = setAdjustmentLayer((activeLayer()?.adjust ?: adjust).with(values = values.toList()))
        kind.sliders.forEachIndexed { index, slider -> addView(filterSlider(slider, index, values, ::push)) }
        if (kind.usesColor) {
            gapped(label(tr("Color"), 12f, MUTED_TEXT))
            gapped(
                colorRow(adjust.color) { color ->
                    setAdjustmentLayer((activeLayer()?.adjust ?: adjust).with(color = color))
                    rerender("adjustment", ::adjustmentPanel)
                },
            )
        }
        gapped(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    compareChip { shown ->
                        if (shown) {
                            syncLayers(structural = false)
                        } else {
                            canvas.act { NativeEngine.setLayerProperties(it, layer.id, 1f, false, 0, layer.clip) }
                        }
                    }.apply { contentDescription = tr("Hold to see the artwork without this adjustment") },
                )
                addView(smallChip(tr("Reset")) { chooseAdjustment(kind) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
                addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
                addView(
                    smallChip(tr("Remove")) {
                        closePanel()
                        activeLayer()?.let(::deleteLayer)
                    },
                )
                addView(smallChip(tr("Done"), true) { closePanel() }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            },
        )
    }

    // --- Figure guide ---------------------------------------------------------------------------

    private fun bodyPoints() = document.body.toFloatArray()
    private fun facePoints() = document.face.toFloatArray()

    private fun figureNotes() = if (figureFace) {
        if (document.face.size == FACE_POINTS * 2) analyzeFace(facePoints()) else emptyList()
    } else {
        if (document.body.size == BODY_JOINTS * 2) analyzeBody(bodyPoints()) else emptyList()
    }

    /**
     * The figure guide and the 3D preview each draw in a window over the canvas. Both open with the
     * studio, before its toolbars, so panels and toolbars always sit above them.
     */
    private fun showGuideWindows() {
        figureWindow?.dismiss()
        modelWindow?.dismiss()
        if (isDestroyed) return
        if (canvas.width == 0 || canvas.windowToken == null) {
            canvas.post { showGuideWindows() }
            return
        }
        fun cover(view: View) = PopupWindow(view, canvas.width, canvas.height).apply {
            isTouchable = false
            isClippingEnabled = false
            showAtLocation(canvas, Gravity.NO_GRAVITY, 0, 0)
        }
        val overlay = FigureOverlay(this, canvas::canvasToScreen)
        figureOverlay = overlay
        figureWindow = cover(overlay)
        val preview = ModelPreview(this, canvas::viewTransform) { floatArrayOf(modelView[3], modelView[4]) }
        modelPreview = preview
        modelWindow = cover(preview)
        if (!guideWindowsFollow) {
            guideWindowsFollow = true
            // They keep covering the canvas when it changes size, as on turning the tablet.
            canvas.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
                figureWindow?.update(0, 0, right - left, bottom - top)
                modelWindow?.update(0, 0, right - left, bottom - top)
            }
        }
        showFigureGuide()
    }

    /** Draws the guide over the canvas when one is placed; it follows the view and stays while you draw. */
    internal fun showFigureGuide() {
        val overlay = figureOverlay ?: return
        val editing = panelKey == "figure"
        // Shown while it's being edited; while drawing, only if you asked to keep it.
        val shown = editing || (preferences.getBoolean(FIGURE_KEEP, false) && panelKey != "model")
        overlay.body = document.body.takeIf { shown && it.size == BODY_JOINTS * 2 }?.toFloatArray()
        overlay.face = document.face.takeIf { shown && it.size == FACE_POINTS * 2 }?.toFloatArray()
        overlay.editing = editing
        overlay.showFace = figureFace
        overlay.landmarks = figureLandmarks && editing
        overlay.flagged = if (editing) figureNotes().filter { it.warning }.flatMap { it.joints }.toSet() else emptySet()
        overlay.invalidate()
    }

    internal fun openFigureGuide(face: Boolean = figureFace) {
        figureFace = face
        placeFigureIfMissing()
        showPanel("figure", figurePanel())
        canvas.guideTouch = ::figureTouch
        showFigureGuide()
    }

    private fun placeFigureIfMissing() {
        if (figureFace && document.face.size != FACE_POINTS * 2) {
            document.face = defaultFace(document.width, document.height).toList()
            markUnsaved()
        }
        if (!figureFace && document.body.size != BODY_JOINTS * 2) {
            document.body = defaultBody(document.width, document.height).toList()
            markUnsaved()
        }
    }

    private fun stopEditingFigure() {
        canvas.guideTouch = null
        draggedPoint = -1
        canvas.post { showFigureGuide() }
    }

    private fun figurePanel(): View = column().apply {
        addView(label(tr("Figure guide"), 16f))
        gapped(
            segmented(listOf(tr("Body"), tr("Face")), if (figureFace) 1 else 0) { index ->
                figureFace = index == 1
                placeFigureIfMissing()
                showFigureGuide()
                rerender("figure", ::figurePanel)
            },
        )
        gapped(
            label(
                if (figureFace) {
                    tr("Drag the points onto the face: top of the head, chin, eyes, nose, and mouth. Drag inside the oval to move it all.")
                } else {
                    tr("Drag the points onto your figure. Drag the hips to move it all.")
                },
                12f, MUTED_TEXT,
            ),
        )
        figureNotes().forEach { note -> gapped(noteRow(note)) }
        gapped(
            wrapRow(
                listOfNotNull(
                    smallChip(tr("Landmarks"), figureLandmarks) {
                        figureLandmarks = !figureLandmarks
                        showFigureGuide()
                        rerender("figure", ::figurePanel)
                    }.takeIf { !figureFace },
                    smallChip(tr("Keep showing"), preferences.getBoolean(FIGURE_KEEP, false)) {
                        preferences.edit().putBoolean(FIGURE_KEEP, !preferences.getBoolean(FIGURE_KEEP, false)).apply()
                        rerender("figure", ::figurePanel)
                    },
                ),
            ),
        )
        gapped(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    smallChip(tr("3D")) {
                        closePanel()
                        openModel(if (figureFace) 1 else 0, match = true)
                    },
                    LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) },
                )
                addView(
                    smallChip(tr("Remove")) {
                        if (figureFace) document.face = emptyList() else document.body = emptyList()
                        markUnsaved()
                        closePanel()
                        showFigureGuide()
                    },
                )
                addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
                addView(smallChip(tr("Done"), true) { closePanel() })
            },
        )
    }

    /** A note with a small dot: the accent for what to look at, quiet for what's fine. */
    private fun noteRow(note: FigureNote): View = LinearLayout(this).apply {
        addView(
            View(context).apply { background = rounded(if (note.warning) ACCENT else MUTED_TEXT, 4) },
            LinearLayout.LayoutParams(dp(8), dp(8)).apply {
                topMargin = dp(6)
                marginEnd = dp(8)
            },
        )
        addView(
            label(tr(note.text, *note.values.map { tr(it) }.toTypedArray()), 13f),
            LinearLayout.LayoutParams(0, -2, 1f),
        )
    }

    /** Drags guide points while the panel is open; touches away from them still draw. */
    private fun figureTouch(event: MotionEvent): Boolean {
        val overlay = figureOverlay ?: return false
        val spot = canvas.screenToCanvas(event.x, event.y)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hit = overlay.pointAt(event.x, event.y)
                draggedPoint = when {
                    hit >= 0 -> hit
                    figureFace && insideFace(spot) -> FACE_POINTS
                    else -> return false
                }
                dragSpot = spot
            }
            MotionEvent.ACTION_MOVE -> {
                if (draggedPoint < 0 || event.pointerCount > 1) return true
                val dx = spot[0] - dragSpot[0]
                val dy = spot[1] - dragSpot[1]
                dragSpot = spot
                if (figureFace) {
                    val points = facePoints()
                    for (index in 0 until FACE_POINTS) {
                        if (draggedPoint == FACE_POINTS || draggedPoint == index) {
                            points[index * 2] += dx
                            points[index * 2 + 1] += dy
                        }
                    }
                    document.face = points.toList()
                } else {
                    val points = bodyPoints()
                    moveJoint(points, draggedPoint, dx, dy)
                    document.body = points.toList()
                }
                showFigureGuide()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (draggedPoint >= 0) {
                    draggedPoint = -1
                    markUnsaved()
                    rerender("figure", ::figurePanel)
                    showFigureGuide()
                }
            }
        }
        return true
    }

    private fun insideFace(spot: FloatArray): Boolean {
        if (document.face.size != FACE_POINTS * 2) return false
        val points = facePoints().copyOf(FACE_POINTS * 2 + 2)
        points[FACE_POINTS * 2] = spot[0]
        points[FACE_POINTS * 2 + 1] = spot[1]
        val (down, across) = facePlace(points, FACE_POINTS)
        return down in 0f..1f && abs(across) < 0.37f
    }

    // --- 3D model -------------------------------------------------------------------------------

    private val modelShapes = listOf(
        Triple(0, R.drawable.ic_figure, "Figure"), Triple(1, R.drawable.ic_head, "Head"),
        Triple(6, R.drawable.ic_hand, "Hand"), Triple(2, R.drawable.ic_cube, "Box"),
        Triple(3, R.drawable.ic_sphere, "Sphere"), Triple(4, R.drawable.ic_cylinder, "Cylinder"),
        Triple(7, R.drawable.ic_cone, "Cone"), Triple(5, R.drawable.ic_model_file, "Your model"),
    )

    /** Whose body the figure, head, and hand are, 0 a woman's or 1 a man's, and how the hand is posed. */
    private var modelBody = 0
    private var modelHand = 0

    /** How tall a shape starts out, as a share of the canvas. */
    private fun modelShare(shape: Int) = when (shape) {
        0 -> 0.85f
        1, 6 -> 0.55f
        else -> 0.45f
    }

    private fun applyBody() {
        val body = modelBody
        val hand = modelHand
        modelRenderer.execute { NativeEngine.modelBody(body, hand) }
    }

    /** Small pictures to pick from, cut out of one sheet with a column for each and a row for each body. */
    private fun modelPictures(sheet: Int, titles: List<String>, selected: Int, pick: (Int) -> Unit): List<View> {
        val pictures = modelSheets.getOrPut(sheet) { BitmapFactory.decodeResource(resources, sheet) }
        val width = pictures.width / titles.size
        val height = pictures.height / 2
        return titles.mapIndexed { index, title ->
            ImageView(this).apply {
                setImageBitmap(Bitmap.createBitmap(pictures, index * width, modelBody * height, width, height))
                adjustViewBounds = true
                setPadding(dp(2), dp(3), dp(2), dp(3))
                background = rounded(if (index == selected) ACCENT else SURFACE_RAISED, 10)
                contentDescription = tr(title)
                tooltipText = tr(title)
                pressable()
                setOnClickListener { pick(index) }
            }
        }
    }

    private val modelSheets = mutableMapOf<Int, Bitmap>()

    /** Opens the 3D aid; [match] poses and places it from the figure guide. */
    internal fun openModel(shape: Int = modelShape, match: Boolean = false) {
        // Both draw with the one 3D model.
        endPoses(quiet = true)
        setEditingMask(false)
        modelShape = shape
        if (modelView[5] == 0f) resetModelView()
        val chosen = shape
        modelRenderer.execute { NativeEngine.modelShape(chosen) }
        applyBody()
        if (match) matchGuide() else applyPose()
        if (!ensureModelLayer()) return
        showPanel("model", modelPanel())
        canvas.guideTouch = ::modelTouch
        showFigureGuide()
        drawModelLayer()
    }

    /** The model lives on a layer of its own: the one it was drawn on when that's the active layer, or a new one. */
    private fun ensureModelLayer(): Boolean {
        if (modelLayer != 0 && activeLayer()?.id == modelLayer) return true
        val before = activeLayer()?.id
        addLayer(tr("3D model"))
        val layer = activeLayer() ?: return false
        if (layer.id == before) return false
        modelLayer = layer.id
        refreshLayers()
        return true
    }

    /**
     * While a finger or slider is moving the model, a light preview floats over the canvas and the
     * layer waits empty; once it settles, the model is drawn into its layer at full size.
     */
    private fun changeModel(now: Boolean = false) {
        handler.removeCallbacks(modelSettle)
        if (now) {
            drawModelLayer()
            return
        }
        modelChanges++
        if (!modelLive) {
            modelLive = true
            val id = modelLayer
            canvas.act { NativeEngine.clearLayerPixels(it, id) }
        }
        showModelPreview(dragging = true)
        if (!modelTouching) handler.postDelayed(modelSettle, MODEL_SETTLE_MS)
    }

    private fun drawModelLayer() {
        handler.removeCallbacks(modelSettle)
        val id = modelLayer
        if (id == 0 || layerById(id) == null) return
        val width = document.width
        val height = document.height
        modelRequest.incrementAndGet()
        val changes = modelChanges
        // After any shape or pose change already queued for the model.
        modelRenderer.execute {
            runOnUiThread {
                // It's moving again, so this would leave a copy behind; it lands when that move ends.
                if (changes != modelChanges) return@runOnUiThread
                val view = modelView.copyOf()
                canvas.act {
                    NativeEngine.modelPlace(it, id, view, width, height, true)
                    runOnUiThread {
                        if (changes != modelChanges) {
                            canvas.act { engine -> NativeEngine.clearLayerPixels(engine, id) }
                            return@runOnUiThread
                        }
                        modelLive = false
                        modelPreview?.let { preview ->
                            preview.bitmap = null
                            preview.invalidate()
                        }
                        requestLayerThumbnails()
                    }
                }
                markUnsaved()
            }
        }
    }

    private fun resetModelView() {
        modelView[0] = 0.4f
        modelView[1] = 0.12f
        modelView[2] = 0.35f
        modelView[3] = document.width / 2f
        modelView[4] = document.height / 2f
        modelView[5] = document.height * modelShare(modelShape)
        modelView[6] = 2.36f
        modelView[7] = 0.6f
        modelView[8] = 0f
    }

    private fun applyPose() {
        val pose = MANNEQUIN_POSES[modelPose.coerceAtLeast(0)].second
        modelRenderer.execute { NativeEngine.modelPose(pose) }
    }

    /** Takes the figure guide's pose and place, or the face guide's turn and place. */
    private fun matchGuide() {
        if (modelShape == 0 && document.body.size == BODY_JOINTS * 2) {
            val points = bodyPoints()
            val pose = liftBody(points)
            modelRenderer.execute { NativeEngine.modelPose(pose) }
            val head = hypot(points[2] - points[0], points[3] - points[1])
            val xs = (0 until BODY_JOINTS).map { points[it * 2] }
            val ys = (0 until BODY_JOINTS).map { points[it * 2 + 1] }
            modelView[0] = 0f
            modelView[1] = 0f
            modelView[3] = (xs.min() + xs.max()) / 2f
            modelView[4] = (ys.min() + ys.max()) / 2f + head * 0.05f
            modelView[5] = head * 7.6f
        } else if (modelShape == 1 && document.face.size == FACE_POINTS * 2) {
            val points = facePoints()
            val (yaw, pitch) = faceTurn(points)
            val length = hypot(points[2] - points[0], points[3] - points[1])
            modelView[0] = yaw
            modelView[1] = pitch
            modelView[3] = (points[0] + points[2]) / 2f
            modelView[4] = (points[1] + points[3]) / 2f + length * 0.19f
            // The head model runs from crown to the bottom of the neck, over one face length.
            modelView[5] = length * 1.38f
            applyPose()
        } else {
            applyPose()
        }
    }

    private fun modelPanel(): View = column().apply {
        addView(label(tr("3D model"), 16f))
        gapped(
            tileGrid(
                modelShapes.map { (id, icon, title) ->
                    iconTile(icon, tr(title), id == modelShape) {
                        if (id == 5) {
                            startActivityForResult(
                                Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),
                                PICK_MODEL,
                            )
                            return@iconTile
                        }
                        val sized = modelShare(modelShape) != modelShare(id)
                        modelShape = id
                        modelRenderer.execute { NativeEngine.modelShape(id) }
                        if (sized) modelView[5] = document.height * modelShare(id)
                        changeModel(now = true)
                        rerender("model", ::modelPanel)
                    }
                },
            ),
        )
        if (modelShape == 0 || modelShape == 1 || modelShape == 6) {
            gapped(
                segmented(listOf(tr("Woman"), tr("Man")), modelBody) {
                    modelBody = it
                    applyBody()
                    changeModel(now = true)
                    rerender("model", ::modelPanel)
                },
            )
        }
        if (modelShape == 0) {
            val pictures = modelPictures(R.drawable.model_poses, MANNEQUIN_POSES.map { it.first }, modelPose) { index ->
                modelPose = index
                applyPose()
                changeModel(now = true)
                rerender("model", ::modelPanel)
            }
            gapped(tileGrid(pictures, columns = 7))
            if (document.body.size == BODY_JOINTS * 2) {
                gapped(
                    wrapRow(
                        listOf(
                            smallChip(tr("Match my figure guide")) {
                                modelPose = -1
                                matchGuide()
                                changeModel(now = true)
                                rerender("model", ::modelPanel)
                            },
                        ),
                    ),
                )
            }
        }
        if (modelShape == 6) {
            val pictures = modelPictures(R.drawable.model_hands, HAND_POSES, modelHand) { index ->
                modelHand = index
                applyBody()
                changeModel(now = true)
                rerender("model", ::modelPanel)
            }
            gapped(tileGrid(pictures, columns = 5))
        }
        if (modelShape == 1 && document.face.size == FACE_POINTS * 2) {
            gapped(
                wrapRow(
                    listOf(
                        smallChip(tr("Match my face guide")) {
                            matchGuide()
                            changeModel(now = true)
                        },
                    ),
                ),
            )
        }
        gapped(label(tr(if (modelMoving) "Drag on the canvas to move it." else "Drag on the canvas to turn it."), 12f, MUTED_TEXT))
        gapped(
            segmented(listOf(tr("Turn"), tr("Move")), if (modelMoving) 1 else 0) {
                modelMoving = it == 1
                rerender("model", ::modelPanel)
            },
        )
        fun slider(name: String, index: Int, low: Float, high: Float) =
            toolSlider(name, ((modelView[index] - low) / (high - low) * 100).roundToInt().coerceIn(0, 100)) {
                modelView[index] = low + (high - low) * it / 100f
                changeModel()
            }
        fun pair(first: View, second: View) = addView(
            LinearLayout(context).apply {
                addView(first, LinearLayout.LayoutParams(0, -2, 1f))
                addView(second, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
            },
        )
        pair(slider(tr("Size"), 5, document.height * 0.1f, document.height * 1.6f), slider(tr("Perspective"), 2, 0f, 1f))
        pair(slider(tr("Light from"), 6, 0f, (2 * PI).toFloat()), slider(tr("Light height"), 7, 0.1f, 1.45f))
        gapped(
            segmented(listOf(tr("Shaded"), tr("Lines")), modelView[8].toInt()) {
                modelView[8] = it.toFloat()
                changeModel(now = true)
                rerender("model", ::modelPanel)
            },
        )
        gapped(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    smallChip(tr("Remove")) {
                        val layer = layerById(modelLayer)
                        modelLayer = 0
                        closePanel()
                        layer?.let(::deleteLayer)
                    },
                )
                addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
                addView(smallChip(tr("Done"), true) { placeModel() })
            },
        )
    }

    /** Turns or moves the model with one finger while its panel is open. */
    internal fun modelTouch(event: MotionEvent): Boolean {
        if (event.pointerCount > 1) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragSpot = floatArrayOf(event.x, event.y)
                modelTouching = true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - dragSpot[0]
                val dy = event.y - dragSpot[1]
                dragSpot = floatArrayOf(event.x, event.y)
                if (modelMoving) {
                    val zoom = canvas.viewZoom
                    modelView[3] += dx / zoom
                    modelView[4] += dy / zoom
                } else {
                    modelView[0] += dx * 0.01f
                    modelView[1] = (modelView[1] + dy * 0.01f).coerceIn(-1.5f, 1.5f)
                }
                changeModel()
                if (modelMoving) modelPreview?.invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                modelTouching = false
                changeModel(now = true)
            }
        }
        return true
    }


    /**
     * Renders a preview off the main thread, smaller while [dragging] so it keeps up with the
     * finger. Each frame shows as soon as it's ready unless a newer one already has.
     */
    private fun showModelPreview(dragging: Boolean = false) {
        val preview = modelPreview ?: return
        val size = if (dragging) MODEL_DRAG_PREVIEW_SIZE else MODEL_PREVIEW_SIZE
        val scale = min(1f, size.toFloat() / max(document.width, document.height))
        val renderedX = modelView[3]
        val renderedY = modelView[4]
        val width = (document.width * scale).roundToInt()
        val height = (document.height * scale).roundToInt()
        val view = modelView.copyOf().also {
            it[3] *= scale
            it[4] *= scale
            it[5] *= scale
        }
        val request = modelRequest.incrementAndGet()
        modelRenderer.execute {
            if (request != modelRequest.get()) return@execute
            val pixels = java.nio.ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
            NativeEngine.modelRender(view, width, height, pixels)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            pixels.rewind()
            bitmap.copyPixelsFromBuffer(pixels)
            runOnUiThread {
                if (request < modelShownRequest || panelKey != "model") return@runOnUiThread
                modelShownRequest = request
                preview.bitmap = bitmap
                preview.scale = scale
                preview.renderedX = renderedX
                preview.renderedY = renderedY
                preview.invalidate()
            }
        }
    }

    private fun hideModel() {
        canvas.guideTouch = null
        modelTouching = false
        // A model still moving lands where it is.
        if (modelLive || handler.hasCallbacks(modelSettle)) drawModelLayer()
        modelPreview?.let {
            it.bitmap = null
            it.invalidate()
        }
        canvas.post { showFigureGuide() }
    }

    /** Leaves the model on its layer. Opening 3D again with that layer active keeps editing it. */
    internal fun placeModel() = closePanel()

    private fun importModel(uri: android.net.Uri) {
        saver.execute {
            val text = runCatching {
                contentResolver.openInputStream(uri)?.use { stream -> stream.readBytes().takeIf { it.size <= MODEL_FILE_LIMIT }?.decodeToString() }
            }.getOrNull()
            modelRenderer.execute {
                val loaded = text != null && NativeEngine.modelLoadObj(text)
                runOnUiThread {
                    if (!loaded) {
                        say(tr("Couldn't read this model. Pick an .obj file."))
                        return@runOnUiThread
                    }
                    modelShape = 5
                    if (modelView[5] == 0f) resetModelView()
                    modelView[5] = document.height * 0.6f
                    if (panelKey == "model") {
                        changeModel(now = true)
                        rerender("model", ::modelPanel)
                    } else {
                        openModel(5)
                    }
                }
            }
        }
    }

    // --- Warp ------------------------------------------------------------------------------------

    private var warpOverlay: WarpOverlay? = null
    private var warpWindow: PopupWindow? = null
    private var warpBar: PopupWindow? = null
    private val warpValues = FloatArray(36)  // The box, left, top, right, bottom, then 16 points.

    /** Bends the active layer with a 4 by 4 grid over its drawing. */
    internal fun startWarp() {
        val layer = activeLayer() ?: return
        if (onAdjustment()) return
        closePanel()
        setEditingMask(false)
        canvas.act { engine ->
            val box = NativeEngine.layerBounds(engine, layer.id)
            runOnUiThread { if (box == null) say(tr("This layer is empty")) else beginWarp(layer, box) }
        }
    }

    private fun beginWarp(layer: LayerInfo, drawn: IntArray) {
        // A little room around the drawing, so its edges bend too.
        val margin = max(16, max(drawn[2] - drawn[0], drawn[3] - drawn[1]) / 25)
        val left = max(0, drawn[0] - margin).toFloat()
        val top = max(0, drawn[1] - margin).toFloat()
        val right = min(document.width, drawn[2] + margin).toFloat()
        val bottom = min(document.height, drawn[3] + margin).toFloat()
        warpValues[0] = left
        warpValues[1] = top
        warpValues[2] = right
        warpValues[3] = bottom
        for (row in 0 until 4) {
            for (column in 0 until 4) {
                warpValues[4 + (row * 4 + column) * 2] = left + (right - left) * column / 3f
                warpValues[4 + (row * 4 + column) * 2 + 1] = top + (bottom - top) * row / 3f
            }
        }
        val values = warpValues.copyOf()
        canvas.act {
            NativeEngine.beginLiquify(it, layer.id)
            NativeEngine.warp(it, values)
        }
        val controls = FloatArray(32)
        val overlay = WarpOverlay(this, canvas::canvasToScreen, controls)
        warpValues.copyInto(controls, 0, 4, 36)
        warpOverlay = overlay
        warpWindow = PopupWindow(overlay, canvas.width, canvas.height).apply {
            isTouchable = false
            isClippingEnabled = false
            showAtLocation(canvas, Gravity.NO_GRAVITY, 0, 0)
        }
        val bar = pill().apply {
            setPadding(dp(14), dp(4), dp(6), dp(4))
            addView(label(tr("Drag the points to bend the layer"), 13f))
            addView(chip(tr("Cancel")) { finishWarp(keep = false) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
            addView(chip(tr("Done"), true) { finishWarp(keep = true) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        }
        warpBar = PopupWindow(bar, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            showAtLocation(canvas, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, dp(24))
        }
        var dragged = -1
        canvas.guideTouch = { event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> dragged = overlay.pointAt(event.x, event.y)
                MotionEvent.ACTION_MOVE -> if (dragged >= 0 && event.pointerCount == 1) {
                    val spot = canvas.screenToCanvas(event.x, event.y)
                    controls[dragged * 2] = spot[0]
                    controls[dragged * 2 + 1] = spot[1]
                    controls.copyInto(warpValues, 4)
                    val bent = warpValues.copyOf()
                    canvas.act { NativeEngine.warp(it, bent) }
                    overlay.invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragged = -1
            }
            // A pen only moves points while warping; fingers away from the points pan and zoom as usual.
            dragged >= 0 || event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER
        }
    }

    internal fun finishWarp(keep: Boolean) {
        canvas.guideTouch = null
        canvas.act { if (keep) NativeEngine.commitLiquify(it) else NativeEngine.cancelLiquify(it) }
        if (keep) {
            history.record(Edit.Stroke)
            markUnsaved()
        }
        warpWindow?.dismiss()
        warpBar?.dismiss()
        warpWindow = null
        warpBar = null
        warpOverlay = null
    }

    // --- Cut, copy, and paste ---------------------------------------------------------------------

    private var copyWindow: PopupWindow? = null
    private var clipboardFull = false

    /** Cut, copy, and paste, opened by swiping three fingers down. */
    internal fun showCopyMenu(x: Float, y: Float) {
        copyWindow?.dismiss()
        val layer = activeLayer() ?: return
        fun act(name: String, work: () -> Unit) = chip(tr(name)) {
            copyWindow?.dismiss()
            copyWindow = null
            work()
        }
        val bar = pill().apply {
            setPadding(dp(8), dp(6), dp(8), dp(6))
            val actions = buildList {
                add(act("Cut") { copyPixels(cut = true, merged = false) })
                add(act("Copy") { copyPixels(cut = false, merged = false) })
                add(act("Copy all") { copyPixels(cut = false, merged = true) })
                add(act("Duplicate") { duplicateLayer(layer) })
                add(act("Cut & paste") { copyPixels(cut = true, merged = false) { pastePixels() } })
                if (clipboardFull) add(act("Paste") { pastePixels() })
            }
            actions.forEachIndexed { index, view ->
                addView(view, LinearLayout.LayoutParams(-2, -2).apply { if (index > 0) marginStart = dp(6) })
            }
        }
        val holder = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(bar)
        }
        holder.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val width = min(holder.measuredWidth, canvas.width - dp(16))
        copyWindow = PopupWindow(holder, width, holder.measuredHeight, true).apply {
            isOutsideTouchable = true
            val left = (x - width / 2f).toInt().coerceIn(dp(8), max(dp(8), canvas.width - width - dp(8)))
            val top = (y - holder.measuredHeight - dp(24)).toInt().coerceAtLeast(dp(8))
            showAtLocation(canvas, Gravity.NO_GRAVITY, left, top)
        }
    }

    /** Copies the selection, or the whole layer, into the clipboard, then runs [then] if it held anything. */
    private fun copyPixels(cut: Boolean, merged: Boolean, then: () -> Unit = {}) {
        if (!merged && onAdjustment()) return
        canvas.act { engine ->
            val copied = NativeEngine.copyToClipboard(engine, cut, merged)
            runOnUiThread {
                if (!copied) {
                    say(tr("There's nothing here to copy"))
                    return@runOnUiThread
                }
                clipboardFull = true
                if (cut) {
                    history.record(Edit.Stroke)
                    markUnsaved()
                }
                say(tr(if (cut) "Cut" else "Copied"))
                then()
            }
        }
    }

    /** Puts what was copied on a new layer above this one, where it was. */
    private fun pastePixels() {
        if (layerSlots >= maxLayers) {
            say(tr("This canvas can hold %1 layers", maxLayers), long = true)
            return
        }
        setEditingMask(false)
        val id = document.nextLayerId++
        engineLayers.add(id)
        canvas.act { NativeEngine.pasteClipboard(it, id) }
        editLayers {
            val index = document.layers.indexOfFirst { it.id == document.activeLayer } + 1
            document.layers.add(index, LayerInfo(id, tr("Pasted %1", id)))
            document.activeLayer = id
        }
        refreshLayers()
    }

    // --- Clone ---------------------------------------------------------------------------------

    private var cloneWindow: PopupWindow? = null
    private var cloneRing: CloneRing? = null

    /** Shows where the clone tool copies from; drag the ring to move it. */
    private fun showCloneRing() {
        if (cloneWindow != null) return
        if (canvas.width == 0 || canvas.windowToken == null) {
            canvas.post { if (canvas.brushKind.mode == BrushMode.CLONE) showCloneRing() }
            return
        }
        if (canvas.cloneSource == null) {
            val middle = canvas.screenToCanvas(canvas.width / 2f - dp(CLONE_START_DP), canvas.height / 2f)
            canvas.cloneSource = middle
        }
        val ring = CloneRing(this, canvas::canvasToScreen) { canvas.cloneSource }
        cloneRing = ring
        cloneWindow = PopupWindow(ring, canvas.width, canvas.height).apply {
            isTouchable = false
            isClippingEnabled = false
            showAtLocation(canvas, Gravity.NO_GRAVITY, 0, 0)
        }
        canvas.onCloneMoved = { x, y ->
            runOnUiThread {
                // The source keeps its distance from the brush, so it travels with each stroke.
                val offsetKept = canvas.cloneSource
                if (offsetKept != null) {
                    offsetKept[0] = x
                    offsetKept[1] = y
                }
                ring.invalidate()
            }
        }
        var dragging = false
        canvas.guideTouch = { event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> dragging = ring.near(event.x, event.y)
                MotionEvent.ACTION_MOVE -> if (dragging) {
                    canvas.cloneSource = canvas.screenToCanvas(event.x, event.y)
                    ring.invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = false
            }
            dragging
        }
    }

    private fun hideCloneRing() {
        val window = cloneWindow ?: return
        window.dismiss()
        cloneWindow = null
        cloneRing = null
        canvas.onCloneMoved = null
        canvas.guideTouch = null
    }

    // --- QuickMenu and quick opacity ----------------------------------------------------------

    private var quickWindow: PopupWindow? = null
    private var opacityWindow: PopupWindow? = null

    private fun quickIcon(key: String) = when (key) {
        "undo" -> R.drawable.ic_undo
        "redo" -> R.drawable.ic_redo
        "brush" -> R.drawable.ic_brush
        "eraser" -> R.drawable.ic_eraser
        "layer" -> R.drawable.ic_add
        "merge" -> R.drawable.ic_merge
        "flip" -> R.drawable.ic_flip
        "fit" -> R.drawable.ic_fit
        "hide" -> R.drawable.ic_view
        "select" -> R.drawable.ic_select
        else -> R.drawable.ic_opacity
    }

    private fun quickTitle(key: String) = tr(
        when (key) {
            "undo" -> "Undo"
            "redo" -> "Redo"
            "brush" -> "Brush"
            "eraser" -> "Eraser"
            "layer" -> "New layer"
            "merge" -> "Merge down"
            "flip" -> "Flip canvas"
            "fit" -> "Fit canvas"
            "hide" -> "Hide tools"
            "select" -> "Select layer"
            else -> "Layer opacity"
        },
    )

    private fun runQuick(key: String) {
        val layer = activeLayer()
        when (key) {
            "undo" -> undoEdit()
            "redo" -> redoEdit()
            "brush" -> selectTool(lastBrush)
            "eraser" -> selectTool(lastEraser)
            "layer" -> addLayer()
            "merge" -> layer?.let(::mergeDown)
            "flip" -> canvas.flip()
            "fit" -> canvas.fitView()
            "hide" -> setFocusMode(true)
            "select" -> layer?.let(::selectWholeLayer)
            else -> layer?.let(::quickOpacity)
        }
    }

    /**
     * Six shortcuts in a ring around [x], [y] on the canvas. Tap one to use it; hold one to choose
     * what it does.
     */
    internal fun showQuickMenu(x: Float, y: Float, choosing: Int = -1) {
        quickWindow?.dismiss()
        val slots = readQuickMenu(preferences.getString(QUICK_KEY, null)).toMutableList()
        val size = dp(QUICK_SIZE)
        val ring = FrameLayout(this)
        if (choosing >= 0) {
            // Choosing a shortcut for a slot: every shortcut, in a small grid where the ring was.
            val grid = tileGrid(
                QUICK_ACTIONS.map { key ->
                    iconTile(quickIcon(key), quickTitle(key), key == slots[choosing]) {
                        slots[choosing] = key
                        preferences.edit().putString(QUICK_KEY, slots.joinToString(",")).apply()
                        showQuickMenu(x, y)
                    }
                },
                columns = 4,
            ).apply {
                background = rounded(SURFACE, 16)
                setPadding(dp(8), dp(8), dp(8), dp(8))
            }
            ring.addView(grid, FrameLayout.LayoutParams(size + dp(60), -2, Gravity.CENTER))
        } else {
            ring.addView(
                View(this).apply { background = rounded(SURFACE, 10) },
                FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER),
            )
            slots.forEachIndexed { index, key ->
                val angle = -Math.PI / 2 + index * 2 * Math.PI / slots.size
                val radius = dp(QUICK_RING)
                val button = FrameLayout(this).apply {
                    background = rounded(SURFACE, 26)
                    elevation = dp(4).toFloat()
                    contentDescription = quickTitle(key)
                    addView(ImageView(context).apply { setImageResource(quickIcon(key)) }, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
                    setOnClickListener {
                        quickWindow?.dismiss()
                        runQuick(key)
                    }
                    setOnLongClickListener {
                        showQuickMenu(x, y, index)
                        true
                    }
                }
                ring.addView(
                    button,
                    FrameLayout.LayoutParams(dp(52), dp(52)).apply {
                        leftMargin = (size / 2 + radius * kotlin.math.cos(angle) - dp(26)).roundToInt()
                        topMargin = (size / 2 + radius * kotlin.math.sin(angle) - dp(26)).roundToInt()
                    },
                )
            }
        }
        val width = if (choosing >= 0) size + dp(60) else size
        val window = PopupWindow(ring, width, if (choosing >= 0) ViewGroup.LayoutParams.WRAP_CONTENT else size, true).apply {
            isOutsideTouchable = true
            isClippingEnabled = true
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        }
        val left = (x - width / 2f).roundToInt().coerceIn(0, max(0, canvas.width - width))
        val top = (y - size / 2f).roundToInt().coerceIn(0, max(0, canvas.height - size))
        window.showAtLocation(canvas, Gravity.NO_GRAVITY, left, top)
        ring.scaleX = 0.7f
        ring.scaleY = 0.7f
        ring.alpha = 0f
        ring.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(140).start()
        quickWindow = window
    }

    /**
     * Changes a layer's opacity by sliding anywhere on the canvas, as a two-finger tap on its row
     * starts it. A tap ends it.
     */
    internal fun quickOpacity(layer: LayerInfo) {
        closePanel()
        hideMoreBar()
        opacityWindow?.dismiss()
        val text = label("", 14f)
        fun show() {
            text.text = tr("%1 · %2%", layer.name, (layer.opacity * 100).roundToInt())
        }
        show()
        val pill = column().apply {
            background = rounded(SURFACE, 18)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            gravity = Gravity.CENTER_HORIZONTAL
            addView(text)
            addView(label(tr("Slide left or right. Tap to finish."), 11f, MUTED_TEXT))
        }
        val window = PopupWindow(pill, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            isTouchable = false
            showAtLocation(canvas, Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, dp(72))
        }
        opacityWindow = window
        var startX = 0f
        var startOpacity = layer.opacity
        var travelled = 0f
        canvas.guideTouch = { event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startOpacity = layer.opacity
                    travelled = 0f
                }
                MotionEvent.ACTION_MOVE -> {
                    travelled = max(travelled, abs(event.x - startX))
                    val opacity = (startOpacity + (event.x - startX) / (canvas.width * 0.6f)).coerceIn(0f, 1f)
                    editLayers(mergeKey = "opacity-${layer.id}", structural = false) { layer.opacity = opacity }
                    show()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (travelled < dp(8)) {
                    canvas.guideTouch = null
                    opacityWindow?.dismiss()
                    opacityWindow = null
                }
            }
            true
        }
    }

    private fun openFilters() {
        if (activeLayer()?.adjust != null) return openAdjustment()
        setEditingMask(false)
        closePanel()
        chooseFilter(filter)
        touchBeforeFilter = canvas.guideTouch
        canvas.guideTouch = ::filterTouch
        showPanel("filter", filterPanel())
    }

    private fun pushFilter() = showFilter(true)

    /** Whatever was following touches before the filters opened, such as the clone ring. */
    private var touchBeforeFilter: ((MotionEvent) -> Boolean)? = null

    private fun stopPlacingFilter() {
        canvas.guideTouch = touchBeforeFilter
        touchBeforeFilter = null
    }

    private fun showFilter(shown: Boolean, shadeOnly: Boolean = false) {
        val id = filter.id
        val values = engineFilterValues(filter, filterValues)
        val color = canvas.brushColor
        // The light filter reads its color slot as a switch: shading alone, for its own layer.
        val rgb = if (id == LIGHT_FILTER) {
            floatArrayOf(0f, if (shadeOnly) 1f else 0f, 0f)
        } else {
            floatArrayOf(Color.red(color) / 255f, Color.green(color) / 255f, Color.blue(color) / 255f)
        }
        val table = if (filter === CURVES_KIND) curvesBytes(curves) else null
        canvas.act {
            table?.let { bytes -> NativeEngine.setCurves(it, bytes) }
            NativeEngine.setFilter(it, shown, id, values, rgb)
        }
    }

    /** Light lands on a copy of the layer, clipped to it in Soft light, so it stays editable. */
    private fun commitLight() {
        val source = activeLayer() ?: return
        duplicateLayer(source)
        val light = activeLayer() ?: return
        if (light.id == source.id) return
        editLayers(structural = false) {
            light.name = tr("%1 light", source.name)
            light.clip = true
            light.blend = SOFT_LIGHT_BLEND
            light.opacity = 1f
        }
        showFilter(true, shadeOnly = true)
        canvas.act { NativeEngine.commitFilter(it) }
        history.record(Edit.Stroke)
        markUnsaved()
        refreshLayers()
    }

    private fun commitFilter() {
        if (filter.id == LIGHT_FILTER) {
            commitLight()
            return
        }
        pushFilter()
        canvas.act { NativeEngine.commitFilter(it) }
        history.record(Edit.Stroke)
        markUnsaved()
    }

    internal fun applyFilter(kind: FilterKind, vararg values: Float) {
        filter = kind
        filterValues = FloatArray(FILTER_VALUES).also { values.copyInto(it) }
        commitFilter()
    }

    internal fun applyAdjustment(values: FloatArray = adjustment) {
        adjustment = values
        pushAdjustment()
        canvas.act { NativeEngine.commitAdjustment(it) }
        history.record(Edit.Stroke)
        markUnsaved()
    }

    internal fun hideActiveGroup() {
        val id = activeLayer()?.groupId ?: return
        editLayers(structural = false) { document.groups.firstOrNull { it.id == id }?.visible = false }
    }

    private fun pushAdjustment() {
        val values = adjustment.copyOf()
        canvas.act { NativeEngine.setAdjustment(it, true, values) }
    }

    private fun pushFigure() {
        val figure = document.figure
        canvas.act {
            if (figure.size == 3) {
                NativeEngine.setFigureGuide(it, figure[0], figure[1], figure[2])
            } else {
                NativeEngine.setFigureGuide(it, 0f, 0f, 0f)
            }
        }
    }

    private fun setFigure(heads: Float) {
        val height = document.height.toFloat()
        document.figure = if (heads <= 0f) {
            emptyList()
        } else {
            listOf(document.figure.getOrElse(0) { height * 0.08f }, document.figure.getOrElse(1) { height * 0.92f }, heads)
        }
        pushFigure()
        markUnsaved()
        rerender("view", ::viewPanel)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showFigureHandles() {
        if (document.figure.size != 3) return
        val size = dp(36)
        for (index in 0..1) {
            val handle = View(this).apply {
                background = rounded(0xFF1D9E75.toInt(), 18).apply { setStroke(dp(3), TEXT_COLOR) }
                contentDescription = if (index == 0) tr("Top of head") else tr("Bottom of feet")
            }
            val window = PopupWindow(handle, size, size).apply { isClippingEnabled = false }
            handle.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                    val y = canvas.screenToCanvas(event.rawX, event.rawY)[1]
                    document.figure = document.figure.toMutableList().also { it[index] = y }
                    pushFigure()
                    val spot = figureSpot(index)
                    window.update(spot[0], spot[1], -1, -1)
                } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                    markUnsaved()
                }
                true
            }
            val spot = figureSpot(index)
            window.showAtLocation(canvas, Gravity.NO_GRAVITY, spot[0], spot[1])
            figureHandles.add(window)
        }
    }

    private fun figureSpot(index: Int): IntArray {
        val point = canvas.canvasToScreen(document.width * 0.95f, document.figure[index])
        return intArrayOf(point[0].toInt() - dp(18), point[1].toInt() - dp(18))
    }

    private fun askTimelapseLength() = choiceSheet(
        tr("Time-lapse length"),
        listOf(15, 30, 60).map { seconds -> SheetChoice(tr("%1 seconds", seconds)) { exportTimelapse(seconds) } } +
            SheetChoice(tr("Every saved moment")) { exportTimelapse(null) },
    )

    private fun exportTimelapse(seconds: Int?) {
        val frames = store.timelapseFrames(document.id)
        if (frames.size < 2) {
            say(tr("Draw a little more to build a time-lapse"))
            return
        }
        val name = document.name
        val width = ArtworkStore.THUMBNAIL_WIDTH * 2
        val height = document.thumbnailHeight * 2
        say(tr("Exporting time-lapse"))
        val outro = CompanionView(this).apply {
            look = companion.look
            bodyColor = canvas.brushColor
            still = true
        }
        val signature = tr("Made with Cappuccino")
        saver.execute {
            val saved = runCatching {
                val target = store.exportTimelapseTarget(name)!!
                contentResolver.openFileDescriptor(target, "w")!!.use {
                    TimelapseEncoder.encode(frames, width, height, seconds, it.fileDescriptor, outro, signature)
                }
            }.isSuccess
            runOnUiThread {
                val message = if (saved) tr("Saved to Movies/Cappuccino") else tr("Couldn't export this time-lapse")
                say(message, long = true)
            }
        }
    }

    private fun fillAt(x: Int, y: Int) {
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

    internal fun finishTransform(keep: Boolean) {
        hideTransformHandles()
        canvas.endTransform(keep)
        if (keep) {
            history.record(Edit.Stroke)
            markUnsaved()
        }
        transformControls?.dismiss()
    }

    internal fun startLiquify() {
        val layer = activeLayer() ?: return
        if (onAdjustment()) return
        closePanel()
        setEditingMask(false)
        canvas.liquifyTool = 0
        canvas.act { NativeEngine.beginLiquify(it, layer.id) }
        val ring = BrushRing(this)
        liquifyRing = ring
        liquifyRingWindow = PopupWindow(ring, canvas.width, canvas.height).apply {
            isTouchable = false
            isClippingEnabled = false
            showAtLocation(canvas, Gravity.NO_GRAVITY, 0, 0)
        }
        val holder = FrameLayout(this)
        fun build() {
            holder.removeAllViews()
            holder.addView(
                pill().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                    addView(
                        segmented(LIQUIFY_TOOLS.map { tr(it) }, canvas.liquifyTool) {
                            canvas.liquifyTool = it
                            build()
                        },
                        LinearLayout.LayoutParams(dp(280), -2),
                    )
                    addView(
                        SeekBar(context).apply {
                            max = 100
                            progress = (canvas.liquifyStrength * 100).roundToInt()
                            progressTintList = ColorStateList.valueOf(ACCENT)
                            thumbTintList = ColorStateList.valueOf(ACCENT)
                            contentDescription = tr("Strength")
                            onChange { canvas.liquifyStrength = max(it, 5) / 100f }
                        },
                        LinearLayout.LayoutParams(dp(120), -2),
                    )
                    addView(chip(tr("Cancel")) { finishLiquify(keep = false) })
                    addView(
                        chip(tr("Done"), true) { finishLiquify(keep = true) },
                        LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) },
                    )
                },
            )
        }
        build()
        liquifyControls = PopupWindow(holder, -2, -2).apply {
            showAtLocation(canvas, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, dp(24))
        }
        say(tr("Push the image with your pen. Your size slider sets the brush."), long = true)
    }

    private fun showLiquifyRing(x: Float, y: Float, radius: Float) {
        liquifyRing?.move(x, y, radius)
    }

    internal fun finishLiquify(keep: Boolean) {
        canvas.liquifyTool = -1
        canvas.act { if (keep) NativeEngine.commitLiquify(it) else NativeEngine.cancelLiquify(it) }
        if (keep) {
            history.record(Edit.Stroke)
            markUnsaved()
        }
        liquifyControls?.dismiss()
        liquifyControls = null
        liquifyRingWindow?.dismiss()
        liquifyRingWindow = null
        liquifyRing = null
    }

    internal fun startTransform() {
        val layer = activeLayer() ?: return
        if (onAdjustment()) return
        closePanel()
        setEditingMask(false)
        canvas.beginTransform(layer.id)
        distorting = false
        val controls = pill().apply {
            lateinit var distort: View
            distort = chip(tr("Distort")) {
                distorting = !distorting
                distort.isSelected = distorting
                distort.background = rounded(if (distorting) ACCENT else SURFACE_RAISED, 20)
                say(if (distorting) tr("Drag a corner to bend the layer into perspective.") else tr("Drag a corner to resize."))
            }
            addView(distort)
            addView(
                chip(tr("Warp")) {
                    finishTransform(keep = false)
                    startWarp()
                },
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) },
            )
            addView(chip(tr("Cancel")) { finishTransform(keep = false) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            addView(
                chip(tr("Done"), true) { finishTransform(keep = true) },
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) },
            )
        }
        transformControls = PopupWindow(controls, -2, -2).apply {
            showAtLocation(canvas, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, dp(24))
        }
        say(tr("Drag to move. Drag a corner to resize. Pinch to rotate."))
        showTransformHandles(layer.id)
    }

    /** Finds what's drawn on the layer, so its corners can carry handles that work with a pen. */
    private fun showTransformHandles(layer: Int) {
        val width = TEXT_FIND_WIDTH
        val height = max(1, width * document.height / document.width)
        canvas.snapshot { engine ->
            val small = ArtworkStore.pixelBuffer(width, height)
            NativeEngine.readLayerThumbnail(engine, layer, width, height, small)
            small.rewind()
            var left = width
            var top = height
            var right = -1
            var bottom = -1
            for (y in 0 until height) {
                for (x in 0 until width) {
                    if (small.get((y * width + x) * 4 + 3).toInt() and 0xFF <= 8) continue
                    left = min(left, x)
                    right = max(right, x + 1)
                    top = min(top, y)
                    bottom = max(bottom, y + 1)
                }
            }
            if (right < 0) return@snapshot
            val scale = document.width / width.toFloat()
            val corners = floatArrayOf(
                left * scale, top * scale, right * scale, top * scale,
                right * scale, bottom * scale, left * scale, bottom * scale,
            )
            runOnUiThread { if (!isDestroyed && canvas.transformMode) placeTransformHandles(corners) }
        }
    }

    private fun placeTransformHandles(corners: FloatArray) {
        hideTransformHandles()
        transformCorners = corners
        val size = dp(36)
        for (corner in 0 until 4) {
            val handle = View(this).apply {
                background = quietHandle()
                contentDescription = tr("Resize")
            }
            val window = PopupWindow(handle, size, size).apply { isClippingEnabled = false }
            var lastDistance = 0f
            var startX = 0f
            var startY = 0f
            var startSpot = floatArrayOf(0f, 0f)
            handle.setOnTouchListener { _, event ->
                if (distorting) {
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            startX = event.rawX
                            startY = event.rawY
                            startSpot = canvas.transformedToScreen(corners[corner * 2], corners[corner * 2 + 1])
                        }
                        MotionEvent.ACTION_MOVE -> canvas.moveTransformCorner(
                            corners, corner, startSpot[0] + event.rawX - startX, startSpot[1] + event.rawY - startY,
                        )
                    }
                    return@setOnTouchListener true
                }
                val across = (corner + 2) % 4
                val anchor = canvas.transformedToScreen(corners[across * 2], corners[across * 2 + 1])
                val distance = kotlin.math.hypot(event.rawX - anchor[0], event.rawY - anchor[1])
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> lastDistance = distance
                    MotionEvent.ACTION_MOVE -> if (lastDistance > 1f && distance > 1f) {
                        canvas.scaleTransform(distance / lastDistance, anchor[0], anchor[1])
                        lastDistance = distance
                    }
                }
                true
            }
            val spot = canvas.transformedToScreen(corners[corner * 2], corners[corner * 2 + 1])
            window.showAtLocation(canvas, Gravity.NO_GRAVITY, spot[0].toInt() - size / 2, spot[1].toInt() - size / 2)
            transformHandles.add(window)
        }
    }

    /** Moves one corner of the transform by a distance on screen, as dragging it in Distort does. */
    internal fun bendTransform(corner: Int, dx: Float, dy: Float) {
        val corners = transformCorners ?: return
        val spot = canvas.transformedToScreen(corners[corner * 2], corners[corner * 2 + 1])
        canvas.moveTransformCorner(corners, corner, spot[0] + dx, spot[1] + dy)
    }

    private fun moveTransformHandles() {
        val corners = transformCorners ?: return
        val size = dp(36)
        transformHandles.forEachIndexed { corner, window ->
            val spot = canvas.transformedToScreen(corners[corner * 2], corners[corner * 2 + 1])
            window.update(spot[0].toInt() - size / 2, spot[1].toInt() - size / 2, -1, -1)
        }
    }

    private fun hideTransformHandles() {
        transformHandles.forEach { it.dismiss() }
        transformHandles.clear()
        transformCorners = null
    }

    private fun eraserPanel() = column().apply {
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
    private fun brushPicker(title: String, derive: (BrushKind) -> BrushKind): View = column().apply {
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

    private fun swatchRow(colors: List<Int>, size: Int = 34, onLongPress: (() -> Unit)? = null) =
        LinearLayout(this).apply {
            colors.forEach { color ->
                addView(
                    View(context).apply {
                        background = rounded(color, 8)
                        contentDescription = tr("Color swatch")
                        setOnClickListener {
                            setColor(color)
                            rerender("color", ::colorPanel)
                        }
                        setOnLongClickListener {
                            onLongPress?.invoke()
                            onLongPress != null
                        }
                    },
                    LinearLayout.LayoutParams(0, dp(size), 1f).apply { marginEnd = dp(3) },
                )
            }
        }

    private fun rerender(key: String, content: () -> View) {
        if (panelKey != key) return
        hideHandles()
        val window = panel
        val body = window?.contentView as? ScrollView
        // The note's marks sit under its bubble, so that window still opens again above them.
        if (window == null || body == null || !window.isShowing || key == "companion") {
            window?.dismiss()
            showPanel(key, content())
            return
        }
        // Swaps the content inside the open window, so the panel doesn't blink or lose its scroll.
        val scroll = body.scrollY
        val next = content()
        body.removeAllViews()
        body.addView(next)
        val height = panelHeight(body, window.width)
        next.layout(body.paddingLeft, body.paddingTop, body.paddingLeft + next.measuredWidth, body.paddingTop + next.measuredHeight)
        body.scrollTo(0, scroll)
        window.update(window.width, height)
        if (key == "view") showViewHandles()
    }

    private fun colorPanel(): View = column().apply {
        addView(colorChoices())
        gapped(label(tr("Eyedropper picks from"), 12f, MUTED_TEXT))
        addView(
            segmented(listOf(tr("Everything"), tr("This layer")), if (canvas.pickFromLayer) 1 else 0) { index ->
                canvas.pickFromLayer = index == 1
                preferences.edit().putBoolean("pickFromLayer", canvas.pickFromLayer).apply()
                rerender("color", ::colorPanel)
            },
        )
    }

    private fun colorChoices(): View = column().apply {
        addView(
            segmented(listOf(tr("Picker"), tr("Mixer"), tr("Light"), tr("Harmony"), tr("Palettes")), colorTab) {
                colorTab = it
                lightBase = canvas.brushColor
                rerender("color", ::colorPanel)
            },
        )
        when (colorTab) {
            0 -> {
                gapped(
                    LinearLayout(context).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(
                            View(context).apply {
                                background = swatchBackground(colorBeforePanel)
                                contentDescription = tr("Previous color")
                                setOnClickListener {
                                    setColor(colorBeforePanel)
                                    rerender("color", ::colorPanel)
                                }
                            },
                            LinearLayout.LayoutParams(dp(44), dp(30)),
                        )
                        addView(
                            View(context).apply {
                                background = swatchBackground(canvas.brushColor)
                                tag = "currentColor"
                            },
                            LinearLayout.LayoutParams(dp(44), dp(30)).apply { marginStart = dp(4) },
                        )
                        addView(
                            label(hex(canvas.brushColor), 13f, MUTED_TEXT).apply { tag = "hex" },
                            LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12) },
                        )
                    },
                )
                val header = this
                gapped(
                    segmented(listOf("RGB", tr("By eye"), "CMYK"), pickerMode) {
                        pickerMode = it
                        rerender("color", ::colorPanel)
                    },
                )
                fun show(color: Int) {
                    header.findViewWithTag<View>("currentColor")?.background = swatchBackground(color)
                    header.findViewWithTag<android.widget.TextView>("hex")?.text = hex(color)
                    header.findViewWithTag<View>("printNote")?.visibility = if (printsDuller(color)) View.VISIBLE else View.INVISIBLE
                    header.findViewWithTag<View>("printed")?.background = swatchBackground(printedColor(color))
                }
                if (pickerMode == 2) {
                    val amounts = inks?.takeIf { inkColor(it) == canvas.brushColor } ?: toCmyk(canvas.brushColor)
                    inks = amounts
                    listOf("Cyan", "Magenta", "Yellow", "Black").forEachIndexed { index, name ->
                        addView(toolSlider(tr(name), (amounts[index] * 100).roundToInt()) {
                            amounts[index] = it / 100f
                            val color = inkColor(amounts)
                            setColor(color)
                            show(color)
                        })
                    }
                } else {
                    val pick = { color: Int ->
                        setColor(color)
                        show(color)
                    }
                    val picker = if (pickerMode == 1) LightnessPicker(context, canvas.brushColor, pick) else ColorPicker(context, canvas.brushColor, pick)
                    gapped(picker.apply { minimumHeight = dp(230) })
                    if (pickerMode == 1) gapped(label(tr("Every color on a row looks equally light."), 12f, MUTED_TEXT))
                    gapped(
                        LinearLayout(context).apply {
                            tag = "printNote"
                            gravity = Gravity.CENTER_VERTICAL
                            addView(View(context).apply { tag = "printed" }, LinearLayout.LayoutParams(dp(28), dp(22)))
                            addView(
                                label(tr("Prints duller"), 12f, MUTED_TEXT),
                                LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) },
                            )
                            addView(
                                smallChip(tr("Use this")) {
                                    setColor(printedColor(canvas.brushColor))
                                    rerender("color", ::colorPanel)
                                },
                            )
                        },
                    )
                    show(canvas.brushColor)
                }
                gapped(label(tr("Values of this hue"), 13f, MUTED_TEXT))
                addView(swatchRow(valueScale(canvas.brushColor)))
                if (recentColors.isNotEmpty()) {
                    gapped(label(tr("Recent"), 13f, MUTED_TEXT))
                    addView(swatchRow(recentColors, 28))
                }
            }
            1 -> colorMixer()
            2 -> colorInLight()
            3 -> harmoniesFor(canvas.brushColor).forEach { harmony ->
                gapped(label(tr(harmony.name), 13f, MUTED_TEXT))
                addView(swatchRow(harmony.colors))
            }
            else -> {
                gapped(
                    wrapRow(
                        listOf(
                            smallChip(tr("From artwork")) { paletteFromArtwork() },
                            chip(tr("From reference")) {
                        val reference = references.values.lastOrNull()
                        if (reference == null) {
                            say(tr("Open a reference first"))
                        } else {
                            onReferencePalette(reference)
                        }
                    },
                            smallChip(tr("Save recent")) {
                                if (recentColors.size < 2) {
                                    say(tr("Use at least two colors first"))
                                } else {
                                    store.addPalette(tr("Recent colors"), recentColors.toList())
                                    rerender("color", ::colorPanel)
                                }
                            },
                        ),
                    ),
                )
                store.palettes().forEach { palette ->
                    gapped(label(tr(palette.name), 13f, MUTED_TEXT))
                    addView(swatchRow(palette.colors, onLongPress = { confirmDeletePalette(palette) }))
                }
                STARTER_PALETTES.forEach { palette ->
                    gapped(label(tr(palette.name), 13f, MUTED_TEXT))
                    addView(swatchRow(palette.colors))
                }
            }
        }
    }

    /** Two paints and everything between them, mixed as pigment, with tints above and shades below. */
    private fun LinearLayout.colorMixer() {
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
    private fun LinearLayout.colorInLight() {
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

    private fun hex(color: Int) = String.format("#%06X", color and 0xFFFFFF)

    private fun confirmDeletePalette(palette: Palette) = confirmSheet(tr("Delete %1?", tr(palette.name)), null) {
        store.deletePalette(palette.id)
        rerender("color", ::colorPanel)
    }

    private fun savePalette(name: String, colors: List<Int>) {
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            if (colors.isEmpty()) {
                say(tr("There aren't any colors to collect yet"))
                return@runOnUiThread
            }
            store.addPalette(name, colors)
            rerender("color", ::colorPanel)
        }
    }

    private fun paletteFromArtwork() {
        val width = ArtworkStore.THUMBNAIL_WIDTH
        val height = document.thumbnailHeight
        canvas.snapshot { engine ->
            val buffer = ArtworkStore.pixelBuffer(width, height)
            NativeEngine.readComposite(engine, width, height, buffer)
            saver.execute {
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                bitmap.copyPixelsFromBuffer(buffer)
                val pixels = IntArray(width * height)
                bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
                bitmap.recycle()
                savePalette(tr("%1 colors", document.name), extractPalette(pixels))
            }
        }
    }

    private fun viewPanel(): View = column().apply {
        addView(label(tr("Art direction"), 16f))
        gapped(label(tr("Check your image"), 12f, MUTED_TEXT))
        gapped(
            tileGrid(
                VIEW_CHECKS.map { (mode, name, _) ->
                    smallChip(tr(name), viewMode == mode) {
                        viewMode = mode
                        applyViewOptions()
                    }
                },
                columns = 3,
            ),
        )
        VIEW_CHECKS.first { it.first == viewMode }.third.takeIf { it.isNotEmpty() }?.let { gapped(label(tr(it), 12f, MUTED_TEXT)) }
        gapped(label(tr("Composition"), 12f, MUTED_TEXT))
        gapped(
            wrapRow(
                GUIDES.mapIndexed { index, name ->
                    smallChip(if (name == "None") tr("Off") else tr(name), guide == index) {
                        guide = index
                        applyViewOptions()
                    }
                },
            ),
        )
        gapped(label(tr("Perspective"), 12f, MUTED_TEXT))
        addView(segmented(listOf(tr("Off"), tr("1 point"), tr("2 points"), tr("3 points")), document.perspective.size / 2) {
            setPerspectiveCount(it)
        }.explainedOptions(tr("Perspective")))
        gapped(label(tr("Symmetry"), 12f, MUTED_TEXT))
        addView(segmented(listOf(tr("Off"), "↔", "↕", "✛", "✺"), document.symmetry) { setSymmetry(it) }.explainedOptions(tr("Symmetry")))
        gapped(label(tr("Drawing assist"), 12f, MUTED_TEXT))
        addView(
            segmented(listOf(tr("Off"), tr("On")), if (preferences.getBoolean(ASSIST_KEY, false)) 1 else 0) {
                preferences.edit().putBoolean(ASSIST_KEY, it == 1).apply()
                applyAssist()
                rerender("view", ::viewPanel)
            }.explainedOptions(tr("Drawing assist")),
        )
        gapped(label(tr("Strokes follow the perspective, grid, or isometric guide."), 12f, MUTED_TEXT))
        gapped(label(tr("Light direction"), 12f, MUTED_TEXT))
        addView(segmented(Light.entries.map { tr(it.label) }, document.light.ordinal) {
            document.light = Light.entries[it]
            markUnsaved()
            rerender("view", ::viewPanel)
        })
        gapped(label(tr("Figure height"), 12f, MUTED_TEXT))
        val figures = listOf(0f, 6f, 7.5f, 8f)
        addView(
            segmented(
                listOf(tr("Off"), tr("6 heads"), tr("7.5 heads"), tr("8 heads")),
                figures.indexOf(document.figure.getOrElse(2) { 0f }).coerceAtLeast(0),
            ) { setFigure(figures[it]) },
        )
        if (document.perspective.isNotEmpty() || document.figure.isNotEmpty() || document.symmetry != 0) {
            gapped(label(tr("Drag the circles to place your guides."), 12f, MUTED_TEXT))
        }
        document.print?.let { print ->
            gapped(label(tr("Book cover"), 12f, MUTED_TEXT))
            val shown = preferences.getBoolean("printGuides", true)
            gapped(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(label(print.describe(), 13f), LinearLayout.LayoutParams(0, -2, 1f))
                    addView(
                        smallChip(if (shown) tr("Hide guides") else tr("Show guides"), shown) {
                            preferences.edit().putBoolean("printGuides", !shown).apply()
                            closePanel()
                            showPrintGuides()
                            // Puts the toolbars back above the guides.
                            rebuildChrome()
                            showPanel("view", viewPanel())
                        },
                    )
                },
            )
        }
        gapped(actionRow(R.drawable.ic_flip, tr("Flip canvas"), tr("A fresh look at your drawing")) { canvas.flip() })
        gapped(label(tr("These change your view only, never your artwork."), 12f, MUTED_TEXT))
    }

    /** Shows the trim, bleed, safe areas, and spine of a book cover over the canvas. */
    private fun showPrintGuides() {
        printWindow?.dismiss()
        printWindow = null
        printOverlay = null
        val print = document.print ?: return
        if (isDestroyed || !preferences.getBoolean("printGuides", true)) return
        if (canvas.width == 0 || canvas.windowToken == null) {
            canvas.post { showPrintGuides() }
            return
        }
        val overlay = PrintGuideOverlay(this, print, document.width, document.height, canvas::canvasToScreen)
        printOverlay = overlay
        printWindow = PopupWindow(overlay, canvas.width, canvas.height).apply {
            isTouchable = false
            isClippingEnabled = false
            showAtLocation(canvas, Gravity.NO_GRAVITY, 0, 0)
        }
    }

    internal fun setSymmetry(mode: Int) {
        document.symmetry = mode
        if (document.symmetryCenter.size != 2) {
            document.symmetryCenter = listOf(document.width / 2f, document.height / 2f)
        }
        pushSymmetry()
        markUnsaved()
        if (panelKey == "view") {
            closePanel()
            showPanel("view", viewPanel())
        }
    }

    private fun pushSymmetry() {
        val mode = document.symmetry
        val center = document.symmetryCenter.takeIf { it.size == 2 } ?: listOf(0f, 0f)
        canvas.act { NativeEngine.setSymmetry(it, mode, center[0], center[1]) }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showSymmetryHandle() {
        if (document.symmetry == 0) return
        val handle = View(this).apply {
            background = rounded(ACCENT, 18).apply { setStroke(dp(3), Color.WHITE) }
            contentDescription = tr("Symmetry center")
        }
        val window = PopupWindow(handle, dp(36), dp(36)).apply { isClippingEnabled = false }
        handle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    val point = canvas.screenToCanvas(event.rawX, event.rawY)
                    document.symmetryCenter = listOf(point[0], point[1])
                    pushSymmetry()
                    positionHandles()
                }
                MotionEvent.ACTION_UP -> markUnsaved()
            }
            true
        }
        val spot = symmetrySpot()
        window.showAtLocation(canvas, Gravity.NO_GRAVITY, spot[0], spot[1])
        symmetryHandle = window
    }

    private fun symmetrySpot(): IntArray {
        val center = canvas.canvasToScreen(document.symmetryCenter[0], document.symmetryCenter[1])
        return intArrayOf(center[0].toInt() - dp(18), center[1].toInt() - dp(18))
    }

    internal fun setPerspectiveCount(count: Int) {
        val kept = document.perspective.take(count * 2)
        document.perspective = kept + defaultVanishingPoints(count, document.width, document.height).drop(kept.size)
        perspectiveLog.reset()
        pushPerspective()
        markUnsaved()
        rerender("view", ::viewPanel)
    }

    private fun pushPerspective() {
        val points = document.perspective.toFloatArray()
        canvas.snapGuides = document.perspective
        canvas.act { NativeEngine.setPerspective(it, points) }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showHandles() {
        val size = dp(36)
        val colors = listOf(ACCENT, 0xFF1D9E75.toInt(), 0xFF534AB7.toInt())
        for (index in 0 until document.perspective.size / 2) {
            val handle = View(this).apply {
                background = rounded(colors[index], 18).apply { setStroke(dp(3), TEXT_COLOR) }
                contentDescription = tr("Vanishing point %1", index + 1)
            }
            val window = PopupWindow(handle, size, size).apply { isClippingEnabled = false }
            handle.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_MOVE -> {
                        val point = canvas.screenToCanvas(event.rawX, event.rawY)
                        document.perspective = document.perspective.toMutableList().also {
                            it[index * 2] = point[0]
                            it[index * 2 + 1] = point[1]
                        }
                        pushPerspective()
                        positionHandles()
                    }
                    MotionEvent.ACTION_UP -> {
                        perspectiveLog.reset()
                        markUnsaved()
                    }
                }
                true
            }
            val spot = handleSpot(index)
            window.showAtLocation(canvas, Gravity.NO_GRAVITY, spot[0], spot[1])
            perspectiveHandles.add(window)
        }
    }

    private fun handleSpot(index: Int): IntArray {
        val center = canvas.canvasToScreen(document.perspective[index * 2], document.perspective[index * 2 + 1])
        return intArrayOf(center[0].toInt() - dp(18), center[1].toInt() - dp(18))
    }

    private fun positionHandles() {
        perspectiveHandles.forEachIndexed { index, window ->
            val spot = handleSpot(index)
            window.update(spot[0], spot[1], -1, -1)
        }
        symmetryHandle?.let { window ->
            val spot = symmetrySpot()
            window.update(spot[0], spot[1], -1, -1)
        }
    }

    private fun hideHandles() {
        perspectiveHandles.forEach { it.dismiss() }
        perspectiveHandles.clear()
        figureHandles.forEach { it.dismiss() }
        figureHandles.clear()
        symmetryHandle?.dismiss()
        symmetryHandle = null
    }

    private fun checkPerspective(path: FloatArray) {
        val drift = strokeDrift(path, document.perspective) ?: return
        perspectiveLog.add(drift, floatArrayOf(path[0], path[1], path[path.size - 2], path[path.size - 1]))
        if (drift > PERSPECTIVE_TOLERANCE) {
            unreadTips = true
            companion.mood = Mood.TIP
        }
    }

    /** Drawing Assist follows whichever guides are on: perspective, the grid, or the isometric guide. */
    internal fun applyAssist() {
        canvas.assistDirections = if (preferences.getBoolean(ASSIST_KEY, false)) ::assistDirections else null
    }

    private fun assistDirections(x: Float, y: Float): FloatArray {
        val directions = ArrayList<Float>()
        val points = document.perspective
        for (index in 0 until points.size / 2) directions += kotlin.math.atan2(points[index * 2 + 1] - y, points[index * 2] - x)
        // One point perspective also draws flat across and straight up; two point, straight up.
        if (points.size == 2) directions += listOf(0f, (PI / 2).toFloat())
        if (points.size == 4) directions += (PI / 2).toFloat()
        when (GUIDES.getOrNull(guide)) {
            "Grid" -> directions += listOf(0f, (PI / 2).toFloat())
            "Isometric" -> directions += listOf((PI / 6).toFloat(), (5 * PI / 6).toFloat(), (PI / 2).toFloat())
        }
        return directions.distinct().toFloatArray()
    }

    private fun applyViewOptions() {
        val mode = viewMode
        val lines = guide
        val frames = thumbnailFrames(document.width, document.height).flatMap { it.toList() }.toFloatArray()
        canvas.act {
            NativeEngine.setFrames(it, frames)
            NativeEngine.setViewOptions(it, mode, lines)
        }
        rerender("view", ::viewPanel)
    }

    private fun refreshLayers() = rerender("layers", ::layersPanel)

    internal fun openLayers() = togglePanel("layers", ::layersPanel)

    internal val renameField get() = renameInput

    internal fun barButtonForTest(key: String) = barButtons.getValue(key)

    internal val pickedForTest get() = pickedLayers.toSet()

    internal fun layerRowForTest(layer: LayerInfo) = layerRowIds.entries.first { it.value == layer.id }.key as LayerRowFrame

    internal fun setClip(layer: LayerInfo, clip: Boolean) {
        editLayers(structural = false) { layer.clip = clip }
    }

    private fun layerById(id: Int) = document.layers.firstOrNull { it.id == id }

    private fun captureLayers() = LayerState(document.layers, document.activeLayer, document.groups)

    private fun syncAlphaLock() {
        canvas.alphaLock = activeLayer()?.alphaLock == true && !editingMask
    }

    private val layerSlots get() = document.layers.size + document.layers.count { it.maskId != 0 }

    /** The engine layer that strokes land on: the layer itself, or its mask. */
    private fun paintTarget() = activeLayer()?.maskId?.takeIf { it != 0 && editingMask } ?: document.activeLayer

    private fun markMaskEditing() = markBars()

    internal fun setEditingMask(editing: Boolean) {
        if (editingMask == editing) return
        editingMask = editing
        val target = paintTarget()
        canvas.act { NativeEngine.setActiveLayer(it, target) }
        syncAlphaLock()
        markMaskEditing()
    }

    /** Adds a mask to the active layer. Any selection stays visible and the rest is hidden. */
    internal fun addMask() {
        val layer = activeLayer() ?: return
        if (onAdjustment()) return
        if (layerSlots >= maxLayers) {
            say(tr("This canvas can hold %1 layers", maxLayers), long = true)
            return
        }
        val id = document.nextLayerId++
        val owner = layer.id
        engineLayers.add(id)
        canvas.act {
            NativeEngine.createMask(it, owner, id)
            NativeEngine.clearSelection(it)
        }
        markSelection(false)
        editLayers(structural = false) {
            layer.maskId = id
            layer.maskEnabled = true
        }
        setEditingMask(true)
        say(tr("Paint to hide. Erase to bring it back."))
    }

    internal fun applyMask(layer: LayerInfo) {
        setEditingMask(false)
        val id = layer.id
        canvas.act { NativeEngine.applyMask(it, id) }
        editLayers(structural = false, pixels = true) { layer.maskId = 0 }
    }

    private fun deleteMask(layer: LayerInfo) {
        setEditingMask(false)
        editLayers(structural = false) { layer.maskId = 0 }
    }

    internal fun setMaskEnabled(layer: LayerInfo, enabled: Boolean) {
        if (!enabled) setEditingMask(false)
        editLayers(structural = false) { layer.maskEnabled = enabled }
    }

    /** Sends the document's layers to the engine. Light edits skip the costly active layer copy. */
    private fun syncLayers(structural: Boolean) {
        val layers = document.layers.map { it.copy() }
        val active = paintTarget()
        val shares = animationShares()
        if (document.animation) refreshAnimationBar()
        val reference = layers.firstOrNull { it.reference }?.id ?: 0
        canvas.act { engine ->
            if (structural) NativeEngine.setLayerOrder(engine, layers.map { it.id }.toIntArray())
            layers.forEach { applyLayerProperties(engine, it, shares[it.id] ?: 1f) }
            if (structural) NativeEngine.setActiveLayer(engine, active)
            NativeEngine.setReferenceLayer(engine, reference)
        }
        syncAlphaLock()
    }

    private fun editLayers(
        mergeKey: String? = null,
        structural: Boolean = true,
        pixels: Boolean = false,
        change: () -> Unit,
    ) {
        val before = captureLayers()
        change()
        history.record(Edit.Layers(before, captureLayers(), pixels, mergeKey))
        syncLayers(structural)
        markUnsaved()
        releaseRetiredLayers()
    }

    /** Layers removed from the document stay in the engine for undo, within a memory limit. */
    private fun releaseRetiredLayers() {
        if (engineLayers.size <= maxLayers + RETIRED_LAYERS) return
        val current = document.layers.flatMap { listOf(it.id, it.maskId) }.toSet()
        val retired = engineLayers - current
        history.clear()
        engineLayers.removeAll(retired)
        canvas.act { engine -> retired.forEach { NativeEngine.deleteLayer(engine, it) } }
        say(tr("Older undo steps were cleared to free memory"), long = true)
    }

    private fun restoreLayers(state: LayerState) {
        val previous = document.layers.flatMap { listOf(it.id, it.maskId) }.toSet()
        document.layers.clear()
        document.layers.addAll(state.layers.map { it.copy() })
        document.activeLayer = state.activeLayer
        document.groups.clear()
        document.groups.addAll(state.groups.map { it.copy() })
        // Only layers coming back need saving again. Their old files may already be gone.
        val returning = document.layers.flatMap { listOf(it.id, it.maskId) }.filter { it != 0 && it !in previous }
        if (activeLayer()?.maskId == 0) setEditingMask(false)
        canvas.act { engine -> returning.forEach { NativeEngine.markLayerDirty(engine, it) } }
        syncLayers(structural = true)
        refreshLayers()
        if (panelKey == "adjustment") {
            if (activeLayer()?.adjust != null) rerender("adjustment", ::adjustmentPanel) else closePanel()
        }
    }

    private fun undoEdit() {
        if (canvas.liquifyTool >= 0) return
        when (val edit = history.undo()) {
            null -> return
            Edit.Stroke -> {
                canvas.undo()
                writeJournal(JournalEntry.Undo)
                warmupStrokes.removeLastOrNull()?.let(undoneWarmupStrokes::add)
            }
            is Edit.Layers -> {
                if (edit.pixels) canvas.undo()
                restoreLayers(edit.before)
            }
        }
        markUnsaved()
    }

    private fun redoEdit() {
        if (canvas.liquifyTool >= 0) return
        when (val edit = history.redo()) {
            null -> return
            Edit.Stroke -> {
                canvas.redo()
                writeJournal(JournalEntry.Redo)
                undoneWarmupStrokes.removeLastOrNull()?.let(warmupStrokes::add)
            }
            is Edit.Layers -> {
                if (edit.pixels) canvas.redo()
                restoreLayers(edit.after)
            }
        }
        markUnsaved()
    }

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

    internal fun activeLayer() = document.layers.firstOrNull { it.id == document.activeLayer }

    private fun selectLayer(layer: LayerInfo) {
        editingMask = false
        markMaskEditing()
        document.activeLayer = layer.id
        syncAlphaLock()
        canvas.act { NativeEngine.setActiveLayer(it, layer.id) }
        if (document.animation) syncLayers(structural = false)
        markUnsaved()
    }

    /** Puts the exercise's guide on the bottom layer and a clear practice layer above it. */
    private fun setUpWarmupLayers(kind: WarmupKind) {
        val guide = drawWarmupGuide(kind, document.width, document.height, warmupLayout)
        val pixels = ArtworkStore.pixelBuffer(document.width, document.height)
        guide.copyPixelsToBuffer(pixels)
        guide.recycle()
        pixels.rewind()
        document.layers[0].name = tr("Guide")
        val id = document.nextLayerId++
        engineLayers.add(id)
        document.layers.add(LayerInfo(id, tr("Practice")))
        document.activeLayer = id
        canvas.act { engine ->
            NativeEngine.writeLayer(engine, 1, pixels)
            NativeEngine.markLayerDirty(engine, 1)
            NativeEngine.createLayer(engine, id)
            NativeEngine.setLayerOrder(engine, intArrayOf(1, id))
            NativeEngine.setActiveLayer(engine, id)
        }
    }

    private val practice by lazy { Practice(preferences) }

    private fun startWarmup(exercise: Warmup, level: Int) {
        startActivity(warmupIntent(this, exercise, level = level))
        finish()
    }

    /** In a warm-up, the companion's bubble tells you how the exercise went. */
    private fun warmupFeedbackNote(): View? {
        val exercise = warmup ?: return null
        val note = lastWarmupNote ?: return null
        val score = warmupScore
        fun beside(view: View) = view.apply { setPaddingRelative(0, 0, dp(HIDE_BUTTON_DP), 0) }
        return column().apply {
            if (score == null) {
                addView(beside(label(tr(exercise.title), 13f, MUTED_TEXT)))
            } else {
                addView(
                    beside(
                        LinearLayout(context).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            addView(label("$score", 30f).apply { typeface = android.graphics.Typeface.create(android.graphics.Typeface.SERIF, android.graphics.Typeface.NORMAL) })
                            val about = when {
                                score >= PASSING_SCORE && scoreBefore < PASSING_SCORE -> tr("Passed!")
                                score > scoreBefore && scoreBefore > 0 -> tr("Your best yet")
                                scoreBefore > 0 -> tr("Your best: %1", max(score, scoreBefore))
                                else -> tr("%1 or more passes it.", PASSING_SCORE)
                            }
                            addView(label(about, 13f, MUTED_TEXT), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
                        },
                    ),
                )
            }
            addView(if (score == null) beside(label(note, 14f)) else label(note, 14f))
            val harder = warmupLayout.level + 1
            if (score != null && score >= PASSING_SCORE && harder in practice.levels(exercise.kind)) {
                addView(
                    smallChip(tr("Try it on %1", tr(LEVEL_NAMES[harder - 1])), true) { startWarmup(exercise, harder) },
                    LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) },
                )
            }
        }
    }

    /** A slim bar under the canvas with the exercise, its feedback, and where to go next. */
    private fun showWarmupBar(exercise: Warmup) {
        val holder = warmupBarContent ?: FrameLayout(this).also { content ->
            warmupBarContent = content
            warmupBar = PopupWindow(content, -2, -2).apply {
                // The companion and its bubble live at the bottom left, so the bar keeps to the right.
                showAtLocation(canvas, Gravity.BOTTOM or Gravity.END, dp(20), dp(20))
                chrome.add(this)
            }
        }
        holder.removeAllViews()
        val card = column().apply {
            background = rounded(SURFACE, 20)
            setPadding(dp(16), dp(10), dp(10), dp(10))
            addView(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(
                        column().apply {
                            addView(label(tr(exercise.title), 14f).apply { isSingleLine = true })
                            sunLine(exercise)?.let { addView(label(it, 12f, MUTED_TEXT).apply { isSingleLine = true }) }
                        },
                    )
                    fun gap() = LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) }
                    addView(
                        smallChip(if (lastWarmupNote == null) tr("How did I do?") else tr("Look again"), true) { warmupFeedbackNow(exercise) },
                        LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(16) },
                    )
                    addView(smallChip(tr("Show me how")) { lessonSheet(exercise, practice, warmupLayout.level) }, gap())
                    addView(
                        smallChip(tr("Again")) { startWarmup(exercise, warmupLayout.level) },
                        gap(),
                    )
                    addView(
                        smallChip(tr("Another")) {
                            warmupPicker(companion.look, practice, WARMUPS[(WARMUPS.indexOf(exercise) + 1) % WARMUPS.size], exercise, ::startWarmup)
                        },
                        gap(),
                    )
                    addView(smallChip(tr("Finish")) { finish() }, gap())
                    for (index in 0 until childCount) (getChildAt(index) as? android.widget.TextView)?.isSingleLine = true
                },
            )
        }
        holder.addView(card)
        holder.measure(View.MeasureSpec.makeMeasureSpec(min(canvas.width - dp(32), dp(WARMUP_BAR_DP)), View.MeasureSpec.AT_MOST), View.MeasureSpec.UNSPECIFIED)
        warmupBar?.update(holder.measuredWidth, holder.measuredHeight)
    }

    /** Reads what you drew and lets the companion comment on just what the exercise practices. */
    internal fun warmupFeedbackNow(exercise: Warmup) {
        checkingWarmup = true
        closePanel()
        companion.mood = Mood.THINKING
        val strokes = warmupStrokes.map { path ->
            FloatArray(path.size) { index -> if (index % 2 == 0) path[index] / document.width else path[index] / document.height }
        }
        val width = WARMUP_READ_WIDTH
        val height = max(1, width * document.height / document.width)
        val layout = warmupLayout
        canvas.snapshot { engine ->
            val pixels = ArtworkStore.pixelBuffer(width, height)
            NativeEngine.readComposite(engine, width, height, pixels)
            val colors = rgbaToColors(pixels, width * height)
            saver.execute {
                val review = warmupReview(exercise.kind, WarmupWork(strokes, colors, width, height, layout))
                lastWarmupNote = review.text
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    checkingWarmup = false
                    lastWarmupMarks = review.marks
                    warmupScore = review.score
                    scoreBefore = review.score?.let { practice.record(exercise.kind, layout.level, it) } ?: 0
                    val passed = (review.score ?: 0) >= PASSING_SCORE
                    companion.mood = if (passed) Mood.CHEER else Mood.IDLE
                    if (passed) companion.postDelayed({ if (companion.mood == Mood.CHEER) companion.mood = Mood.IDLE }, CHEER_MS)
                    showWarmupBar(exercise)
                    closePanel()
                    showPanel("companion", companionPanel())
                }
            }
        }
    }

    @Volatile internal var lastWarmupNote: String? = null
    private var warmupScore: Int? = null
    private var scoreBefore = 0
    private var lastWarmupMarks: List<NoteMark> = emptyList()

    /** How much each layer shows while animating, by id. Empty when the artwork isn't animated. */
    private fun animationShares(): Map<Int, Float> {
        if (!document.animation) return emptyMap()
        val current = if (playingFrame >= 0) playingFrame else document.layers.indexOfFirst { it.id == document.activeLayer }
        val shares = frameShares(
            document.layers.size, current, onionSkin && playingFrame < 0,
            preferences.getInt("onionDepth", 1), preferences.getFloat("onionStrength", ONION_SHARE),
        )
        return document.layers.withIndex().associate { (index, layer) -> layer.id to shares[index] }
    }

    internal fun setAnimation(on: Boolean) {
        stopPlaying()
        document.animation = on
        markUnsaved()
        syncLayers(structural = false)
        if (on) {
            showAnimationBar()
            say(tr("Each layer is a frame now. Add frames with +, and the frames beside this one show faintly."), long = true)
        } else {
            hideAnimationBar()
        }
    }

    private fun hideAnimationBar() {
        animationBar?.let {
            chrome.remove(it)
            it.dismiss()
        }
        animationBar = null
        animationContent = null
    }

    private fun showAnimationBar() {
        hideAnimationBar()
        val holder = FrameLayout(this)
        animationContent = holder
        animationBar = PopupWindow(holder, -2, -2).apply {
            showAtLocation(canvas, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, dp(24))
            chrome.add(this)
        }
        refreshAnimationBar()
    }

    private fun refreshAnimationBar() {
        val holder = animationContent ?: return
        val window = animationBar ?: return
        val current = if (playingFrame >= 0) playingFrame else document.layers.indexOfFirst { it.id == document.activeLayer }
        holder.removeAllViews()
        val bar = pill().apply {
                setPadding(dp(8), dp(6), dp(8), dp(6))
                addView(chip(if (playingFrame >= 0) tr("Stop") else tr("Play"), playingFrame >= 0) { togglePlaying() })
                val frames = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
                document.layers.forEachIndexed { index, layer ->
                    frames.addView(
                        smallChip(if (layer.hold > 1) "${index + 1}·${layer.hold}" else "${index + 1}", index == current) {
                            stopPlaying()
                            selectLayer(layer)
                            refreshLayers()
                        },
                        LinearLayout.LayoutParams(if (layer.hold > 1) dp(44) else dp(32), -2).apply { marginStart = dp(4) },
                    )
                }
                frames.addView(smallChip("+") { addLayer() }, LinearLayout.LayoutParams(dp(32), -2).apply { marginStart = dp(4) })
                addView(frames, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(4) })
                fun gap() = LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) }
                addView(
                    chip(tr("Onion skin"), onionSkin) {
                        onionSkin = !onionSkin
                        syncLayers(structural = false)
                        refreshAnimationBar()
                    },
                    gap(),
                )
                if (onionSkin) {
                    val depth = preferences.getInt("onionDepth", 1)
                    addView(
                        chip(tr("±%1", depth)) {
                            preferences.edit().putInt("onionDepth", ONION_DEPTHS[(ONION_DEPTHS.indexOf(depth) + 1).mod(ONION_DEPTHS.size)]).apply()
                            syncLayers(structural = false)
                            refreshAnimationBar()
                        }.apply { contentDescription = tr("Frames onion skin shows") },
                        gap(),
                    )
                    val strength = preferences.getFloat("onionStrength", ONION_SHARE)
                    val strengthIndex = ONION_STRENGTHS.indexOfFirst { kotlin.math.abs(it - strength) < 0.01f }.coerceAtLeast(0)
                    addView(
                        chip("${(strength * 100).roundToInt()}%") {
                            preferences.edit().putFloat("onionStrength", ONION_STRENGTHS[(strengthIndex + 1).mod(ONION_STRENGTHS.size)]).apply()
                            syncLayers(structural = false)
                            refreshAnimationBar()
                        }.apply { contentDescription = tr("Onion skin strength") },
                        gap(),
                    )
                }
                val frame = document.layers.getOrNull(current)
                if (frame != null) {
                    addView(
                        chip(tr("Hold ×%1", frame.hold), frame.hold > 1) {
                            frame.hold = frame.hold % MOST_HOLD + 1
                            markUnsaved()
                            refreshAnimationBar()
                        }.apply { contentDescription = tr("How long this frame stays") },
                        gap(),
                    )
                }
                addView(
                    chip(tr(document.playMode.label)) {
                        document.playMode = PlayMode.entries[(document.playMode.ordinal + 1) % PlayMode.entries.size]
                        markUnsaved()
                        refreshAnimationBar()
                    },
                    gap(),
                )
                addView(
                    chip(tr("%1 fps", document.fps)) {
                        document.fps = ANIMATION_SPEEDS[(ANIMATION_SPEEDS.indexOf(document.fps) + 1).mod(ANIMATION_SPEEDS.size)]
                        markUnsaved()
                        refreshAnimationBar()
                    },
                    gap(),
                )
                addView(chip(tr("Video")) { exportAnimation(gif = false) }, gap())
                addView(chip(tr("GIF")) { exportAnimation(gif = true) }, gap())
            }
        // On a narrow screen the bar scrolls sideways instead of squeezing its buttons.
        holder.addView(
            HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(bar)
            },
        )
        holder.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        window.update(min(holder.measuredWidth, canvas.width - dp(32)), holder.measuredHeight)
    }

    private fun togglePlaying() {
        if (playingFrame >= 0) {
            stopPlaying()
            syncLayers(structural = false)
            return
        }
        if (document.layers.size < 2) {
            say(tr("Add a second frame to make an animation"))
            return
        }
        val start = document.layers.indexOfFirst { it.id == document.activeLayer }.coerceAtLeast(0)
        val order = playOrder(document.layers.map { it.hold }, document.playMode)
        playStep = order.indexOf(start).coerceAtLeast(0)
        playingFrame = start
        syncLayers(structural = false)
        handler.postDelayed(nextFrame, 1000L / document.fps)
    }

    private fun stopPlaying() {
        playingFrame = -1
        handler.removeCallbacks(nextFrame)
    }

    /** Renders each frame alone and plays them a few times in a video. */
    private fun exportAnimation(gif: Boolean) {
        stopPlaying()
        val layers = document.layers.map { it.copy() }
        if (layers.size < 2) {
            say(tr("Add a second frame to make an animation"))
            return
        }
        val scale = min(1f, ANIMATION_SIDE / max(document.width, document.height).toFloat())
        val width = (document.width * scale).toInt() and 1.inv()
        val height = (document.height * scale).toInt() and 1.inv()
        val fps = document.fps
        val name = document.name
        val restore = animationShares()
        val dir = File(cacheDir, "animation").apply {
            deleteRecursively()
            mkdirs()
        }
        say(tr("Exporting animation"))
        canvas.snapshot { engine ->
            val pixels = ArtworkStore.pixelBuffer(width, height)
            val files = layers.indices.map { frame ->
                val shares = frameShares(layers.size, frame, onion = false)
                layers.forEachIndexed { index, layer -> applyLayerProperties(engine, layer, shares[index]) }
                pixels.rewind()
                NativeEngine.readComposite(engine, width, height, pixels)
                pixels.rewind()
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                bitmap.copyPixelsFromBuffer(pixels)
                File(dir, "frame-%04d.png".format(frame)).also { file ->
                    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    bitmap.recycle()
                }
            }
            layers.forEach { applyLayerProperties(engine, it, restore[it.id] ?: 1f) }
            val holds = layers.map { it.hold }
            val mode = document.playMode
            if (gif) {
                saver.execute {
                    val saved = runCatching { saveGif(files, width, height, holds, mode, fps, name) }.isSuccess
                    dir.deleteRecursively()
                    runOnUiThread {
                        syncLayers(structural = false)
                        say(if (saved) tr("Saved to Pictures/Cappuccino") else tr("Couldn't export this animation"), long = true)
                    }
                }
                return@snapshot
            }
            saver.execute {
                val pass = playOrder(holds, mode).size
                val loops = max(1, (ANIMATION_SECONDS * fps + pass - 1) / pass)
                val saved = runCatching {
                    val target = store.exportVideoTarget(tr("%1 animation", name))!!
                    contentResolver.openFileDescriptor(target, "w")!!.use {
                        TimelapseEncoder.encodeFrames(files, width, height, animationTimeline(holds, mode, loops), fps, it.fileDescriptor)
                    }
                }.isSuccess
                dir.deleteRecursively()
                runOnUiThread {
                    syncLayers(structural = false)
                    say(if (saved) tr("Saved to Movies/Cappuccino") else tr("Couldn't export this animation"), long = true)
                }
            }
        }
    }

    /** Writes the frames as a GIF that plays as the animation does, holds and all. */
    private fun saveGif(files: List<File>, width: Int, height: Int, holds: List<Int>, mode: PlayMode, fps: Int, name: String) {
        val order = animationTimeline(holds, mode, 1)
        // Frames that hold become one longer frame, so the file stays small.
        val runs = ArrayList<Pair<Int, Int>>()
        order.forEach { frame ->
            if (runs.lastOrNull()?.first == frame) runs[runs.size - 1] = frame to runs.last().second + 1 else runs.add(frame to 1)
        }
        val pixels = files.map { file ->
            val bitmap = BitmapFactory.decodeFile(file.path)
            IntArray(width * height).also { bitmap.getPixels(it, 0, width, 0, 0, width, height); bitmap.recycle() }
        }
        val target = store.exportImageTarget(tr("%1 animation", name), "image/gif", "gif")!!
        contentResolver.openOutputStream(target)!!.use { out ->
            GifEncoder.encode(
                runs.map { pixels[it.first] }, width, height,
                runs.map { (it.second * 100f / fps).roundToInt() }, loop = mode != PlayMode.ONCE, out.buffered(),
            )
        }
    }

    private fun layersPanel(): View = column().apply {
        layerThumbnails.clear()
        layerRowIds.clear()
        val active = activeLayer()
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            if (pickingLayers) {
                minimumHeight = dp(40)
                addView(label(tr("Chosen layers: %1", pickedLayers.size), 16f), LinearLayout.LayoutParams(0, -2, 1f))
                addView(smallChip(tr("Done"), true) { stopPickingLayers() })
                return@apply
            }
            addView(label(tr("Layers"), 16f), LinearLayout.LayoutParams(0, -2, 1f))
            addView(iconButton(R.drawable.ic_check_layers, tr("Select layers")) { pickLayer(null) })
            // In an animation every layer is a frame, so there's nothing below for it to change.
            if (!document.animation) addView(iconButton(R.drawable.ic_adjust, tr("Add adjustment layer")) { addAdjustment() })
            addView(iconButton(R.drawable.ic_add, tr("Add layer")) { addLayer() })
        }
        addView(header)
        val rows = ArrayList<View>()
        val list = column()
        var shownGroup = 0
        document.layers.asReversed().forEach { layer ->
            val group = document.groups.firstOrNull { it.id == layer.groupId }
            if (group != null && group.id != shownGroup) {
                list.addView(
                    groupRow(group, list).apply { tag = "g${group.id}" },
                    LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(LAYER_GAP) },
                )
            }
            shownGroup = group?.id ?: 0
            if (group?.collapsed == true) return@forEach
            val row = layerRow(layer, rows, list)
            row.tag = if (group != null) "g${group.id}" else "l${layer.id}"
            layerRowIds[row] = layer.id
            rows.add(row)
            list.addView(
                row,
                LinearLayout.LayoutParams(-1, dp(LAYER_ROW)).apply {
                    topMargin = dp(LAYER_GAP)
                    marginStart = dp((if (group != null) 12 else 0) + (if (layer.clip) 20 else 0))
                },
            )
        }
        requestLayerThumbnails()
        val footer = when {
            pickingLayers -> layerPickActions()
            active != null -> layerTools(active)
            else -> null
        }
        // The list scrolls on its own, so the layer's tools stay in reach however many layers there are.
        val inner = dp(PANEL_WIDTH) - dp(28)
        fun heightOf(view: View): Int {
            view.measure(View.MeasureSpec.makeMeasureSpec(inner, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
            return view.measuredHeight
        }
        val room = minOf(dp(520), canvas.height - dp(84)) - dp(28) - heightOf(header) - (footer?.let(::heightOf) ?: 0) - dp(24)
        val scroller = BoundedScrollView(context).apply {
            maxHeight = max(room, dp(LAYER_ROW * 2))
            isVerticalScrollBarEnabled = false
            addView(list)
            setOnScrollChangeListener { _, _, y, _, _ -> layerListScroll = y }
            post {
                scrollTo(0, layerListScroll)
                revealActiveLayer(this, list)
            }
        }
        gapped(scroller)
        footer?.let { gapped(it) }
    }

    /** Scrolls just enough to show the layer you're on, when it changed or the panel just opened. */
    private fun revealActiveLayer(scroller: ScrollView, list: LinearLayout) {
        if (revealedLayer == document.activeLayer) return
        revealedLayer = document.activeLayer
        val row = (0 until list.childCount).map(list::getChildAt).firstOrNull { layerRowIds[it] == document.activeLayer } ?: return
        val edge = dp(LAYER_ROW / 2)
        if (row.top - edge < scroller.scrollY) {
            scroller.scrollTo(0, max(0, row.top - edge))
        } else if (row.bottom + edge > scroller.scrollY + scroller.height) {
            scroller.scrollTo(0, row.bottom + edge - scroller.height)
        }
    }

    /** Starts choosing several layers, with [layer] already chosen, or chooses or drops one more. */
    internal fun pickLayer(layer: LayerInfo?) {
        finishRename()
        pickingLayers = true
        layer?.let { if (!pickedLayers.remove(it.id)) pickedLayers.add(it.id) }
        refreshLayers()
    }

    private fun stopPickingLayers() {
        pickingLayers = false
        pickedLayers.clear()
        refreshLayers()
    }

    /** The active layer's opacity, blend, and tools, kept below the list. */
    private fun layerTools(active: LayerInfo): View = column().apply {
        addView(View(context).apply { setBackgroundColor(SURFACE_RAISED) }, LinearLayout.LayoutParams(-1, dp(1)))
        gapped(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(label(tr("Opacity"), 12f, MUTED_TEXT))
                addView(
                    SeekBar(context).apply {
                        max = 100
                        progress = (active.opacity * 100).roundToInt()
                        progressTintList = ColorStateList.valueOf(ACCENT)
                        thumbTintList = ColorStateList.valueOf(ACCENT)
                        contentDescription = tr("Layer opacity")
                        onChange {
                            val value = it / 100f
                            editLayers(mergeKey = "opacity${active.id}", structural = false) {
                                layerById(active.id)?.opacity = value
                            }
                        }
                    },
                    LinearLayout.LayoutParams(0, -2, 1f),
                )
                if (active.adjust == null) {
                    addView(
                        smallChip("${tr(BLEND_MODES[active.blend])} ▾") { }.apply {
                            setOnClickListener { chooseBlend(this, active) }
                        },
                    )
                }
            },
        )
        if (active.adjust != null) {
            gapped(
                tileGrid(
                    listOf(
                        iconTile(R.drawable.ic_adjust, tr("Edit")) { openAdjustment() },
                        iconTile(R.drawable.ic_clip, tr("Clip"), active.clip) {
                            setClip(active, !active.clip)
                            refreshLayers()
                        },
                        iconTile(R.drawable.ic_duplicate, tr("Duplicate")) { duplicateLayer(active) },
                        iconTile(R.drawable.ic_merge, tr("Merge")) { mergeDown(active) },
                        iconTile(R.drawable.ic_group, if (active.groupId != 0) tr("Ungroup") else tr("Group")) { toggleGroup(active) },
                        iconTile(R.drawable.ic_trash, tr("Delete")) { deleteLayer(active) },
                    ),
                    columns = 6,
                ),
            )
            gapped(label(tr("Paint on it to hide the effect. Erase to bring it back."), 12f, MUTED_TEXT))
            return@apply
        }
        gapped(
            tileGrid(
                listOf(
                    iconTile(R.drawable.ic_transform, tr("Transform")) { startTransform() },
                    iconTile(R.drawable.ic_select, tr("Select")) { selectWholeLayer(active) },
                    iconTile(R.drawable.ic_liquify, tr("Liquify")) { startLiquify() },
                    iconTile(R.drawable.ic_filter, tr("Filters")) { openFilters() },
                    iconTile(R.drawable.ic_adjust, tr("Adjust")) {
                        setEditingMask(false)
                        closePanel()
                        showPanel("adjust", adjustPanel())
                    },
                    iconTile(R.drawable.ic_mask, tr("Mask"), editingMask) {
                        if (active.maskId == 0) addMask() else setEditingMask(!editingMask)
                        refreshLayers()
                    },
                    iconTile(R.drawable.ic_clip, tr("Clip"), active.clip) {
                        setClip(active, !active.clip)
                        refreshLayers()
                    },
                    iconTile(R.drawable.ic_lock, tr("Lock"), active.alphaLock) { toggleAlphaLock(active) },
                    iconTile(R.drawable.ic_duplicate, tr("Duplicate")) { duplicateLayer(active) },
                    iconTile(R.drawable.ic_merge, tr("Merge")) { mergeDown(active) },
                    iconTile(R.drawable.ic_group, if (active.groupId != 0) tr("Ungroup") else tr("Group")) { toggleGroup(active) },
                    iconTile(R.drawable.ic_trash, tr("Delete")) { deleteLayer(active) },
                ),
                columns = 6,
            ),
        )
        val extras = ArrayList<View>()
        if (active.maskId != 0) {
            extras += smallChip(if (active.maskEnabled) tr("Turn mask off") else tr("Turn mask on")) {
                setMaskEnabled(active, !active.maskEnabled)
                refreshLayers()
            }
            extras += smallChip(tr("Apply mask")) {
                applyMask(active)
                refreshLayers()
            }
            extras += smallChip(tr("Delete mask")) {
                deleteMask(active)
                refreshLayers()
            }
        }
        if (active.text != null) extras += smallChip(tr("Edit text")) { askForText(active) }
        if (document.layers.count { it.visible } >= 2) extras += smallChip(tr("Merge visible")) { mergeVisible() }
        extras += smallChip(tr("Reference"), active.reference) { toggleReference(active) }.explained(tr("Reference"))
        extras += smallChip(tr("Import")) {
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"),
                PICK_LAYER_IMAGE,
            )
        }
        gapped(wrapRow(extras))
        if (editingMask) gapped(label(tr("Painting on the mask. Tap Mask to return to the layer."), 12f, ACCENT))
    }

    /** With transparency locked, paint only lands where the layer already has some. */
    private fun toggleAlphaLock(layer: LayerInfo) {
        editLayers(structural = false) { layer.alphaLock = !layer.alphaLock }
        syncAlphaLock()
        refreshLayers()
    }

    /**
     * Makes a layer the reference: fill and the magic wand find edges on it alone, so you can
     * fill on any layer using your line art. Only one layer is the reference at a time.
     */
    internal fun toggleReference(layer: LayerInfo) {
        val on = !layer.reference
        editLayers(structural = false) { document.layers.forEach { it.reference = on && it.id == layer.id } }
        if (on) say(tr("Fill and the magic wand now follow this layer's lines."))
        refreshLayers()
    }

    private fun layerPickActions(): View {
        val picked = document.layers.filter { it.id in pickedLayers }
        if (picked.isEmpty()) return label(tr("Tap the layers you want."), 12f, MUTED_TEXT)
        val hide = picked.any { it.visible }
        return tileGrid(
            listOf(
                iconTile(R.drawable.ic_group, tr("Group")) {
                    val id = document.nextGroupId++
                    editLayers {
                        document.groups.add(LayerGroup(id, tr("Group %1", id)))
                        picked.forEach { it.groupId = id }
                    }
                    stopPickingLayers()
                },
                iconTile(if (hide) R.drawable.ic_hidden else R.drawable.ic_visible, if (hide) tr("Hide") else tr("Show")) {
                    editLayers(structural = false) { picked.forEach { it.visible = !hide } }
                    refreshLayers()
                },
                iconTile(R.drawable.ic_merge, tr("Merge")) {
                    val places = picked.map(document.layers::indexOf).sorted()
                    if (places.last() - places.first() != places.size - 1) {
                        say(tr("Pick layers next to each other"))
                    } else if (document.layers[places.first()].adjust != null) {
                        say(tr("The lowest layer only changes color, so there's nothing to merge into."))
                    } else {
                        picked.drop(1).reversed().forEach(::mergeDown)
                        stopPickingLayers()
                    }
                },
                iconTile(R.drawable.ic_trash, tr("Delete")) {
                    if (picked.size >= document.layers.size) {
                        say(tr("An artwork needs at least one layer"))
                    } else {
                        setEditingMask(false)
                        editLayers {
                            val first = document.layers.indexOf(picked.first())
                            document.layers.removeAll(picked.toSet())
                            document.activeLayer = document.layers[max(0, first - 1)].id
                        }
                        stopPickingLayers()
                    }
                },
            ),
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun groupRow(group: LayerGroup, list: LinearLayout): View = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = rounded(ROAST, 10)
        setPadding(0, 0, dp(2), 0)
        // Dragging the handle carries the group header and all its layers together.
        val handle = ImageView(context).apply {
            setImageResource(R.drawable.ic_handle)
            contentDescription = tr("Reorder %1", group.name)
            setPadding(dp(6), dp(8), dp(6), dp(8))
        }
        val key = "g${group.id}"
        fun block() = (0 until list.childCount).map(list::getChildAt).filter { it.tag == key }
        var startY = 0f
        var scrolled = 0
        handle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startY = event.rawY
                    scrolled = 0
                    parent.requestDisallowInterceptTouchEvent(true)
                    block().forEach { it.alpha = 0.8f; it.elevation = dp(4).toFloat() }
                }
                MotionEvent.ACTION_MOVE -> {
                    scrolled += scrollWhileCarrying(list, event.rawY)
                    val shift = event.rawY - startY + scrolled
                    val carried = block()
                    carried.forEach { it.translationY = shift }
                    makeRoom(list, carried, shift)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val shift = event.rawY - startY + scrolled
                    val dropped = event.actionMasked == MotionEvent.ACTION_UP
                    // As with layers, the panel is rebuilt once this touch is delivered.
                    handler.post {
                        if (dropped) dropBlock(list, key, shift)
                        refreshLayers()
                    }
                }
            }
            true
        }
        addView(handle, LinearLayout.LayoutParams(dp(32), -1))
        setOnClickListener {
            group.collapsed = !group.collapsed
            markUnsaved()
            refreshLayers()
        }
        setOnLongClickListener {
            askForName(tr("Rename group"), group.name) { name ->
                editLayers(structural = false) { group.name = name }
                refreshLayers()
            }
            true
        }
        addView(
            label("${if (group.collapsed) "▸" else "▾"} ${group.name}"),
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        addView(
            iconButton(if (group.visible) R.drawable.ic_visible else R.drawable.ic_hidden, tr("Show or hide %1", group.name)) {
                editLayers(structural = false) { group.visible = !group.visible }
                refreshLayers()
            },
        )
    }

    /**
     * Places the list block tagged [key] (a group with its layers, or one loose layer) wherever its
     * middle lands after moving [shift] pixels, among the other blocks.
     */
    private fun dropBlock(list: LinearLayout, key: String, shift: Float) {
        val spans = LinkedHashMap<String, Pair<Int, Int>>()
        for (index in 0 until list.childCount) {
            val view = list.getChildAt(index)
            val tag = view.tag as? String ?: continue
            val span = spans[tag]
            spans[tag] = if (span == null) view.top to view.bottom else min(span.first, view.top) to max(span.second, view.bottom)
        }
        val own = spans.remove(key) ?: return
        val middle = (own.first + own.second) / 2f + shift
        val order = spans.keys.toMutableList()
        order.add(spans.values.count { (it.first + it.second) / 2f < middle }, key)
        moveBlocks(order)
    }

    /** Puts the layers in the order of [order], blocks listed top first as the panel shows them. */
    internal fun moveBlocks(order: List<String>) {
        val topFirst = order.flatMap { tag ->
            val id = tag.drop(1).toInt()
            if (tag[0] == 'g') document.layers.filter { it.groupId == id }.asReversed() else listOfNotNull(layerById(id))
        }
        val reordered = topFirst.asReversed()
        if (reordered.size != document.layers.size || reordered == document.layers) return
        editLayers {
            document.layers.clear()
            document.layers.addAll(reordered)
        }
        refreshLayers()
    }

    internal fun toggleGroup(layer: LayerInfo) {
        if (layer.groupId != 0) {
            val id = layer.groupId
            editLayers {
                document.layers.filter { it.groupId == id }.forEach { it.groupId = 0 }
                document.groups.removeAll { it.id == id }
            }
        } else {
            val index = document.layers.indexOf(layer)
            val below = document.layers.getOrNull(index - 1)
            val id = below?.groupId?.takeIf { it != 0 } ?: document.nextGroupId++
            editLayers {
                if (document.groups.none { it.id == id }) document.groups.add(LayerGroup(id, tr("Group %1", id)))
                layer.groupId = id
                below?.groupId = id
            }
        }
        refreshLayers()
    }

    internal fun setBlend(layer: LayerInfo, blend: Int) {
        editLayers(structural = false) { layerById(layer.id)?.blend = blend }
        refreshLayers()
    }

    /** Stays in the app's own window, so opening it never takes focus and flashes the screen. */
    private fun chooseBlend(anchor: View, layer: LayerInfo) {
        lateinit var list: PopupWindow
        val rows = column().apply {
            BLEND_GROUPS.forEachIndexed { group, indices ->
                if (group > 0) {
                    addView(
                        View(context).apply { setBackgroundColor(SURFACE_RAISED) },
                        LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(dp(8), dp(4), dp(8), dp(4)) },
                    )
                }
                indices.forEach { index ->
                    addView(
                        label(tr(BLEND_MODES[index]), 14f).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            minHeight = dp(40)
                            setPadding(dp(14), 0, dp(14), 0)
                            if (index == layer.blend) background = rounded(SURFACE_RAISED, 10)
                            setOnClickListener {
                                list.dismiss()
                                setBlend(layer, index)
                            }
                        },
                        LinearLayout.LayoutParams(-1, -2),
                    )
                }
            }
        }
        val body = ScrollView(this).apply {
            background = rounded(SURFACE, 12)
            elevation = dp(8).toFloat()
            setPadding(dp(6), dp(6), dp(6), dp(6))
            addView(rows)
        }
        // Eighteen modes don't fit under the chip on every screen, so the list scrolls within what's left.
        val spot = IntArray(2).also(anchor::getLocationInWindow)
        // The chip sits low in the layers panel, so the list opens above it when that has more room.
        val room = max(window.decorView.height - spot[1] - anchor.height, spot[1]) - dp(16)
        body.measure(View.MeasureSpec.makeMeasureSpec(dp(BLEND_LIST_WIDTH), View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        list = PopupWindow(body, dp(BLEND_LIST_WIDTH), min(body.measuredHeight, max(room, dp(200)))).apply {
            isOutsideTouchable = true
            isClippingEnabled = true
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            elevation = dp(8).toFloat()
            showAsDropDown(anchor, 0, dp(4), Gravity.END)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun layerRow(layer: LayerInfo, rows: List<View>, list: LinearLayout): View {
        val selected = layer.id == document.activeLayer
        val thumbnail = ImageView(this).apply {
            background = rounded(Color.WHITE, 4)
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = tr("%1 preview", layer.name)
        }
        val adjust = layer.adjust
        if (adjust != null) {
            // An adjustment has no picture of its own: it shows what it does, and a tap opens it.
            thumbnail.background = rounded(SURFACE, 4)
            thumbnail.scaleType = ImageView.ScaleType.CENTER_INSIDE
            thumbnail.setImageResource(filterIcon(ADJUSTMENT_KINDS.first { it.id == adjust.kind }))
            thumbnail.contentDescription = tr("Edit %1", layer.name)
        } else {
            layerPreviews[layer.id]?.let(thumbnail::setImageBitmap)
            layerThumbnails[layer.id] = thumbnail
        }
        thumbnail.setOnClickListener {
            finishRename()
            if (adjust != null) {
                selectLayer(layer)
                openAdjustment()
            } else {
                toggleSolo(layer)
            }
        }
        val handle = ImageView(this).apply {
            setImageResource(R.drawable.ic_handle)
            contentDescription = tr("Reorder %1", layer.name)
            setPadding(dp(6), dp(10), dp(6), dp(10))
        }
        val content = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            val highlighted = if (pickingLayers) layer.id in pickedLayers else selected
            background = rounded(if (highlighted) ACCENT else SURFACE_RAISED, 10)
            setPadding(dp(6), 0, dp(2), 0)
            setOnClickListener {
                finishRename()
                if (pickingLayers) {
                    if (!pickedLayers.remove(layer.id)) pickedLayers.add(layer.id)
                } else {
                    selectLayer(layer)
                }
                refreshLayers()
            }
            // A two-finger tap on the row changes its opacity by sliding on the canvas.
            var twoFingers = 0L
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_POINTER_DOWN -> if (event.pointerCount == 2) twoFingers = event.eventTime
                    MotionEvent.ACTION_POINTER_UP -> if (twoFingers != 0L && event.eventTime - twoFingers < TWO_FINGER_TAP_MS) {
                        twoFingers = 0L
                        selectLayer(layer)
                        quickOpacity(layer)
                        return@setOnTouchListener true
                    }
                    MotionEvent.ACTION_DOWN -> twoFingers = 0L
                }
                false
            }
            addView(handle, LinearLayout.LayoutParams(dp(32), -1))
            addView(thumbnail, LinearLayout.LayoutParams(dp(THUMBNAIL_WIDTH), dp(THUMBNAIL_HEIGHT)))
            addView(
                if (renamingLayer == layer.id) renameField(layer) else layerName(layer, selected),
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) },
            )
            // The lock sits with the layer's tools, and shows here only while it's on.
            if (layer.alphaLock) addView(iconButton(R.drawable.ic_lock, tr("Lock transparency")) { toggleAlphaLock(layer) })
            addView(
                iconButton(if (layer.visible) R.drawable.ic_visible else R.drawable.ic_hidden, tr("Show or hide %1", layer.name)) {
                    editLayers(structural = false) { layer.visible = !layer.visible }
                    refreshLayers()
                },
            )
        }
        val actions = LinearLayout(this).apply {
            fun action(icon: Int, name: String, color: Int, run: () -> Unit) = addView(
                iconButton(icon, name) { run() }.apply { background = rounded(color, 10) },
                LinearLayout.LayoutParams(dp(52), -1).apply { marginStart = dp(LAYER_GAP) },
            )
            action(R.drawable.ic_duplicate, tr("Duplicate"), COCOA) { duplicateLayer(layer) }
            action(R.drawable.ic_trash, tr("Delete"), DELETE_COLOR) { deleteLayer(layer) }
            layoutParams = FrameLayout.LayoutParams(-2, -1, Gravity.END)
        }
        val pickMark = ImageView(this).apply {
            setImageResource(R.drawable.ic_check_layers)
            scaleType = ImageView.ScaleType.CENTER
            layoutParams = FrameLayout.LayoutParams(dp(56), -1, Gravity.START)
        }
        val row = LayerRowFrame(this, content, actions, pickMark, dp(38))
        var startY = 0f
        var scrolled = 0
        fun lift(rawY: Float) {
            startY = rawY
            scrolled = 0
            row.parent?.requestDisallowInterceptTouchEvent(true)
            row.alpha = 0.8f
            row.elevation = dp(4).toFloat()
        }
        fun carry(rawY: Float) {
            scrolled += scrollWhileCarrying(list, rawY)
            row.translationY = rawY - startY + scrolled
            makeRoom(list, listOf(row), row.translationY)
        }
        fun drop(rawY: Float, dropped: Boolean) {
            val shift = rawY - startY + scrolled
            // The panel is rebuilt after this touch is delivered, not while the row being
            // dragged still holds it, which the scroll view can't take.
            handler.post { if (dropped) dropLayerRow(list, layer, row, shift) else refreshLayers() }
        }
        row.gestures = renamingLayer != layer.id
        row.canOpen = !pickingLayers
        row.onTouch = { openLayerRow?.takeIf { it !== row }?.close() }
        row.onOpen = { openLayerRow = row }
        row.onPick = { handler.post { pickLayer(layer) } }
        row.onHold = { handler.post { startRename(layer) } }
        row.onCarryStart = ::lift
        row.onCarry = ::carry
        row.onCarryEnd = ::drop
        handle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> lift(event.rawY)
                MotionEvent.ACTION_MOVE -> carry(event.rawY)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> drop(event.rawY, event.actionMasked == MotionEvent.ACTION_UP)
            }
            true
        }
        return row
    }

    /** While a row or a group is carried, the rows it passes slide aside to show where it will land. */
    private fun makeRoom(list: LinearLayout, carried: List<View>, shift: Float) {
        val first = carried.minOf { it.top }
        val last = carried.maxOf { it.bottom }
        val room = (last - first + dp(LAYER_GAP)).toFloat()
        val middle = (first + last) / 2f + shift
        for (index in 0 until list.childCount) {
            val row = list.getChildAt(index)
            if (row in carried) continue
            val center = (row.top + row.bottom) / 2f
            val target = when {
                row.top >= last && center < middle -> -room
                row.bottom <= first && center > middle -> room
                else -> 0f
            }
            if (row.translationY != target) row.animate().translationY(target).setDuration(120).start()
        }
    }

    /** Scrolls the list when a carried row nears its top or bottom, and returns how far it went. */
    private fun scrollWhileCarrying(list: LinearLayout, rawY: Float): Int {
        val scroller = list.parent as? ScrollView ?: return 0
        val at = IntArray(2).also(scroller::getLocationOnScreen)
        val edge = dp(36)
        val step = when {
            rawY < at[1] + edge -> -dp(10)
            rawY > at[1] + scroller.height - edge -> dp(10)
            else -> 0
        }
        val before = scroller.scrollY
        if (step != 0) scroller.scrollBy(0, step)
        return scroller.scrollY - before
    }

    /** Puts a carried layer where its middle landed, joining or leaving groups as dropLayer() decides. */
    private fun dropLayerRow(list: LinearLayout, layer: LayerInfo, row: View, shift: Float) {
        val middle = (row.top + row.bottom) / 2f + shift
        val others = (0 until list.childCount).map(list::getChildAt).filter { it !== row }
        val shown = others.mapNotNull { view ->
            layerRowIds[view]?.let { id -> ShownRow.Layer(id, layerById(id)?.groupId ?: 0) }
                ?: (view.tag as? String)?.takeIf { it.startsWith("g") }?.let { tag ->
                    val id = tag.drop(1).toInt()
                    ShownRow.Header(id, document.groups.firstOrNull { it.id == id }?.collapsed == true)
                }
        }
        val slot = others.count { (it.top + it.bottom) / 2f < middle }
        val before = document.layers.map { it.id }
        val (bottomFirst, group) = dropLayer(before, document.layers.associate { it.id to it.groupId }, layer.id, shown, slot)
        if (bottomFirst == before && group == layer.groupId) {
            refreshLayers()
            return
        }
        editLayers {
            val byId = document.layers.associateBy { it.id }
            document.layers.clear()
            document.layers.addAll(bottomFirst.mapNotNull(byId::get))
            layer.groupId = group
            // A group its last layer left goes too.
            document.groups.removeAll { candidate -> document.layers.none { it.groupId == candidate.id } }
        }
        refreshLayers()
    }

    /** Tapping the name of the layer you're on renames it right there; other taps pick the layer. */
    private fun layerName(layer: LayerInfo, selected: Boolean): View =
        label(if (layer.maskId != 0) "◐ ${layer.name}" else layer.name).let { name ->
            name.maxLines = 1
            name.ellipsize = android.text.TextUtils.TruncateAt.END
            val detail = listOfNotNull(
                BLEND_MODES[layer.blend].takeIf { layer.blend != 0 }?.let { tr(it) },
                "${(layer.opacity * 100).roundToInt()}%".takeIf { layer.opacity < 0.995f },
                tr("Reference").takeIf { layer.reference },
            )
            if (detail.isEmpty()) {
                name.setPadding(0, dp(12), 0, dp(12))
                return@let name
            }
            // A quiet second line sums up the layer, so you don't have to open it to know.
            column().apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
                addView(name)
                addView(
                    label(detail.joinToString(" · "), 11f, name.currentTextColor).apply {
                        alpha = 0.7f
                        maxLines = 1
                    },
                )
            }
        }.apply {
            setOnClickListener {
                when {
                    pickingLayers -> {
                        if (!pickedLayers.remove(layer.id)) pickedLayers.add(layer.id)
                        refreshLayers()
                    }
                    selected -> startRename(layer)
                    else -> {
                        finishRename()
                        selectLayer(layer)
                        refreshLayers()
                    }
                }
            }
        }

    private fun renameField(layer: LayerInfo): EditText = EditText(this).apply {
        setText(layer.name)
        textSize = 14f
        setTextColor(TEXT_COLOR)
        setSingleLine()
        imeOptions = EditorInfo.IME_ACTION_DONE
        background = rounded(SURFACE, 6)
        setPadding(dp(6), dp(4), dp(6), dp(4))
        contentDescription = tr("Rename layer")
        renameInput = this
        setOnEditorActionListener { _, _, _ ->
            finishRename()
            true
        }
        post {
            requestFocus()
            selectAll()
            getSystemService(InputMethodManager::class.java)?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    internal fun startRename(layer: LayerInfo) {
        if (pickingLayers) return
        finishRename()
        renamingLayer = layer.id
        // The panel takes keyboard focus only while a name is being typed.
        panel?.let {
            it.isFocusable = true
            it.update()
        }
        refreshLayers()
    }

    /** Keeps the typed name. Called on Done, on tapping elsewhere, and when the panel closes. */
    internal fun finishRename() {
        val input = renameInput
        val id = renamingLayer
        renameInput = null
        renamingLayer = 0
        if (id == 0 || input == null) return
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(input.windowToken, 0)
        panel?.let {
            it.isFocusable = false
            it.update()
        }
        val name = input.text.toString().trim()
        val layer = layerById(id)
        if (layer != null && name.isNotEmpty() && name != layer.name) {
            editLayers(structural = false) { layer.name = name }
        }
        refreshLayers()
    }

    private fun requestLayerThumbnails() {
        val width = THUMBNAIL_WIDTH * 2
        val height = THUMBNAIL_HEIGHT * 2
        layerPreviews.keys.retainAll(document.layers.map { it.id }.toSet())
        document.layers.map { it.id }.forEach { id ->
            canvas.snapshot { engine ->
                val pixels = ArtworkStore.pixelBuffer(width, height)
                NativeEngine.readLayerThumbnail(engine, id, width, height, pixels)
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                pixels.rewind()
                bitmap.copyPixelsFromBuffer(pixels)
                runOnUiThread {
                    layerPreviews[id] = bitmap
                    layerThumbnails[id]?.setImageBitmap(bitmap)
                }
            }
        }
    }

    internal fun addLayer(name: String? = null) {
        if (layerSlots >= maxLayers) {
            say(tr("This canvas can hold %1 layers", maxLayers), long = true)
            return
        }
        val id = document.nextLayerId++
        engineLayers.add(id)
        canvas.act { NativeEngine.createLayer(it, id) }
        editLayers {
            val index = document.layers.indexOfFirst { it.id == document.activeLayer } + 1
            document.layers.add(index, LayerInfo(id, name ?: tr("Layer %1", id)))
            document.activeLayer = id
        }
        refreshLayers()
    }

    private fun duplicateLayer(layer: LayerInfo) {
        if (layerSlots >= maxLayers) {
            say(tr("This canvas can hold %1 layers", maxLayers), long = true)
            return
        }
        setEditingMask(false)
        val id = document.nextLayerId++
        engineLayers.add(id)
        val mask = if (layer.maskId != 0) document.nextLayerId++ else 0
        if (mask != 0) engineLayers.add(mask)
        val sourceMask = layer.maskId
        canvas.act {
            NativeEngine.duplicateLayer(it, layer.id, id)
            if (mask != 0) NativeEngine.duplicateLayer(it, sourceMask, mask)
        }
        editLayers {
            val copy = layer.copy(id = id, name = tr("%1 copy", layer.name), file = null, maskId = mask, maskFile = null)
            document.layers.add(document.layers.indexOf(layer) + 1, copy)
            document.activeLayer = id
        }
        refreshLayers()
    }

    internal fun mergeDown(layer: LayerInfo) {
        val index = document.layers.indexOf(layer)
        if (index == 0) {
            say(tr("There isn't a layer below this one"))
            return
        }
        val below = document.layers[index - 1]
        if (below.adjust != null) {
            say(tr("The layer below only changes color. Merge that one down first."))
            return
        }
        setEditingMask(false)
        canvas.act { NativeEngine.mergeLayerDown(it, layer.id, below.id) }
        editLayers(pixels = true) {
            document.layers.remove(layer)
            if (below.maskEnabled) below.maskId = 0
            document.activeLayer = below.id
        }
        refreshLayers()
    }

    /** Merges every visible layer into the lowest one, in drawing order. Hidden layers stay as they are. */
    internal fun mergeVisible() {
        val visible = document.layers.filter { it.visible }
        if (visible.size < 2) {
            say(tr("Show at least two layers to merge them"))
            return
        }
        if (visible.first().adjust != null) {
            say(tr("The lowest layer only changes color, so there's nothing to merge into."))
            return
        }
        // Hidden layers between them don't change the picture, so the visible ones gather together first.
        val base = document.layers.indexOf(visible.first())
        visible.drop(1).forEachIndexed { offset, layer -> moveLayerTo(layer.id, base + 1 + offset) }
        visible.drop(1).forEach { layer -> layerById(layer.id)?.let(::mergeDown) }
    }

    /** Shows only [layer], or brings the others back when it's already shown alone. */
    private fun toggleSolo(layer: LayerInfo) {
        val restore = soloRestore
        if (restore != null && soloLayer == layer.id) {
            soloRestore = null
            editLayers(structural = false) { document.layers.forEach { it.visible = it.id in restore } }
        } else {
            soloRestore = document.layers.filter { it.visible }.map { it.id }.toSet()
            soloLayer = layer.id
            editLayers(structural = false) { document.layers.forEach { it.visible = it.id == layer.id } }
            say(tr("Showing only this layer. Tap its picture again to bring the others back."))
        }
        refreshLayers()
    }

    private fun moveLayerTo(id: Int, target: Int) {
        val layer = layerById(id) ?: return
        val to = target.coerceIn(0, document.layers.size - 1)
        if (to == document.layers.indexOf(layer)) return
        editLayers {
            document.layers.remove(layer)
            document.layers.add(to, layer)
        }
        refreshLayers()
    }

    internal fun deleteLayer(layer: LayerInfo) {
        if (document.layers.size == 1) {
            say(tr("An artwork needs at least one layer"))
            return
        }
        editingMask = false
        markMaskEditing()
        editLayers {
            val index = document.layers.indexOf(layer)
            document.layers.remove(layer)
            document.activeLayer = document.layers[max(0, index - 1)].id
        }
        refreshLayers()
    }

    private fun askForName(title: String, current: String, done: (String) -> Unit) = askSheet(title, current, done)

    /** The artwork itself: its name, variations, size, and history. */
    private fun artworkPanel(): View = column().apply {
        addView(label(document.name, 16f))
        addView(label(tr("%1 x %2 pixels · %3 of %4 layers", document.width, document.height, layerSlots, maxLayers), 12f, MUTED_TEXT))
        gapped(
            actionRow(R.drawable.ic_rename, tr("Rename artwork")) {
                closePanel()
                askForName(tr("Rename artwork"), document.name) {
                    document.name = it
                    markUnsaved()
                }
            },
        )
        gapped(label(tr("Variations"), 13f, MUTED_TEXT))
        gapped(actionRow(R.drawable.ic_duplicate, tr("Make a variation"), tr("Try another version, keeping this one")) { makeVariation() })
        val family = store.variations(document.id)
        if (family.size > 1) {
            val cell = (dp(PANEL_WIDTH) - dp(36)) / 2
            gapped(
                GridLayout(context).apply {
                    columnCount = 2
                    family.forEach { art ->
                        addView(
                            column().apply {
                                setOnClickListener { if (art.id != document.id) openVariation(art.id) }
                                addView(
                                    ImageView(context).apply {
                                        scaleType = ImageView.ScaleType.CENTER_CROP
                                        background = rounded(if (art.id == document.id) ACCENT else SURFACE_RAISED, 8)
                                        setPadding(dp(2), dp(2), dp(2), dp(2))
                                        contentDescription = tr("%1 preview", art.name)
                                        thumbnails.show(store.thumbnail(art.id), cell, this)
                                    },
                                    LinearLayout.LayoutParams(cell, cell * 2 / 3),
                                )
                                addView(label(art.name, 12f, MUTED_TEXT).apply { maxLines = 1 })
                            },
                            GridLayout.LayoutParams().apply {
                                width = cell
                                setMargins(0, 0, dp(4), dp(4))
                            },
                        )
                    }
                },
            )
        }
        gapped(
            actionRow(R.drawable.ic_transform, tr("Canvas size"), tr("Crop, extend, or scale, as a new variation")) {
                showCanvasSize()
            },
        )
        gapped(
            actionRow(R.drawable.ic_actions, tr("History"), tr("Step back through your strokes and changes")) {
                closePanel()
                showPanel("history", historyPanel())
            },
        )
        gapped(
            actionRow(R.drawable.ic_duplicate, tr("Earlier versions"), tr("How this artwork looked in past sittings")) {
                closePanel()
                showPanel("versions", versionsPanel())
            },
        )
    }

    private fun createPanel(): View = column().apply {
        addView(label(tr("Create"), 16f))
        gapped(
            actionRow(R.drawable.ic_text, tr("Add text"), tr("Titles, names, and labels")) {
                closePanel()
                askForText()
            },
        )
        gapped(
            actionRow(R.drawable.ic_copy, tr("Make a sticker"), tr("Add a die-cut border around your drawing")) { openStickerPanel() },
        )
        gapped(
            actionRow(R.drawable.ic_palette, tr("Color variants"), tr("Try this design in new colors")) {
                closePanel()
                showPanel("variants", variantsPanel())
            },
        )
        gapped(
            actionRow(R.drawable.ic_video, if (document.animation) tr("Stop animating") else tr("Animate"), tr("Each layer becomes a frame")) {
                closePanel()
                setAnimation(!document.animation)
            },
        )
    }

    private fun studyPanel(): View = column().apply {
        addView(label(tr("Study"), 16f))
        gapped(
            actionRow(R.drawable.ic_figure, tr("Figure guide"), tr("Place a body or face and check its proportions")) {
                closePanel()
                openFigureGuide()
            },
        )
        gapped(
            actionRow(R.drawable.ic_cube, tr("3D model"), tr("Turn a figure, head, or shape to draw from")) {
                closePanel()
                openModel()
            },
        )
        gapped(
            actionRow(R.drawable.ic_timer, tr("Pose session"), tr("Draw a new pose each time the clock runs out")) {
                closePanel()
                showPanel("poses", posesPanel())
            },
        )
        gapped(label(tr("Start with layers"), 12f, MUTED_TEXT))
        gapped(
            actionRow(R.drawable.ic_head, tr("Character"), tr("Sketch, line art, flat colors, shadows, and lights")) {
                addSetup(tr("Character"), CHARACTER_LAYERS)
            },
        )
        gapped(
            actionRow(R.drawable.ic_landscape, tr("Environment"), tr("Near, middle, far, and sky, with a perspective guide")) {
                if (addSetup(tr("Environment"), ENVIRONMENT_LAYERS) && document.perspective.isEmpty()) setPerspectiveCount(2)
            },
        )
    }

    /** Adds a group of named layers above the active one, ready to sketch on. One undo takes them all back. */
    internal fun addSetup(name: String, setup: List<SetupLayer>): Boolean {
        if (layerSlots + setup.size > maxLayers) {
            say(tr("This canvas can hold %1 layers", maxLayers), long = true)
            return false
        }
        closePanel()
        setEditingMask(false)
        val ids = setup.map { document.nextLayerId++ }
        engineLayers.addAll(ids)
        canvas.act { engine -> ids.forEach { NativeEngine.createLayer(engine, it) } }
        editLayers {
            // Above the active layer's whole group, so the new group doesn't split it.
            val active = activeLayer()
            val index = document.layers.indexOfLast { it.id == active?.id || (active != null && active.groupId != 0 && it.groupId == active.groupId) } + 1
            val group = document.nextGroupId++
            document.groups.add(LayerGroup(group, name))
            document.layers.addAll(
                index,
                setup.mapIndexed { i, it -> LayerInfo(ids[i], tr(it.name), it.opacity, blend = it.blend, clip = it.clip, groupId = group) },
            )
            document.activeLayer = ids.last()
        }
        refreshLayers()
        say(tr("Layers ready. You're on Sketch."))
        return true
    }

    // --- Pose sessions ----------------------------------------------------------------------------

    private var poseSubject = 0
    private var poseSeconds = 60
    private var poseLayers = true
    private var poseSession: PoseSession? = null
    private var poseWindow: PopupWindow? = null
    private var poseImage: ImageView? = null
    private var poseClock: android.widget.TextView? = null
    private var poseBar: android.widget.ProgressBar? = null

    private val poseTick = object : Runnable {
        override fun run() {
            val session = poseSession ?: return
            session.tick(android.os.SystemClock.elapsedRealtime())
            showPoseClock(session)
            // The pose waits for the pen, so a stroke is never cut in two.
            if (session.finished && !penDown) nextPose()
            handler.postDelayed(this, POSE_TICK_MS)
        }
    }

    private fun posesPanel(): View = column().apply {
        addView(label(tr("Pose session"), 16f))
        gapped(label(tr("A pose floats beside your canvas until its time is up, then a new one takes its place."), 12f, MUTED_TEXT))
        fun choice(title: String, options: List<String>, selected: Int, pick: (Int) -> Unit) {
            gapped(label(title, 12f, MUTED_TEXT))
            addView(
                segmented(options, selected) {
                    pick(it)
                    rerender("poses", ::posesPanel)
                },
            )
        }
        choice(tr("Draw"), listOf(tr("Figures"), tr("Heads"), tr("Hands"), tr("Forms")), poseSubject) { poseSubject = it }
        choice(tr("Time for each"), listOf(tr("30 s"), tr("1 min"), tr("2 min"), tr("5 min")), POSE_TIMES.indexOf(poseSeconds)) { poseSeconds = POSE_TIMES[it] }
        choice(tr("New layer for each"), listOf(tr("Off"), tr("On")), if (poseLayers) 1 else 0) { poseLayers = it == 1 }
        gapped(
            wrapRow(
                listOf(
                    smallChip(tr("Start"), true) {
                        closePanel()
                        startPoses()
                    },
                ),
            ),
        )
    }

    private fun startPoses() {
        endPoses(quiet = true)
        poseSession = PoseSession(poseSubject, poseSeconds, kotlin.random.Random.nextLong())
        showPoseWindow()
        nextPose()
        handler.postDelayed(poseTick, POSE_TICK_MS)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showPoseWindow() {
        val side = min(dp(230), canvas.height * 2 / 5)
        val picture = ImageView(this).apply {
            background = rounded(TEXT_COLOR, 14)
            clipToOutline = true
            contentDescription = tr("Pose to draw. Drag it to move it.")
        }
        val clock = label("", 14f)
        val bar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = ColorStateList.valueOf(ACCENT)
        }
        val pause = smallChip(tr("Pause")) { }
        pause.setOnClickListener {
            val session = poseSession ?: return@setOnClickListener
            session.paused = !session.paused
            pause.text = if (session.paused) tr("Resume") else tr("Pause")
        }
        val card = column().apply {
            background = rounded(SURFACE, 18)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            addView(picture, LinearLayout.LayoutParams(side, side))
            addView(bar, LinearLayout.LayoutParams(side, dp(8)).apply { topMargin = dp(6) })
            addView(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(clock, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(4) })
                    addView(pause)
                    addView(smallChip(tr("Next")) { if (!penDown) nextPose() }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(4) })
                    addView(smallChip(tr("End")) { endPoses() }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(4) })
                },
                LinearLayout.LayoutParams(side, -2).apply { topMargin = dp(6) },
            )
        }
        card.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val window = PopupWindow(card, card.measuredWidth, card.measuredHeight)
        // Clear of the size bar, and of the layers and colors you open on the right while drawing.
        var x = dp(64)
        var y = dp(76)
        var grab = floatArrayOf(0f, 0f)
        picture.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> grab = floatArrayOf(event.rawX - x, event.rawY - y)
                MotionEvent.ACTION_MOVE -> {
                    x = (event.rawX - grab[0]).toInt().coerceIn(0, max(0, canvas.width - card.width))
                    y = (event.rawY - grab[1]).toInt().coerceIn(0, max(0, canvas.height - card.height))
                    window.update(x, y, -1, -1)
                }
            }
            true
        }
        window.showAtLocation(canvas, Gravity.NO_GRAVITY, x, y)
        poseWindow = window
        poseImage = picture
        poseClock = clock
        poseBar = bar
    }

    private fun showPoseClock(session: PoseSession) {
        val left = session.secondsLeft
        poseClock?.text = "${session.count} · ${left / 60}:${(left % 60).toString().padStart(2, '0')}"
        poseBar?.progress = (session.share * 1000).toInt()
    }

    private fun nextPose() {
        val session = poseSession ?: return
        val layerNeeded = poseLayers && session.needsLayer
        val pose = session.next(android.os.SystemClock.elapsedRealtime())
        showPoseClock(session)
        if (layerNeeded) {
            if (layerSlots < maxLayers) {
                val before = activeLayer()?.id?.takeIf { it == session.layer }
                addLayer(tr("Pose %1", session.drawn + 1))
                session.layer = document.activeLayer
                if (before != null) editLayers(structural = false) { layerById(before)?.visible = false }
                refreshLayers()
            } else if (!session.toldFull) {
                session.toldFull = true
                say(tr("No room for more layers, so the next poses share this one."), long = true)
            }
        }
        val view = pose.view(POSE_SIZE)
        modelRenderer.execute {
            NativeEngine.modelShape(pose.shape)
            NativeEngine.modelBody(pose.body, pose.hand)
            pose.joints?.let { NativeEngine.modelPose(it) }
            val pixels = java.nio.ByteBuffer.allocateDirect(POSE_SIZE * POSE_SIZE * 4).order(ByteOrder.nativeOrder())
            NativeEngine.modelRender(view, POSE_SIZE, POSE_SIZE, pixels)
            val bitmap = Bitmap.createBitmap(POSE_SIZE, POSE_SIZE, Bitmap.Config.ARGB_8888)
            pixels.rewind()
            bitmap.copyPixelsFromBuffer(pixels)
            runOnUiThread { poseImage?.setImageBitmap(bitmap) }
        }
    }

    private fun endPoses(quiet: Boolean = false) {
        val session = poseSession ?: return
        handler.removeCallbacks(poseTick)
        poseSession = null
        poseWindow?.dismiss()
        poseWindow = null
        poseImage = null
        if (quiet || session.drawn == 0) return
        companion.cheer()
        say(if (session.drawn == 1) tr("One pose drawn.") else tr("%1 poses drawn.", session.drawn))
    }

    private fun exportPanel(): View = column().apply {
        addView(label(tr("Export"), 16f))
        gapped(
            actionRow(R.drawable.ic_layers, tr("Design sheet"), tr("All variations on one page")) {
                closePanel()
                exportSheet()
            },
        )
        gapped(
            actionRow(R.drawable.ic_export, tr("Frames as PNGs"), tr("One image per thumbnail frame")) {
                closePanel()
                exportFrames()
            },
        )
        gapped(
            actionRow(
                R.drawable.ic_export, tr("Print-ready PDF"),
                if (document.print != null) tr("With bleed at 300 dpi, saved to Download") else tr("At 300 dpi, saved to Download"),
            ) {
                closePanel()
                exportPrintPdf()
            },
        )
        if (document.print != null) {
            gapped(
                actionRow(R.drawable.ic_export, tr("Front cover JPEG"), tr("Trimmed, for online stores and ebooks")) {
                    closePanel()
                    exportFrontCover()
                },
            )
        }
        gapped(
            actionRow(R.drawable.ic_export, tr("PNG image"), tr("Flattened, saved to Pictures")) {
                closePanel()
                exportPng()
            },
        )
        gapped(
            actionRow(R.drawable.ic_layersfile, tr("PSD file"), tr("Keeps your layers, saved to Download")) {
                closePanel()
                exportPsd()
            },
        )
        gapped(
            actionRow(R.drawable.ic_video, tr("Time-lapse"), tr("A video of your progress")) {
                closePanel()
                askTimelapseLength()
            },
        )
    }

    private fun settingsPanel(): View = column().apply {
        addView(label(tr("Settings"), 16f))
        gapped(
            actionRow(R.drawable.ic_view, tr("Focus mode"), tr("Only the canvas, with a tab to bring the tools back")) {
                setFocusMode(true)
            },
        )
        gapped(
            actionRow(R.drawable.ic_companion, tr("Gestures and shortcuts"), tr("Every tap, hold, and key the app knows")) {
                closePanel()
                showPanel("gestures", gesturesPanel())
            },
        )
        gapped(label(tr("Toolbars"), 13f, MUTED_TEXT))
        gapped(label(tr("Hold a button to lift it, then drop it on another bar."), 12f, MUTED_TEXT))
        gapped(
            actionRow(R.drawable.ic_settings, tr("Reset bars")) {
                preferences.edit().remove(BARS_KEY).apply()
                closePanel()
                rebuildChrome()
            },
        )
        gapped(label(tr("Language"), 13f, MUTED_TEXT))
        gapped(
            segmented(Language.entries.map { it.label }, I18n.language.ordinal) { index ->
                setLanguage(Language.entries[index])
            },
        )
        gapped(label(tr("Pen button"), 13f, MUTED_TEXT))
        gapped(
            segmented(listOf(tr("Pick color"), tr("Eraser"), tr("Undo"), tr("QuickMenu")), canvas.penButtonAction) { action ->
                canvas.penButtonAction = action
                preferences.edit().putInt("penButton", action).apply()
                rerender("settings", ::settingsPanel)
            },
        )
        gapped(label(tr("Companion"), 13f, MUTED_TEXT))
        val visible = preferences.getBoolean("companion", true)
        gapped(
            actionRow(R.drawable.ic_companion, if (visible) tr("Hide companion") else tr("Wake companion")) {
                setCompanionVisible(!visible)
            },
        )
    }

    private class TextDraft(val editing: LayerInfo?, var text: String, var style: TextStyle, var size: Float, val color: Int)

    private fun askForText(editing: LayerInfo? = null) {
        showTextSheet(
            TextDraft(
                editing, editing?.text.orEmpty(), editing?.textStyle ?: lastTextStyle,
                editing?.textSize?.takeIf { it > 0f } ?: DEFAULT_TEXT_SIZE, editing?.textColor ?: canvas.brushColor,
            ),
        )
    }

    /** Sets text with a live preview: font, weight, size, spacing, and alignment. */
    private fun showTextSheet(draft: TextDraft) {
        val dialog = android.app.Dialog(this)
        val light = Color.luminance(draft.color) < 0.5f
        val previewWidth = min(dp(480), resources.displayMetrics.widthPixels - dp(72))
        val previewHeight = dp(TEXT_PREVIEW_HEIGHT)
        // Painted by the same code as the canvas, so outline, shadow, and turn show as they will land.
        val preview = android.widget.ImageView(this).apply {
            background = rounded(if (light) FOAM else ESPRESSO, 12)
            clipToOutline = true
        }
        var shown: Bitmap? = null
        fun refreshPreview() {
            val page = Bitmap.createBitmap(previewWidth, previewHeight, Bitmap.Config.ARGB_8888)
            val text = draft.text.ifBlank { tr("Your title") }
            val lines = text.count { it == '\n' } + 1
            val size = previewHeight * 0.5f / max(1f, lines * draft.style.leading)
            drawLettering(this, android.graphics.Canvas(page), text, draft.style, size, draft.color, previewWidth / 2f, previewHeight / 2f)
            preview.setImageBitmap(page)
            shown?.recycle()
            shown = page
        }
        val input = EditText(this).apply {
            hint = tr("Your text")
            setText(draft.text)
            setTextColor(TEXT_COLOR)
            setHintTextColor(MUTED_TEXT)
            background = rounded(SURFACE_RAISED, 10)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            minLines = 2
            gravity = Gravity.TOP or Gravity.START
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(text: android.text.Editable?) {
                    draft.text = text.toString()
                    refreshPreview()
                }
            })
        }
        val options = column()
        fun showOptions() {
            options.removeAllViews()
            options.addView(label(tr("Font"), 12f, MUTED_TEXT))
            val fonts = SYSTEM_FONTS.map { it.first to tr(it.second) } + importedFonts(this)
            options.gapped(
                wrapRow(
                    fonts.map { (key, name) ->
                        smallChip(name, draft.style.font == key) {
                            draft.style = draft.style.copy(font = key)
                            refreshPreview()
                            showOptions()
                        }.apply { typeface = typefaceFor(context, TextStyle(font = key)) }
                    } + smallChip("+ ${tr("Font file")}") {
                        draft.text = input.text.toString()
                        textDraft = draft
                        dialog.dismiss()
                        startActivityForResult(
                            Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),
                            PICK_FONT,
                        )
                    },
                ),
            )
            options.gapped(
                LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(
                        smallChip(tr("Bold"), draft.style.bold) {
                            draft.style = draft.style.copy(bold = !draft.style.bold)
                            refreshPreview()
                            showOptions()
                        }.apply { typeface = Typeface.DEFAULT_BOLD },
                    )
                    addView(
                        smallChip(tr("Italic"), draft.style.italic) {
                            draft.style = draft.style.copy(italic = !draft.style.italic)
                            refreshPreview()
                            showOptions()
                        }.apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.ITALIC) },
                        LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) },
                    )
                    addView(
                        segmented(listOf(tr("Left"), tr("Center"), tr("Right")), draft.style.align) {
                            draft.style = draft.style.copy(align = it)
                            refreshPreview()
                            showOptions()
                        },
                        LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) },
                    )
                },
            )
            val turns = listOf(0, 90, -90)
            options.gapped(label(tr("Direction"), 12f, MUTED_TEXT))
            options.addView(
                segmented(listOf(tr("Across"), tr("Down the spine"), tr("Up the spine")), turns.indexOf(draft.style.turn).coerceAtLeast(0)) {
                    draft.style = draft.style.copy(turn = turns[it])
                    refreshPreview()
                    showOptions()
                },
            )
            options.gapped(
                valueSlider(tr("Outline"), 0, 10, (draft.style.outline * 100).roundToInt(), { if (it == 0) tr("Off") else "$it" }) {
                    draft.style = draft.style.copy(outline = it / 100f)
                    refreshPreview()
                },
            )
            options.gapped(
                LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    listOf(Color.BLACK to tr("Dark outline"), Color.WHITE to tr("Light outline")).forEach { (tone, name) ->
                        addView(
                            smallChip(name, draft.style.outline > 0f && draft.style.outlineColor == tone) {
                                draft.style = draft.style.copy(outlineColor = tone, outline = draft.style.outline.takeIf { it > 0f } ?: 0.03f)
                                refreshPreview()
                                showOptions()
                            },
                            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) },
                        )
                    }
                    addView(
                        smallChip(tr("Shadow"), draft.style.shadow) {
                            draft.style = draft.style.copy(shadow = !draft.style.shadow)
                            refreshPreview()
                            showOptions()
                        },
                    )
                },
            )
            options.gapped(
                valueSlider(tr("Size"), 10, 300, (draft.size * 1000).roundToInt(), { "%.1f%%".format(it / 10f) }) {
                    draft.size = it / 1000f
                },
            )
            options.gapped(
                valueSlider(tr("Letter spacing"), -10, 60, (draft.style.tracking * 100).roundToInt(), { "%+d".format(it) }) {
                    draft.style = draft.style.copy(tracking = it / 100f)
                    refreshPreview()
                },
            )
            options.gapped(
                valueSlider(tr("Line spacing"), 70, 200, (draft.style.leading * 100).roundToInt(), { "%.2f×".format(it / 100f) }) {
                    draft.style = draft.style.copy(leading = it / 100f)
                    refreshPreview()
                },
            )
        }
        showOptions()
        refreshPreview()
        val body = column().apply {
            background = rounded(SURFACE, 20)
            setPadding(dp(20), dp(18), dp(20), dp(18))
            addView(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(label(if (draft.editing == null) tr("Add text") else tr("Edit text"), 18f), LinearLayout.LayoutParams(0, -2, 1f))
                    addView(smallChip(tr("Cancel")) { dialog.dismiss() })
                    addView(
                        smallChip(if (draft.editing == null) tr("Add") else tr("Save"), true) {
                            val text = input.text.toString()
                            if (text.isBlank()) return@smallChip
                            dialog.dismiss()
                            lastTextStyle = draft.style
                            val editing = draft.editing
                            if (editing == null) addText(text, draft.size, draft.style) else replaceText(editing, text, draft.size, draft.style)
                        },
                        LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) },
                    )
                },
            )
            gapped(input)
            gapped(preview)
            (preview.layoutParams as LinearLayout.LayoutParams).height = previewHeight
            gapped(options)
        }
        dialog.setOnDismissListener { preview.setImageDrawable(null) }
        dialog.setContentView(ScrollView(this).apply { addView(body) })
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setLayout(min(dp(520), resources.displayMetrics.widthPixels - dp(32)), ViewGroup.LayoutParams.WRAP_CONTENT)
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dialog.show()
    }

    private fun valueSlider(name: String, from: Int, to: Int, value: Int, show: (Int) -> String, change: (Int) -> Unit): View = column().apply {
        val shown = label(show(value.coerceIn(from, to)), 12f, TEXT_COLOR)
        addView(
            LinearLayout(context).apply {
                addView(label(name, 12f, MUTED_TEXT), LinearLayout.LayoutParams(0, -2, 1f))
                addView(shown)
            },
        )
        addView(
            SeekBar(context).apply {
                min = from
                max = to
                progress = value.coerceIn(from, to)
                contentDescription = name
                progressTintList = ColorStateList.valueOf(ACCENT)
                thumbTintList = ColorStateList.valueOf(ACCENT)
                onChange {
                    shown.text = show(it)
                    change(it)
                }
            },
        )
    }

    private fun drawTextPage(text: String, style: TextStyle, size: Float, color: Int, centerX: Float, centerY: Float): java.nio.ByteBuffer {
        val page = Bitmap.createBitmap(document.width, document.height, Bitmap.Config.ARGB_8888)
        drawLettering(this, android.graphics.Canvas(page), text, style, size, color, centerX, centerY)
        val pixels = ArtworkStore.pixelBuffer(document.width, document.height)
        page.copyPixelsToBuffer(pixels)
        page.recycle()
        pixels.rewind()
        return pixels
    }

    /** Swaps in freshly set text where the old text now sits, so editing it keeps your placement. */
    internal fun replaceText(layer: LayerInfo, text: String, heightShare: Float, style: TextStyle = layer.textStyle) {
        val width = TEXT_FIND_WIDTH
        val height = max(1, width * document.height / document.width)
        val small = ArtworkStore.pixelBuffer(width, height)
        val color = layer.textColor
        val id = document.nextLayerId++
        engineLayers.add(id)
        canvas.act { engine ->
            NativeEngine.readLayerThumbnail(engine, layer.id, width, height, small)
            small.rewind()
            var left = width
            var top = height
            var right = -1
            var bottom = -1
            for (y in 0 until height) {
                for (x in 0 until width) {
                    if (small.get((y * width + x) * 4 + 3).toInt() and 0xFF <= 8) continue
                    left = min(left, x)
                    right = max(right, x)
                    top = min(top, y)
                    bottom = max(bottom, y)
                }
            }
            val found = right >= 0
            val centerX = if (found) (left + right + 1) / 2f / width * document.width else document.width / 2f
            val centerY = if (found) (top + bottom + 1) / 2f / height * document.height else document.height / 2f
            val pixels = drawTextPage(text, style, document.height * heightShare, color, centerX, centerY)
            NativeEngine.createLayer(engine, id)
            NativeEngine.writeLayer(engine, id, pixels)
            NativeEngine.markLayerDirty(engine, id)
            runOnUiThread {
                editLayers {
                    val index = document.layers.indexOf(layer)
                    document.layers[index] = layer.copy(
                        id = id, name = text.lineSequence().first().take(24), text = text, textSize = heightShare,
                        file = null, maskId = 0, maskFile = null, textStyle = style,
                    )
                    document.activeLayer = id
                }
                refreshLayers()
            }
        }
    }

    private fun importLayerImage(uri: android.net.Uri) {
        val name = contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0)?.substringBeforeLast('.') else null
        }?.take(24) ?: tr("Image")
        val width = document.width
        val height = document.height
        saver.execute {
            val image = runCatching {
                android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
                    decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                    val shrink = min(1f, min(width / info.size.width.toFloat(), height / info.size.height.toFloat()))
                    decoder.setTargetSize(max(1, (info.size.width * shrink).toInt()), max(1, (info.size.height * shrink).toInt()))
                }
            }.getOrNull()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (image == null) {
                    say(tr("Couldn't read this image"))
                } else {
                    addImage(image, name)
                }
            }
        }
    }

    /** Places an image in the middle of a new layer and starts a transform so it can be moved. */
    internal fun addImage(image: Bitmap, name: String) {
        if (layerSlots >= maxLayers) {
            say(tr("This canvas can hold %1 layers", maxLayers), long = true)
            return
        }
        setEditingMask(false)
        val page = Bitmap.createBitmap(document.width, document.height, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(page).drawBitmap(
            image, (document.width - image.width) / 2f, (document.height - image.height) / 2f,
            android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG),
        )
        val pixels = ArtworkStore.pixelBuffer(document.width, document.height)
        page.copyPixelsToBuffer(pixels)
        page.recycle()
        image.recycle()
        pixels.rewind()
        val id = document.nextLayerId++
        engineLayers.add(id)
        canvas.act { engine ->
            NativeEngine.createLayer(engine, id)
            NativeEngine.writeLayer(engine, id, pixels)
            NativeEngine.markLayerDirty(engine, id)
        }
        editLayers {
            val index = document.layers.indexOfFirst { it.id == document.activeLayer } + 1
            document.layers.add(index, LayerInfo(id, name))
            document.activeLayer = id
        }
        startTransform()
    }

    /** Draws text on a new layer and starts a transform so it can be placed. */
    internal fun addText(text: String, heightShare: Float, style: TextStyle = TextStyle()) {
        if (layerSlots >= maxLayers) {
            say(tr("This canvas can hold %1 layers", maxLayers), long = true)
            return
        }
        setEditingMask(false)
        val color = canvas.brushColor
        // On a book cover, new text starts where it belongs: the spine for turned text, otherwise the front.
        val print = document.print
        val folds = print?.folds()
        val front = when {
            print == null -> intArrayOf(0, 0, document.width, document.height)
            style.turn != 0 && folds != null -> print.front().let { intArrayOf(folds[0].toInt(), it[1], folds[1].toInt(), it[3]) }
            else -> print.front()
        }
        val pixels = drawTextPage(text, style, document.height * heightShare, color, (front[0] + front[2]) / 2f, (front[1] + front[3]) / 2f)
        val id = document.nextLayerId++
        engineLayers.add(id)
        canvas.act { engine ->
            NativeEngine.createLayer(engine, id)
            NativeEngine.writeLayer(engine, id, pixels)
            NativeEngine.markLayerDirty(engine, id)
        }
        editLayers {
            val index = document.layers.indexOfFirst { it.id == document.activeLayer } + 1
            document.layers.add(
                index,
                LayerInfo(id, text.lineSequence().first().take(24), text = text, textSize = heightShare, textColor = color, textStyle = style),
            )
            document.activeLayer = id
        }
        startTransform()
    }

    private fun stickerLayers() = document.layers.filter { it.visible && !it.sticker && document.groups.none { group -> group.id == it.groupId && !group.visible } }

    private data class StickerLayer(val id: Int, val opacity: Float, val adjusts: Boolean)

    /** Lays an adjustment's picture over the art drawn so far, only where there's art. */
    private fun recolorSticker(painter: android.graphics.Canvas, engine: Long, id: Int, opacity: Float, width: Int, height: Int) {
        val pixels = ArtworkStore.pixelBuffer(width, height)
        NativeEngine.readAdjustedLayer(engine, id, width, height, true, pixels)
        pixels.rewind()
        val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        picture.copyPixelsFromBuffer(pixels)
        val paint = android.graphics.Paint().apply {
            alpha = (opacity * 255).toInt()
            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_ATOP)
        }
        painter.drawBitmap(picture, 0f, 0f, paint)
        picture.recycle()
    }

    /** Reads a small copy of the drawing once, so the border slider can answer right away. */
    internal fun openStickerPanel() {
        val longest = max(document.width, document.height)
        val width = max(1, document.width * STICKER_SIDE / longest)
        val height = max(1, document.height * STICKER_SIDE / longest)
        val layers = stickerLayers().map { StickerLayer(it.id, it.opacity, it.adjust != null) }
        canvas.snapshot { engine ->
            val art = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val painter = android.graphics.Canvas(art)
            val alpha = ByteArray(width * height)
            layers.forEach { (id, opacity, adjusts) ->
                if (adjusts) {
                    recolorSticker(painter, engine, id, opacity, width, height)
                    return@forEach
                }
                val pixels = ArtworkStore.pixelBuffer(width, height)
                NativeEngine.readLayerThumbnail(engine, id, width, height, pixels)
                pixels.rewind()
                for (index in alpha.indices) {
                    val value = (pixels.get(index * 4 + 3).toInt() and 0xFF) * opacity
                    if (value > (alpha[index].toInt() and 0xFF)) alpha[index] = value.toInt().toByte()
                }
                pixels.rewind()
                val layer = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                layer.copyPixelsFromBuffer(pixels)
                painter.drawBitmap(layer, 0f, 0f, android.graphics.Paint().apply { this.alpha = (opacity * 255).toInt() })
                layer.recycle()
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                stickerArt = art
                stickerAlpha = alpha
                stickerSmallAlpha = null
                stickerWidth = width
                stickerHeight = height
                closePanel()
                showPanel("sticker", stickerPanel())
            }
        }
    }

    private fun stickerRadius() = (stickerBorder * MAX_BORDER * STICKER_SIDE).coerceAtLeast(1f)

    /** The border, with its shadow behind it, ready to draw at any size. */
    private fun paintSticker(
        target: android.graphics.Canvas,
        shape: ByteArray,
        shapeWidth: Int,
        shapeHeight: Int,
        outputWidth: Int,
        outputHeight: Int,
    ) {
        val pixels = IntArray(shape.size) { ((shape[it].toInt() and 0xFF) shl 24) or 0xFFFFFF }
        val small = Bitmap.createBitmap(pixels, shapeWidth, shapeHeight, Bitmap.Config.ARGB_8888)
        val scale = outputWidth / shapeWidth.toFloat()
        val box = android.graphics.RectF(0f, 0f, outputWidth.toFloat(), outputHeight.toFloat())
        if (stickerShadow) {
            val blur = 6f * scale
            val outline = small.extractAlpha()
            val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                alpha = SHADOW_ALPHA
                maskFilter = android.graphics.BlurMaskFilter(blur, android.graphics.BlurMaskFilter.Blur.NORMAL)
            }
            target.save()
            target.translate(0f, blur * 0.6f)
            target.drawBitmap(outline, null, box, paint)
            target.restore()
            outline.recycle()
        }
        val red = Color.red(stickerColor).toFloat()
        val green = Color.green(stickerColor).toFloat()
        val blue = Color.blue(stickerColor).toFloat()
        // Sharpens an enlarged edge, so a small shape still cuts a clean line.
        val enlarged = scale > 1f
        val edge = android.graphics.ColorMatrix(
            floatArrayOf(
                0f, 0f, 0f, 0f, red, 0f, 0f, 0f, 0f, green, 0f, 0f, 0f, 0f, blue,
                0f, 0f, 0f, if (enlarged) 5f else 1f, if (enlarged) -510f else 0f,
            ),
        )
        target.drawBitmap(
            small, null, box,
            android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = android.graphics.ColorMatrixColorFilter(edge)
            },
        )
        small.recycle()
    }

    private fun refreshStickerPreview() {
        val alpha = stickerAlpha ?: return
        val art = stickerArt ?: return
        val image = stickerImage ?: return
        val radius = stickerRadius() / STICKER_PREVIEW_STEP
        val shapeWidth = stickerWidth / STICKER_PREVIEW_STEP
        val shapeHeight = stickerHeight / STICKER_PREVIEW_STEP
        val request = ++stickerRequest
        stickerWorker.execute {
            // A slider sends many values, and only the newest one is worth drawing.
            if (request != stickerRequest) return@execute
            val small = stickerSmallAlpha ?: shrinkAlpha(alpha, stickerWidth, stickerHeight, STICKER_PREVIEW_STEP).also { stickerSmallAlpha = it }
            val shape = stickerShape(small, shapeWidth, shapeHeight, radius) ?: return@execute
            val height = STICKER_PREVIEW * stickerHeight / stickerWidth
            val preview = Bitmap.createBitmap(STICKER_PREVIEW, height, Bitmap.Config.ARGB_8888)
            val painter = android.graphics.Canvas(preview)
            painter.drawColor(ROAST)
            paintSticker(painter, shape, shapeWidth, shapeHeight, STICKER_PREVIEW, height)
            painter.drawBitmap(art, null, android.graphics.RectF(0f, 0f, STICKER_PREVIEW.toFloat(), height.toFloat()), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            runOnUiThread { if (request == stickerRequest) image.setImageBitmap(preview) }
        }
    }

    private fun stickerPanel(): View = column().apply {
        addView(label(tr("Make a sticker"), 16f))
        val alpha = stickerAlpha
        val filled = alpha?.count { (it.toInt() and 0xFF) > 24 }?.toFloat()?.div(alpha.size) ?: 0f
        if (filled == 0f) {
            gapped(label(tr("Draw something first."), 13f, MUTED_TEXT))
            return@apply
        }
        val image = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = rounded(ROAST, 10)
            clipToOutline = true
            contentDescription = tr("Sticker preview")
        }
        stickerImage = image
        gapped(image)
        image.layoutParams.height = dp(190)
        if (filled >= FULL_CANVAS_SHARE) {
            gapped(label(tr("Your drawing fills the canvas. Keep the background on its own hidden layer for a shaped sticker."), 12f, MUTED_TEXT))
        }
        addView(toolSlider(tr("Border size"), (stickerBorder * 100).roundToInt()) {
            stickerBorder = it / 100f
            refreshStickerPreview()
        })
        gapped(
            wrapRow(
                listOf(
                    tr("White") to Color.WHITE,
                    tr("Black") to Color.BLACK,
                    tr("Your color") to canvas.brushColor,
                ).map { (name, color) ->
                    smallChip(name, stickerColor == color) {
                        stickerColor = color
                        rerender("sticker", ::stickerPanel)
                    }
                } + smallChip(tr("Shadow"), stickerShadow) {
                    stickerShadow = !stickerShadow
                    rerender("sticker", ::stickerPanel)
                },
            ),
        )
        gapped(
            wrapRow(
                listOf(
                    smallChip(tr("Add sticker layer"), true) { makeSticker(export = false) },
                    smallChip(tr("Save as PNG")) { makeSticker(export = true) },
                ),
            ),
        )
        refreshStickerPreview()
    }

    /** Puts the drawing and its border together on one new top layer, replacing an older sticker. */
    internal fun makeSticker(export: Boolean) {
        val alpha = stickerAlpha ?: return
        val old = document.layers.filter { it.sticker }
        if (old.isEmpty() && layerSlots >= maxLayers) {
            say(tr("This canvas can hold %1 layers", maxLayers), long = true)
            return
        }
        val width = document.width
        val height = document.height
        val name = tr("%1 sticker", document.name)
        val radius = stickerRadius()
        val layers = stickerLayers().map { StickerLayer(it.id, it.opacity, it.adjust != null) }
        closePanel()
        say(tr("Making your sticker"))
        saver.execute {
            val shape = stickerShape(alpha, stickerWidth, stickerHeight, radius) ?: return@execute
            val page = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val painter = android.graphics.Canvas(page)
            paintSticker(painter, shape, stickerWidth, stickerHeight, width, height)
            canvas.snapshot { engine ->
                // The art gathers on its own, so an adjustment never recolors the border.
                val art = painter.saveLayer(null, null)
                layers.forEach { (id, opacity, adjusts) ->
                    if (adjusts) {
                        recolorSticker(painter, engine, id, opacity, width, height)
                        return@forEach
                    }
                    val pixels = ArtworkStore.pixelBuffer(width, height)
                    NativeEngine.readLayerThumbnail(engine, id, width, height, pixels)
                    pixels.rewind()
                    val layer = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    layer.copyPixelsFromBuffer(pixels)
                    painter.drawBitmap(layer, 0f, 0f, android.graphics.Paint().apply { this.alpha = (opacity * 255).toInt() })
                    layer.recycle()
                }
                painter.restoreToCount(art)
                val pixels = ArtworkStore.pixelBuffer(width, height)
                page.copyPixelsToBuffer(pixels)
                page.recycle()
                pixels.rewind()
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    setEditingMask(false)
                    val id = document.nextLayerId++
                    engineLayers.add(id)
                    canvas.act { engine ->
                        NativeEngine.createLayer(engine, id)
                        NativeEngine.writeLayer(engine, id, pixels)
                        NativeEngine.markLayerDirty(engine, id)
                    }
                    editLayers {
                        document.layers.removeAll(old.toSet())
                        document.layers.add(LayerInfo(id, tr("Sticker"), sticker = true))
                        document.activeLayer = id
                    }
                    if (export) {
                        saver.execute {
                            val saved = runCatching { store.exportPng(name, width, height, pixels) }.getOrDefault(false)
                            runOnUiThread { say(if (saved) tr("Saved to Pictures/Cappuccino") else tr("Couldn't export this PNG"), long = true) }
                        }
                    }
                }
            }
        }
    }

    private fun variantsPanel(): View = column().apply {
        addView(label(tr("Color variants"), 16f))
        val cell = (dp(PANEL_WIDTH) - dp(36)) / 2
        val width = ArtworkStore.THUMBNAIL_WIDTH / 2
        val height = max(1, width * document.height / document.width)
        val tiles = COLOR_VARIANTS.map { turn ->
            ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = rounded(SURFACE_RAISED, 8)
                clipToOutline = true
                contentDescription = tr("Color variants")
                setOnClickListener { applyColorVariant(turn) }
            }
        }
        gapped(
            GridLayout(context).apply {
                columnCount = 2
                tiles.forEach { tile ->
                    addView(
                        tile,
                        GridLayout.LayoutParams().apply {
                            this.width = cell
                            this.height = cell * 2 / 3
                            setMargins(0, 0, dp(4), dp(4))
                        },
                    )
                }
            },
        )
        gapped(label(tr("Tap one to recolor every layer. Make a variation first to keep this version."), 12f, MUTED_TEXT))
        canvas.snapshot { engine ->
            val buffer = ArtworkStore.pixelBuffer(width, height)
            NativeEngine.readComposite(engine, width, height, buffer)
            saver.execute {
                val raw = buffer.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
                val pixels = IntArray(raw.remaining()).also(raw::get)
                for (index in pixels.indices) {
                    val value = pixels[index]
                    pixels[index] = (0xFF shl 24) or ((value and 0xFF) shl 16) or (value and 0xFF00) or ((value shr 16) and 0xFF)
                }
                COLOR_VARIANTS.forEachIndexed { index, turn ->
                    val bitmap = Bitmap.createBitmap(shiftHue(pixels, turn), width, height, Bitmap.Config.ARGB_8888)
                    runOnUiThread { tiles[index].setImageBitmap(bitmap) }
                }
            }
        }
    }

    /** Turns the hue of every layer. One undo restores them all. */
    internal fun applyColorVariant(turn: Float) {
        closePanel()
        val ids = document.layers.filter { it.adjust == null }.map { it.id }
        val target = paintTarget()
        val values = floatArrayOf(turn, 1f, 0f, 0f, 0f, 0f)
        canvas.act { engine ->
            ids.forEachIndexed { index, id ->
                NativeEngine.setActiveLayer(engine, id)
                NativeEngine.setAdjustment(engine, true, values)
                NativeEngine.commitAdjustment(engine, index > 0)
            }
            NativeEngine.setActiveLayer(engine, target)
        }
        history.record(Edit.Stroke)
        markUnsaved()
    }

    internal fun makeVariation() {
        closePanel()
        val id = document.id
        save(withPreview = true) {
            val copy = store.makeVariation(id)
            runOnUiThread { openVariation(copy) }
        }
    }

    private fun openVariation(id: String) {
        closePanel()
        save {
            runOnUiThread {
                startActivity(Intent(this, MainActivity::class.java).putExtra(EXTRA_ARTWORK, id))
                finish()
            }
        }
    }

    private fun exportSheet() {
        val name = document.name
        val id = document.id
        say(tr("Making your design sheet"))
        save(withPreview = true) {
            val saved = runCatching {
                val family = store.variations(id)
                val images = family.mapNotNull { art ->
                    BitmapFactory.decodeFile(store.previewFile(art.id).path)?.let { art.name to it }
                }
                val sheet = contactSheet(name, images)
                images.forEach { it.second.recycle() }
                val pixels = ArtworkStore.pixelBuffer(sheet.width, sheet.height)
                sheet.copyPixelsToBuffer(pixels)
                store.exportPng(tr("%1 design sheet", name), sheet.width, sheet.height, pixels).also { sheet.recycle() }
            }.getOrDefault(false)
            runOnUiThread {
                val message = if (saved) tr("Saved to Pictures/Cappuccino") else tr("Couldn't export this PNG")
                say(message, long = true)
            }
        }
    }

    private fun exportFrames() {
        val name = document.name
        val width = document.width
        val height = document.height
        canvas.snapshot { engine ->
            val pixels = ArtworkStore.pixelBuffer(width, height)
            NativeEngine.readComposite(engine, width, height, pixels)
            saver.execute {
                val saved = runCatching {
                    val whole = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    pixels.rewind()
                    whole.copyPixelsFromBuffer(pixels)
                    val results = thumbnailFrames(width, height).mapIndexed { index, frame ->
                        val left = frame[0].toInt()
                        val top = frame[1].toInt()
                        val crop = Bitmap.createBitmap(whole, left, top, frame[2].toInt() - left, frame[3].toInt() - top)
                        val part = ArtworkStore.pixelBuffer(crop.width, crop.height)
                        crop.copyPixelsToBuffer(part)
                        store.exportPng("$name ${index + 1}", crop.width, crop.height, part).also { crop.recycle() }
                    }
                    whole.recycle()
                    results.all { it }
                }.getOrDefault(false)
                runOnUiThread {
                    val message = if (saved) tr("Saved to Pictures/Cappuccino") else tr("Couldn't export this PNG")
                    say(message, long = true)
                }
            }
        }
    }

    private fun setLanguage(language: Language) {
        if (language == I18n.language) return
        (application as CappuccinoApp).saveLanguage(language)
        save()
        startActivity(
            Intent(this, GalleryActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }

    /** Sends one layer at a time through the GL thread, so a tablet isn't short of memory. */
    private fun exportPsd() {
        val layers = document.layers.map { it.copy() }
        val groups = document.groups.map { it.copy() }
        val name = document.name
        val width = document.width
        val height = document.height
        say(tr("Exporting PSD"))
        canvas.snapshot { engine ->
            val parts = layers.map { layer ->
                val pixels = ArtworkStore.pixelBuffer(width, height)
                // Other apps don't have every adjustment, so each one goes out as the picture it makes.
                if (layer.adjust != null) {
                    NativeEngine.readAdjustedLayer(engine, layer.id, width, height, false, pixels)
                } else {
                    NativeEngine.readLayer(engine, layer.id, pixels)
                }
                if (layer.maskId != 0 && layer.maskEnabled) {
                    val mask = ArtworkStore.pixelBuffer(width, height)
                    NativeEngine.readLayer(engine, layer.maskId, mask)
                    applyMaskPixels(pixels, mask)
                }
                layer to pixels
            }
            val flat = ArtworkStore.pixelBuffer(width, height)
            NativeEngine.readComposite(engine, width, height, flat)
            saver.execute {
                val saved = runCatching {
                    val flatLayers = parts.map { (layer, pixels) ->
                        val bytes = ByteArray(pixels.capacity())
                        pixels.rewind()
                        pixels.get(bytes)
                        PsdLayer(layer.name, layer.opacity, layer.visible, layer.blend, layer.clip, bytes)
                    }
                    val psdLayers = withPsdGroups(
                        flatLayers,
                        { index -> groups.firstOrNull { it.id == parts[index].first.groupId } },
                        { group -> psdFolder(group.name, group.opacity, group.visible) },
                    )
                    val merged = ByteArray(flat.capacity())
                    flat.rewind()
                    flat.get(merged)
                    store.exportPsd(name, width, height, psdLayers, merged)
                }.getOrDefault(false)
                runOnUiThread {
                    val message = if (saved) tr("Saved to Download/Cappuccino") else tr("Couldn't export this PSD")
                    say(message, long = true)
                }
            }
        }
    }

    /** PSD layers carry their masks baked in, so they look the same in other apps. */
    private fun applyMaskPixels(pixels: java.nio.ByteBuffer, mask: java.nio.ByteBuffer) {
        for (index in 0 until pixels.capacity() step 4) {
            val hidden = mask.get(index + 3).toInt() and 0xFF
            if (hidden == 0) continue
            for (channel in 0 until 4) {
                val value = pixels.get(index + channel).toInt() and 0xFF
                pixels.put(index + channel, (value * (255 - hidden) / 255).toByte())
            }
        }
    }

    private fun exportPng() {
        val name = document.name
        val width = document.width
        val height = document.height
        canvas.snapshot { engine ->
            val pixels = ArtworkStore.pixelBuffer(width, height)
            NativeEngine.readComposite(engine, width, height, pixels)
            saver.execute {
                val saved = runCatching { store.exportPng(name, width, height, pixels) }.getOrDefault(false)
                runOnUiThread {
                    val message = if (saved) tr("Saved to Pictures/Cappuccino") else tr("Couldn't export this PNG")
                    say(message, long = true)
                    if (saved) celebrateFinish()
                }
            }
        }
    }

    /** Reads the flattened artwork into a bitmap off the GL thread, then hands it to [use]. */
    private fun withComposite(use: (Bitmap) -> Boolean, message: String, failed: String) {
        val width = document.width
        val height = document.height
        canvas.snapshot { engine ->
            val pixels = ArtworkStore.pixelBuffer(width, height)
            NativeEngine.readComposite(engine, width, height, pixels)
            saver.execute {
                val saved = runCatching {
                    val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    pixels.rewind()
                    image.copyPixelsFromBuffer(pixels)
                    use(image).also { image.recycle() }
                }.getOrDefault(false)
                runOnUiThread {
                    say(if (saved) message else failed, long = true)
                    if (saved) celebrateFinish()
                }
            }
        }
    }

    /** Checks a book cover for print problems first, and asks before exporting one that has any. */
    private fun exportPrintPdf() {
        val print = document.print ?: return writePrintPdf()
        val width = PREFLIGHT_WIDTH
        val height = max(1, width * document.height / document.width)
        val texts = document.layers.filter { it.visible && it.text != null }.map { it.id to it.name }
        val findWidth = TEXT_FIND_WIDTH
        val findHeight = max(1, findWidth * document.height / document.width)
        val scale = document.width / findWidth.toFloat()
        say(tr("Checking your cover for print"))
        canvas.snapshot { engine ->
            val composite = ArtworkStore.pixelBuffer(width, height)
            NativeEngine.readComposite(engine, width, height, composite)
            val boxes = texts.mapNotNull { (id, name) ->
                val small = ArtworkStore.pixelBuffer(findWidth, findHeight)
                NativeEngine.readLayerThumbnail(engine, id, findWidth, findHeight, small)
                inkBounds(small, findWidth, findHeight)?.let { box ->
                    PlacedBox(name, box[0] * scale, box[1] * scale, box[2] * scale, box[3] * scale)
                }
            }
            saver.execute {
                composite.rewind()
                val raw = composite.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
                val pixels = IntArray(raw.remaining()).also(raw::get)
                for (index in pixels.indices) {
                    val value = pixels[index]
                    pixels[index] = (value and 0xFF000000.toInt()) or
                        ((value and 0xFF) shl 16) or (value and 0xFF00) or ((value shr 16) and 0xFF)
                }
                val issues = preflight(print, pixels, width, height, boxes)
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    if (issues.isEmpty()) writePrintPdf() else showPreflight(issues)
                }
            }
        }
    }

    /** The edges of what's drawn in a small copy of a layer: left, top, right, bottom, or null if it's empty. */
    private fun inkBounds(pixels: java.nio.ByteBuffer, width: Int, height: Int): FloatArray? {
        pixels.rewind()
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (pixels.get((y * width + x) * 4 + 3).toInt() and 0xFF <= 8) continue
                left = min(left, x)
                right = max(right, x + 1)
                top = min(top, y)
                bottom = max(bottom, y + 1)
            }
        }
        return if (right < 0) null else floatArrayOf(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
    }

    private fun showPreflight(issues: List<String>) {
        val dialog = android.app.Dialog(this)
        val body = column().apply {
            background = rounded(SURFACE, 20)
            setPadding(dp(20), dp(18), dp(20), dp(18))
            addView(label(tr("Before you print"), 18f))
            issues.forEach { gapped(label("• $it", 14f)) }
            gapped(
                LinearLayout(context).apply {
                    gravity = Gravity.END
                    addView(smallChip(tr("Fix first")) { dialog.dismiss() })
                    addView(
                        smallChip(tr("Export anyway"), true) {
                            dialog.dismiss()
                            writePrintPdf()
                        },
                        LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) },
                    )
                },
            )
        }
        dialog.setContentView(body)
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setLayout(min(dp(480), resources.displayMetrics.widthPixels - dp(32)), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()
    }

    /** One page at the cover's exact print size, bleed included, or the canvas at 300 dpi. */
    private fun writePrintPdf() {
        val name = document.name
        val print = document.print
        val widthInches = print?.let { it.trimmedWidth + it.bleed * 2 } ?: (document.width / PRINT_DPI.toFloat())
        val heightInches = print?.let { it.trimHeight + it.bleed * 2 } ?: (document.height / PRINT_DPI.toFloat())
        say(tr("Making your PDF"))
        withComposite(
            { image -> store.exportPdf(name, image, widthInches, heightInches) },
            tr("Saved to Download/Cappuccino"), tr("Couldn't export this PDF"),
        )
    }

    /** The front panel alone, trimmed, as shops and ebooks show it. */
    private fun exportFrontCover() {
        val print = document.print ?: return
        val name = document.name
        val front = print.front()
        withComposite(
            { image ->
                val left = front[0].coerceIn(0, image.width - 1)
                val top = front[1].coerceIn(0, image.height - 1)
                val crop = Bitmap.createBitmap(image, left, top, min(front[2], image.width) - left, min(front[3], image.height) - top)
                store.exportJpeg(tr("%1 front cover", name), crop).also { crop.recycle() }
            },
            tr("Saved to Pictures/Cappuccino"), tr("Couldn't export this image"),
        )
    }

    /** After an export, the companion looks back at how far the piece came. */
    private fun celebrateFinish() {
        val now = latestSnapshot ?: return
        saver.execute {
            val first = store.firstSnapshot(document.id) ?: return@execute
            val note = finishNote(first, now)
            handler.postDelayed({
                if (!isDestroyed) {
                    companion.cheer()
                    say(note, long = true)
                }
            }, FINISH_NOTE_DELAY_MS)
        }
    }

    private fun referencesPanel(): View = column().apply {
        val notes = store.referenceNotes(document.projectId)
        val blocks = referenceBlocks(notes)
        if (referenceFilter.isNotEmpty() && referenceFilter != STARRED_FILTER && referenceFilter !in blocks) referenceFilter = ""
        val all = store.references(document.projectId)
        val inside = referenceFilter.isNotEmpty()
        addView(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                if (inside) {
                    addView(
                        smallChip("‹") {
                            referenceFilter = ""
                            pickingReferences = false
                            pickedReferences.clear()
                            rerender("references", ::referencesPanel)
                        },
                        LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) },
                    )
                }
                val title = if (referenceFilter == STARRED_FILTER) "★" else if (inside) tr(referenceFilter) else tr("References")
                addView(label(title, 16f), LinearLayout.LayoutParams(0, -2, 1f))
                if (all.isNotEmpty()) {
                    addView(
                        smallChip(tr("Select"), pickingReferences) {
                            pickingReferences = !pickingReferences
                            pickedReferences.clear()
                            rerender("references", ::referencesPanel)
                        },
                    )
                }
                addView(
                    iconButton(R.drawable.ic_add, tr("Add references")) {
                        startActivityForResult(
                            Intent(Intent.ACTION_OPEN_DOCUMENT)
                                .addCategory(Intent.CATEGORY_OPENABLE)
                                .setType("image/*")
                                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true),
                            PICK_REFERENCES,
                        )
                    },
                )
            },
        )
        if (all.isEmpty()) {
            gapped(label(tr("Add images, or share them here from another app."), 12f, MUTED_TEXT))
            return@apply
        }
        val names = if (inside) {
            filterReferences(all.map { it.name }, notes, referenceFilter).toSet()
        } else {
            all.filter { notes[it.name]?.board.isNullOrEmpty() }.map { it.name }.toSet()
        }
        val files = all.filter { it.name in names }
        if (!inside) {
            val full = blocks.filter { block -> all.any { notes[it.name]?.board == block } }
            if (full.isNotEmpty()) gapped(blockGrid(full, all, notes))
            val quiet = buildList {
                if (all.any { notes[it.name]?.starred == true }) add(STARRED_FILTER)
                addAll(blocks - full.toSet())
            }
            gapped(
                wrapRow(
                    quiet.map { block ->
                        smallChip(if (block == STARRED_FILTER) "★" else tr(block)) {
                            referenceFilter = block
                            rerender("references", ::referencesPanel)
                        }
                    },
                ),
            )
            if (files.isNotEmpty()) gapped(label(tr("Not sorted"), 12f, MUTED_TEXT))
        }
        if (pickingReferences) gapped(wrapRow(referencePickActions(files)))
        if (referenceFilter in blocks) boardControls(referenceFilter)
        if (files.isNotEmpty()) gapped(referenceGrid(files, notes))
    }

    /** Each block with a peek at its first images. */
    private fun blockGrid(blocks: List<String>, all: List<File>, notes: Map<String, ReferenceNote>) = GridLayout(this).apply {
        columnCount = 2
        val width = (dp(PANEL_WIDTH) - dp(28) - dp(8)) / 2
        val peek = (width - dp(16) - dp(4)) / 3
        blocks.forEach { block ->
            val inside = all.filter { notes[it.name]?.board == block }
            addView(
                column().apply {
                    background = rounded(SURFACE_RAISED, 12)
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    contentDescription = tr(block)
                    setOnClickListener {
                        referenceFilter = block
                        rerender("references", ::referencesPanel)
                    }
                    addView(
                        LinearLayout(context).apply {
                            inside.take(3).forEach { file ->
                                addView(
                                    ImageView(context).apply {
                                        scaleType = ImageView.ScaleType.CENTER_CROP
                                        background = rounded(SURFACE, 6)
                                        clipToOutline = true
                                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                        thumbnails.show(file, peek, this)
                                    },
                                    LinearLayout.LayoutParams(peek, peek).apply { marginEnd = dp(2) },
                                )
                            }
                        },
                        LinearLayout.LayoutParams(-1, peek),
                    )
                    addView(
                        label("${tr(block)} · ${inside.size}", 12f).apply {
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        },
                        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) },
                    )
                },
                GridLayout.LayoutParams().apply {
                    this.width = width
                    setMargins(0, 0, dp(4), dp(4))
                },
            )
        }
    }

    private fun referenceGrid(files: List<File>, notes: Map<String, ReferenceNote>) = GridLayout(this).apply {
        columnCount = 3
        val cell = (dp(PANEL_WIDTH) - dp(28) - dp(8)) / 3
        files.forEach { file ->
            val open = references.containsKey(file.name)
            addView(
                FrameLayout(context).apply {
                    val marked = if (pickingReferences) file.name in pickedReferences else open
                    background = rounded(if (marked) ACCENT else SURFACE, 10)
                    setPadding(dp(3), dp(3), dp(3), dp(3))
                    addView(
                        ImageView(context).apply {
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            background = rounded(SURFACE_RAISED, 8)
                            clipToOutline = true
                            thumbnails.show(file, cell, this)
                            contentDescription = if (open) tr("Close reference") else tr("Open reference")
                            setOnClickListener {
                                if (pickingReferences) {
                                    if (!pickedReferences.remove(file.name)) pickedReferences.add(file.name)
                                } else {
                                    toggleReference(file)
                                }
                                rerender("references", ::referencesPanel)
                            }
                            setOnLongClickListener {
                                manageReference(file)
                                true
                            }
                        },
                    )
                    val block = notes[file.name]?.board.orEmpty()
                    if (block.isNotEmpty()) {
                        addView(
                            label(tr(block), 9f).apply {
                                background = rounded(SURFACE, 6)
                                setPadding(dp(5), dp(1), dp(5), dp(1))
                                maxLines = 1
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            },
                            FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply {
                                setMargins(dp(3), 0, dp(3), dp(3))
                            },
                        )
                    }
                    if (notes[file.name]?.starred == true) {
                        addView(
                            label("★", 13f).apply { setShadowLayer(4f, 0f, 1f, Color.BLACK) },
                            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
                                setMargins(0, dp(2), dp(5), 0)
                            },
                        )
                    }
                },
                GridLayout.LayoutParams().apply {
                    width = cell
                    height = cell
                    setMargins(0, 0, dp(4), dp(4))
                },
            )
        }
    }

    /** What the companion uses this board for, and whether this artwork follows it. */
    private fun LinearLayout.boardControls(board: String) {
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

    private fun referencePickActions(all: List<File>): List<View> {
        val picked = all.filter { it.name in pickedReferences }
        val project = document.projectId
        fun finish() {
            pickingReferences = false
            pickedReferences.clear()
            rerender("references", ::referencesPanel)
        }
        val actions = arrayListOf<View>(
            smallChip(tr("All")) {
                pickedReferences.addAll(all.map { it.name })
                rerender("references", ::referencesPanel)
            },
        )
        if (picked.isEmpty()) return actions
        actions += smallChip("★") {
            picked.forEach { file -> store.updateReferenceNote(project, file.name) { it.copy(starred = true) } }
            finish()
        }
        actions += smallChip(tr("Block")) { chooseBoard(store, project, picked) { finish() } }
        actions += smallChip(tr("Move")) {
            chooseSketchbook(store, project, picked) {
                picked.forEach { references.remove(it.name)?.dismiss() }
                rememberReferences()
                finish()
            }
        }
        actions += smallChip(tr("Delete")) {
            confirmSheet(tr("Delete %1 references?", picked.size), tr("They're removed from this project and every artwork using them.")) {
                picked.forEach { file ->
                    references.remove(file.name)?.dismiss()
                    store.deleteReference(project, file)
                }
                rememberReferences()
                finish()
            }
        }
        return actions
    }

    private fun manageReference(file: File) {
        val refresh = { rerender("references", ::referencesPanel) }
        referenceOptions(
            store, document.projectId, file,
            changed = refresh,
            moved = {
                references.remove(file.name)?.dismiss()
                rememberReferences()
                refresh()
            },
            delete = { confirmDeleteReference(file) },
        )
    }

    private fun confirmDeleteReference(file: File) = confirmSheet(
        tr("Delete this reference?"),
        tr("It's removed from this project and every artwork using it."),
    ) {
        references.remove(file.name)?.dismiss()
        store.deleteReference(document.projectId, file)
        rememberReferences()
        rerender("references", ::referencesPanel)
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
        if (requestCode != PICK_REFERENCES || resultCode != RESULT_OK || data == null) return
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

    private fun decodeReference(file: File, targetSize: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= targetSize) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun toggleReference(file: File) {
        references[file.name]?.let {
            onReferenceClosed(it)
            return
        }
        val bitmap = decodeReference(file, REFERENCE_SIZE)
        if (bitmap == null) {
            say(tr("Couldn't open this image"))
            return
        }
        val width = fitReferenceWidth(bitmap.width, bitmap.height, canvas.width, canvas.height)
        val offset = dp(32) * references.size
        openReference(ReferenceState(file.name, dp(90) + offset, dp(90) + offset, width), bitmap)
        rememberReferences()
    }

    private fun openReference(state: ReferenceState, bitmap: Bitmap) {
        val window = ReferenceWindow(this, canvas, state, bitmap, this)
        window.show()
        references[state.file] = window
    }

    private fun restoreReferences() {
        if (isDestroyed) return
        val folder = store.references(document.projectId).associateBy { it.name }
        document.references.forEach { state ->
            val bitmap = folder[state.file]?.let { decodeReference(it, REFERENCE_SIZE) }
            if (bitmap != null) openReference(state.copy(), bitmap)
        }
    }

    private fun rememberReferences() {
        document.references = references.values.map { it.state.copy() }
        markUnsaved()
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
        }
    }

    private fun rebuildChrome() {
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
        sizeRingWindow?.dismiss()
        focusTab?.dismiss()
        printWindow?.dismiss()
        figureWindow?.dismiss()
        modelWindow?.dismiss()
        poseWindow?.dismiss()
        modelRenderer.shutdownNow()
        noteWindow?.dismiss()
        liquifyControls?.dismiss()
        liquifyRingWindow?.dismiss()
        references.values.forEach { it.dismiss() }
        chrome.forEach { it.dismiss() }
        companionWindow?.dismiss()
        canvas.release()
        thumbnails.close()
        journalWriter.shutdown()
        // A save still running hands its picture to the analyzer, so that stops after the saves.
        saver.execute { analyzer.shutdown() }
        stickerWorker.shutdown()
        saver.shutdown()
        super.onDestroy()
    }

    companion object {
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
