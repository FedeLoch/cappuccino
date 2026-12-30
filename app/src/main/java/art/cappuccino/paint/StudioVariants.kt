package art.cappuccino.paint

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.view.View
import android.widget.GridLayout
import android.widget.ImageView
import java.nio.ByteOrder
import kotlin.math.max

// Color variants, variations, and thumbnail frames. Part of MainActivity, which holds the state.

internal fun MainActivity.variantsPanel(): View = column().apply {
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
internal fun MainActivity.applyColorVariant(turn: Float) {
    closePanel()
    val ids = document.layers.filter { it.adjust == null && !it.sketch }.map { it.id }
    if (ids.isEmpty()) {
        onAdjustment()
        return
    }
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

internal fun MainActivity.makeVariation() {
    closePanel()
    val id = document.id
    save(withPreview = true) {
        val copy = store.makeVariation(id)
        runOnUiThread { openVariation(copy) }
    }
}

internal fun MainActivity.openVariation(id: String) {
    closePanel()
    save {
        runOnUiThread {
            startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_ARTWORK, id))
            finish()
        }
    }
}

internal fun MainActivity.exportSheet() {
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

/** Shows each thumbnail frame as it's drawn, to pick the one worth a canvas of its own. */
internal fun MainActivity.chooseFrame() {
    closePanel()
    val width = document.width
    val height = document.height
    canvas.snapshot { engine ->
        val pixels = ArtworkStore.pixelBuffer(width, height)
        NativeEngine.readComposite(engine, width, height, pixels)
        saver.execute {
            val crops = runCatching {
                val whole = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                pixels.rewind()
                whole.copyPixelsFromBuffer(pixels)
                thumbnailFrames(width, height).map { frame ->
                    val left = frame[0].toInt()
                    val top = frame[1].toInt()
                    frame to Bitmap.createBitmap(whole, left, top, frame[2].toInt() - left, frame[3].toInt() - top)
                }.also { whole.recycle() }
            }.getOrNull()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (crops == null) say(tr("There isn't enough memory for that")) else showPanel("frames", framesPanel(crops))
            }
        }
    }
}

internal fun MainActivity.framesPanel(crops: List<Pair<FloatArray, Bitmap>>): View = column().apply {
    addView(label(tr("Enlarge a frame"), 16f))
    gapped(label(tr("Opens on its own canvas, faint, with a clean layer over it. This sheet stays as it is."), 12f, MUTED_TEXT))
    // In rows as on the sheet, so each one is where you drew it.
    val cell = (dp(PANEL_WIDTH) - dp(28)) / FRAME_COLUMNS - dp(4)
    gapped(
        GridLayout(context).apply {
            columnCount = FRAME_COLUMNS
            crops.forEachIndexed { index, (frame, crop) ->
                addView(
                    ImageView(context).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        background = rounded(Color.WHITE, 8)
                        clipToOutline = true
                        contentDescription = tr("Frame %1", index + 1)
                        setImageBitmap(crop)
                        setOnClickListener { enlargeFrame(index) }
                    },
                    GridLayout.LayoutParams().apply {
                        this.width = cell
                        this.height = (cell * (frame[3] - frame[1]) / (frame[2] - frame[0])).toInt()
                        setMargins(0, 0, dp(4), dp(4))
                    },
                )
            }
        },
    )
}

internal fun MainActivity.enlargeFrame(index: Int) {
    closePanel()
    say(tr("Making the new canvas"))
    val sheet = document
    val frame = thumbnailFrames(sheet.width, sheet.height)[index]
    val (width, height) = enlargedFrame(frame, sheet.width, sheet.height)
    canvas.snapshot { engine ->
        val pixels = ArtworkStore.pixelBuffer(sheet.width, sheet.height)
        NativeEngine.readComposite(engine, sheet.width, sheet.height, pixels)
        saver.execute {
            val made = runCatching {
                val whole = Bitmap.createBitmap(sheet.width, sheet.height, Bitmap.Config.ARGB_8888)
                pixels.rewind()
                whole.copyPixelsFromBuffer(pixels)
                val area = android.graphics.Rect(frame[0].toInt(), frame[1].toInt(), frame[2].toInt(), frame[3].toInt())
                fun drawn(wide: Int, tall: Int): java.nio.ByteBuffer {
                    val picture = Bitmap.createBitmap(wide, tall, Bitmap.Config.ARGB_8888)
                    android.graphics.Canvas(picture).drawBitmap(
                        whole, area, android.graphics.Rect(0, 0, wide, tall), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG),
                    )
                    return ArtworkStore.pixelBuffer(wide, tall).also {
                        picture.copyPixelsToBuffer(it)
                        picture.recycle()
                    }
                }
                val thumbnail = drawn(ArtworkStore.THUMBNAIL_WIDTH, ArtworkStore.thumbnailHeight(width, height))
                store.startOverSketch(sheet, "${sheet.name} · ${index + 1}", width, height, drawn(width, height), thumbnail)
                    .also { whole.recycle() }
            }.getOrNull()
            runOnUiThread {
                if (made == null) say(tr("Couldn't make a canvas that size. Try a smaller one.")) else openVariation(made)
            }
        }
    }
}

internal fun MainActivity.exportFrames() {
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
