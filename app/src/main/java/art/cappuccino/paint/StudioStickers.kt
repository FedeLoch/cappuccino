package art.cappuccino.paint

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.view.View
import android.widget.ImageView
import kotlin.math.max
import kotlin.math.roundToInt

// Stickers. Part of MainActivity, which holds the state.

private const val STICKER_SIDE = 1024
private const val STICKER_PREVIEW = 300
private const val STICKER_PREVIEW_STEP = 4
private const val MAX_BORDER = 0.05f
private const val SHADOW_ALPHA = 90

internal fun MainActivity.stickerLayers() = document.layers.filter { it.visible && !it.sticker && document.groups.none { group -> group.id == it.groupId && !group.visible } }

internal data class StickerLayer(val id: Int, val opacity: Float, val adjusts: Boolean)

/** Lays an adjustment's picture over the art drawn so far, only where there's art. */
internal fun MainActivity.recolorSticker(painter: android.graphics.Canvas, engine: Long, id: Int, opacity: Float, width: Int, height: Int) {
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
internal fun MainActivity.openStickerPanel() {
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

internal fun MainActivity.stickerRadius() = (stickerBorder * MAX_BORDER * STICKER_SIDE).coerceAtLeast(1f)

/** The border, with its shadow behind it, ready to draw at any size. */
internal fun MainActivity.paintSticker(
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

internal fun MainActivity.refreshStickerPreview() {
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

internal fun MainActivity.stickerPanel(): View = column().apply {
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
                smallChip(tr("Add sticker layer"), main = true) { makeSticker(export = false) },
                smallChip(tr("Save as PNG")) { makeSticker(export = true) },
            ),
        ),
    )
    refreshStickerPreview()
}

/** Puts the drawing and its border together on one new top layer, replacing an older sticker. */
internal fun MainActivity.makeSticker(export: Boolean) {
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
