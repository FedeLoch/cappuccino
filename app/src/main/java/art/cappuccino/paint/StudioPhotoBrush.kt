package art.cappuccino.paint

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// A brush from a photo: its surface, tip, and colors. web/studio/photobrush.js is the same on the web.

/** The photo's square as the engine takes it, as kPhotoSize in photo.h. */
private const val PHOTO_SIZE = 640
private const val COLORS_SIZE = 120
// Photos are kept this big while you pick a part.
private const val MOST_PIXELS = 1600
private const val VIEW_HEIGHT_DP = 168
private const val STROKE_HEIGHT_DP = 72
// Of the photo's shorter side.
private const val SMALLEST_PART = 0.2f
private const val SMALLEST_PHOTO_GRAIN = 0.25f
private const val BIGGEST_PHOTO_GRAIN = 2f
private const val STAMP_STYLE = 2
private const val TAKEN_PHOTO = "takenPhoto"

/** What a texture turns into. */
private class PhotoStyle(
    val title: String, val minScale: Float, val spacing: Float, val flow: Float, val pressureFlow: Float, val angleJitter: Float,
    val depth: Float, val rough: Float, val size: Float, val sizeJitter: Float = 0f, val scatter: Float = 0f, val shadeJitter: Float = 0f,
    val followStroke: Boolean = false,
)

private val PHOTO_STYLES = listOf(
    PhotoStyle("Paint", 0.45f, 0.05f, 0.9f, 0.3f, 0.25f, 1f, 0.3f, 80f),
    PhotoStyle("Dry", 0.7f, 0.05f, 0.7f, 0.4f, 0.1f, 1f, 0.6f, 110f, followStroke = true),
    PhotoStyle("Stamp", 0.6f, 0.45f, 0.95f, 0.2f, 1f, 0f, 0f, 150f, sizeJitter = 0.45f, scatter = 0.35f, shadeJitter = 0.05f),
)

/** The brush while you make it: which part of the photo it takes, and what came out of it. */
internal class PhotoBrush(val photo: Bitmap) {
    var x = 0.5f
    var y = 0.5f
    var part = 0.7f
    var style = 0
    var dark = false
    var scale = 0.6f
    var name = ""
    var keepColors = true
    var tint: Int? = null
    var paper = ByteArray(0)
    var tip = ByteArray(0)
    var colors = emptyList<Int>()
    /** Whether the picked part changed since the texture was made, and whether one is being made. */
    var stale = true
    var making = false
    /** Shows a texture once it's made, in the panel that's open by then. */
    var onMade = {}

    /** The square you picked, in the photo's pixels, kept inside it. */
    fun square(): RectF {
        val side = min(photo.width, photo.height) * part
        val left = (x * photo.width - side / 2).coerceIn(0f, photo.width - side)
        val top = (y * photo.height - side / 2).coerceIn(0f, photo.height - side)
        return RectF(left, top, left + side, top + side)
    }

    fun moveTo(newX: Float, newY: Float) {
        x = newX
        y = newY
        // The square stops at the edges, so what's kept is where it really is.
        val square = square()
        x = square.centerX() / photo.width
        y = square.centerY() / photo.height
    }

    /** The pixels of [square], [size] across. */
    private fun pixels(square: RectF, size: Int): IntArray {
        val from = Rect(square.left.toInt(), square.top.toInt(), max(square.left.toInt() + 1, square.right.toInt()), max(square.top.toInt() + 1, square.bottom.toInt()))
        val cut = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        Canvas(cut).drawBitmap(photo, from, Rect(0, 0, size, size), Paint(Paint.FILTER_BITMAP_FLAG))
        return IntArray(size * size).also {
            cut.getPixels(it, 0, size, 0, 0, size, size)
            cut.recycle()
        }
    }

    /** The surface, the tip, and the colors of the part you picked. Slow enough to keep off the main thread. */
    fun texture(square: RectF, dark: Boolean, style: Int): Texture {
        val paper = NativeEngine.photoPaper(pixels(square, PHOTO_SIZE), dark)!!
        return Texture(paper, NativeEngine.photoTip(paper, style == STAMP_STYLE)!!, extractPalette(pixels(square, COLORS_SIZE)), style)
    }

    fun use(made: Texture) {
        paper = made.paper
        // You may have picked another style meanwhile.
        tip = if (made.style == style) made.tip else NativeEngine.photoTip(paper, style == STAMP_STYLE)!!
        if (made.colors != colors) tint = null
        colors = made.colors
    }

    class Texture(val paper: ByteArray, val tip: ByteArray, val colors: List<Int>, val style: Int)
}

/** Where the photo comes from: the camera, or the ones you have. */
internal fun MainActivity.openPhotoSource() {
    closePanel()
    showPanel(
        "photoSource",
        column().apply {
            addView(label(tr("Brush from a photo"), 16f))
            gapped(actionRow(R.drawable.ic_camera, tr("Take a photo"), tr("Bark, a wall, fabric: any texture near you")) { takeBrushPhoto() })
            gapped(
                actionRow(R.drawable.ic_references, tr("Pick a photo")) {
                    startActivityForResult(
                        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), PICK_BRUSH_PHOTO,
                    )
                },
            )
        },
    )
}

/**
 * The camera app takes the photo, so this app needs no permission for it. It writes into an entry
 * made here, which goes away once the brush has the texture.
 */
private fun MainActivity.takeBrushPhoto() {
    val entry = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "cappuccino-texture-${System.currentTimeMillis()}.jpg")
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
    }
    val uri = runCatching { contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, entry) }.getOrNull()
    if (uri == null) {
        say(tr("Couldn't open the camera"))
        return
    }
    // The app can be closed while the camera is up, so the place is kept outside of it.
    preferences.edit().putString(TAKEN_PHOTO, uri.toString()).apply()
    try {
        startActivityForResult(
            Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION),
            TAKE_BRUSH_PHOTO,
        )
    } catch (_: ActivityNotFoundException) {
        discardTakenPhoto()
        say(tr("Couldn't open the camera"))
    }
}

internal fun MainActivity.takenPhoto(): Uri? = preferences.getString(TAKEN_PHOTO, null)?.let(Uri::parse)

/** Removes the photo taken for a brush. Only ever the entry [takeBrushPhoto] made. */
internal fun MainActivity.discardTakenPhoto() {
    val uri = takenPhoto() ?: return
    preferences.edit().remove(TAKEN_PHOTO).apply()
    runCatching { contentResolver.delete(uri, null, null) }
}

/** Opens the photo at [uri]. One just [taken] is removed once it's read. */
internal fun MainActivity.openPhotoBrush(uri: Uri, taken: Boolean = false) {
    thread {
        val photo = runCatching {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
                val scale = MOST_PIXELS / max(info.size.width, info.size.height).toFloat()
                if (scale < 1f) decoder.setTargetSize(max(1, (info.size.width * scale).roundToInt()), max(1, (info.size.height * scale).roundToInt()))
                // The pixels are read back, which a hardware bitmap doesn't allow.
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }.getOrNull()
        val made = photo?.let { PhotoBrush(it) }
        made?.let { it.use(it.texture(it.square(), it.dark, it.style)) }
        runOnUiThread {
            if (taken) discardTakenPhoto()
            if (isDestroyed) return@runOnUiThread
            if (made == null) {
                say(tr("Couldn't read this image"))
                return@runOnUiThread
            }
            made.stale = false
            photoBrush = made
            closePanel()
            showPanel("photoBrush", photoBrushPanel())
        }
    }
}

internal fun MainActivity.photoBrushPanel(): View = column().apply {
    val made = photoBrush ?: return@apply
    val stroke = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_XY
        contentDescription = tr("Brush preview")
    }
    val swatches = LinearLayout(context)

    fun showStroke() = stroke.setImageBitmap(strokeBitmap(made, dp(PANEL_WIDTH - 28), dp(STROKE_HEIGHT_DP)))
    fun showColors() {
        swatches.removeAllViews()
        made.colors.forEachIndexed { index, color ->
            swatches.addView(
                View(context).apply {
                    background = rounded(color, 8).apply { if (color == made.tint) setStroke(dp(2), TEXT_COLOR) }
                    contentDescription = tr("Color swatch")
                    setOnClickListener {
                        made.tint = if (color == made.tint) null else color
                        showColors()
                        showStroke()
                    }
                },
                LinearLayout.LayoutParams(0, dp(28), 1f).apply { if (index > 0) marginStart = dp(6) },
            )
        }
    }
    // One texture at a time, and the last place you picked always gets its turn.
    fun remake() {
        made.stale = true
        if (made.making) return
        made.making = true
        made.stale = false
        val square = made.square()
        val dark = made.dark
        val style = made.style
        thread {
            val texture = made.texture(square, dark, style)
            runOnUiThread {
                made.making = false
                if (photoBrush !== made) return@runOnUiThread
                made.use(texture)
                made.onMade()
                if (made.stale) remake()
            }
        }
    }

    addView(label(tr("Brush from a photo"), 16f))
    val view = PhotoPart(context, made) { remake() }
    val fit = min(dp(PANEL_WIDTH - 28) / made.photo.width.toFloat(), dp(VIEW_HEIGHT_DP) / made.photo.height.toFloat())
    addView(
        view,
        LinearLayout.LayoutParams((made.photo.width * fit).roundToInt(), (made.photo.height * fit).roundToInt()).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(8)
        },
    )
    gapped(label(tr("Drag the square over the texture you like."), 12f, MUTED_TEXT))
    addView(stroke, LinearLayout.LayoutParams(-1, dp(STROKE_HEIGHT_DP)))
    gapped(
        segmented(PHOTO_STYLES.map { tr(it.title) }, made.style) {
            made.style = it
            NativeEngine.photoTip(made.paper, it == STAMP_STYLE)?.let { tip -> made.tip = tip }
            rerender("photoBrush", ::photoBrushPanel)
        },
    )
    sideBySide(
        this,
        toolSlider(tr("Area"), ((made.part - SMALLEST_PART) / (1f - SMALLEST_PART) * 100).roundToInt()) {
            made.part = SMALLEST_PART + (1f - SMALLEST_PART) * it / 100f
            view.invalidate()
            remake()
        },
        toolSlider(tr("Grain size"), ((made.scale - SMALLEST_PHOTO_GRAIN) / (BIGGEST_PHOTO_GRAIN - SMALLEST_PHOTO_GRAIN) * 100).roundToInt()) {
            made.scale = SMALLEST_PHOTO_GRAIN + (BIGGEST_PHOTO_GRAIN - SMALLEST_PHOTO_GRAIN) * it / 100f
            showStroke()
        },
    )
    gapped(
        segmented(listOf(tr("Light parts paint"), tr("Dark parts paint")), if (made.dark) 1 else 0) {
            made.dark = it == 1
            made.stale = true
            rerender("photoBrush", ::photoBrushPanel)
        },
    )
    gapped(swatches)
    gapped(
        EditText(context).apply {
            setText(made.name)
            hint = tr("Brush name")
            textSize = 14f
            setTextColor(TEXT_COLOR)
            setHintTextColor(MUTED_TEXT)
            isSingleLine = true
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(text: Editable?) {
                    made.name = text?.toString().orEmpty()
                }
            })
        },
    )
    gapped(
        LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(
                smallChip(tr("Keep its colors"), made.keepColors) {
                    made.keepColors = !made.keepColors
                    rerender("photoBrush", ::photoBrushPanel)
                },
            )
            addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
            addView(smallChip(tr("Save"), main = true) { savePhotoBrush() })
        },
    )
    made.onMade = {
        showColors()
        showStroke()
    }
    made.onMade()
    if (made.stale) remake()
}

/** The stroke the brush paints, in the color you tapped or your own. */
private fun MainActivity.strokeBitmap(made: PhotoBrush, width: Int, height: Int): Bitmap {
    val style = PHOTO_STYLES[made.style]
    val size = height * if (made.style == STAMP_STYLE) 0.5f else 0.56f
    val alphas = NativeEngine.strokePicture(
        made.tip, made.paper, size, style.minScale, style.spacing, style.flow, style.scatter, style.sizeJitter, style.angleJitter,
        style.depth, made.scale * size / style.size, width, height,
    )
    val color = made.tint ?: if (Color.luminance(canvas.brushColor) < 0.08f) TEXT_COLOR else canvas.brushColor
    val pixels = IntArray(width * height) { (alphas[it].toInt() and 0xFF shl 24) or (color and 0xFFFFFF) }
    return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
}

/** The name, or the name with the first number that's free. */
private fun MainActivity.freeBrushName(name: String): String {
    val taken = customBrushes.map { it.label }.toSet()
    return if (name !in taken) name else generateSequence(2) { it + 1 }.map { "$name $it" }.first { it !in taken }
}

internal fun MainActivity.savePhotoBrush() {
    val made = photoBrush ?: return
    photoBrush = null
    // The square moved a moment ago and its texture isn't in yet.
    if (made.stale || made.making) made.use(made.texture(made.square(), made.dark, made.style))
    val style = PHOTO_STYLES[made.style]
    val brush = BrushKind(
        UUID.randomUUID().toString(), made.name.trim().ifEmpty { freeBrushName(tr("Photo brush")) },
        style.minScale, style.spacing, style.flow, style.pressureFlow, hardness = 1f, grain = 0f, defaultSize = style.size,
        tip = made.tip, custom = true,
        scatter = style.scatter, sizeJitter = style.sizeJitter, angleJitter = style.angleJitter, shadeJitter = style.shadeJitter,
        followStroke = style.followStroke,
        surface = BrushSurface(paper = OWN_PAPER, depth = style.depth, scale = made.scale, rough = style.rough),
        ownPaper = made.paper,
    )
    store.saveBrush(brush)
    customBrushes.add(brush)
    if (made.keepColors && made.colors.isNotEmpty()) store.addPalette(brush.label, made.colors)
    brushTab = tr("Mine")
    brushPage = 0
    closePanel()
    made.tint?.let(::setColor)
    selectTool(brush)
    say(tr("Added %1 to Mine", brush.label))
}

/** The photo with the part you picked lit. Drag to move it. */
private class PhotoPart(context: Context, private val made: PhotoBrush, private val moved: () -> Unit) : View(context) {
    private val shade = Paint().apply { color = Color.argb(140, 20, 20, 18) }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(2).toFloat()
        color = TEXT_COLOR
    }
    private val image = Paint(Paint.FILTER_BITMAP_FLAG)
    private val outside = Path()

    init {
        contentDescription = tr("Part of the photo to use")
        clipToOutline = true
        background = context.rounded(SURFACE_RAISED, 10)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawBitmap(made.photo, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), image)
        val fit = width / made.photo.width.toFloat()
        val square = made.square().let { RectF(it.left * fit, it.top * fit, it.right * fit, it.bottom * fit) }
        outside.rewind()
        outside.fillType = Path.FillType.EVEN_ODD
        outside.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        outside.addRect(square, Path.Direction.CW)
        canvas.drawPath(outside, shade)
        square.inset(line.strokeWidth / 2, line.strokeWidth / 2)
        canvas.drawRect(square, line)
    }

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_DOWN && event.actionMasked != MotionEvent.ACTION_MOVE) return true
        // The panel would take the drag as a scroll.
        parent.requestDisallowInterceptTouchEvent(true)
        made.moveTo(event.x / width, event.y / height)
        invalidate()
        moved()
        return true
    }
}
