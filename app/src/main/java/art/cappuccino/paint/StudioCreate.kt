package art.cappuccino.paint

import android.graphics.Color
import android.view.View
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout

// The artwork, create, and settings panels. Part of MainActivity, which holds the state.

internal fun MainActivity.askForName(title: String, current: String, done: (String) -> Unit) = askSheet(title, current, done)

/** The artwork itself: its name, variations, size, and history. */
internal fun MainActivity.artworkPanel(): View = column().apply {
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
                                    background = rounded(if (art.id == document.id) SELECTED else SURFACE_RAISED, 8)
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
        actionRow(R.drawable.ic_duplicate, tr("Milestones"), tr("Save this moment, compare, or go back")) {
            closePanel()
            showPanel("versions", versionsPanel())
        },
    )
    val left = document.corrections.count { !it.done }
    gapped(
        actionRow(
            R.drawable.ic_check_layers, tr("Corrections"),
            if (left > 0) tr("%1 left to fix", left) else tr("Mark what to fix, then tick it off"),
        ) { openCorrections() },
    )
}

internal fun MainActivity.createPanel(): View = column().apply {
    addView(label(tr("Create"), 16f))
    gapped(
        actionRow(R.drawable.ic_text, tr("Add text"), tr("Titles, labels, and speech balloons")) {
            closePanel()
            askForText()
        },
    )
    gapped(
        actionRow(R.drawable.ic_storyboard, tr("Comic page"), tr("Panels that keep your drawing inside them")) {
            closePanel()
            showPanel("comic", comicPanel())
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

internal fun MainActivity.comicPanel(): View = column().apply {
    addView(label(tr("Comic page"), 16f))
    gapped(label(tr("Pick a page, then draw on any layer below it."), 12f, MUTED_TEXT))
    gapped(
        tileGrid(
            COMIC_PAGES.mapIndexed { index, page ->
                ImageView(context).apply {
                    setImageBitmap(comicPagePicture(context, page, document.width, document.height))
                    adjustViewBounds = true
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    background = rounded(SURFACE_RAISED, 10)
                    contentDescription = tr("Page %1", index + 1)
                    pressable()
                    setOnClickListener { addComicPage(index) }
                }
            },
        ),
    )
}

/** Lays the panels over everything, and leaves you on the layer you were drawing on. */
internal fun MainActivity.addComicPage(index: Int) {
    if (layerSlots >= maxLayers) {
        say(tr("This canvas can hold %1 layers", maxLayers), long = true)
        return
    }
    closePanel()
    val image = drawComicPage(COMIC_PAGES[index], document.width, document.height)
    val pixels = ArtworkStore.pixelBuffer(document.width, document.height)
    image.copyPixelsToBuffer(pixels)
    image.recycle()
    pixels.rewind()
    val id = document.nextLayerId++
    engineLayers.add(id)
    canvas.act { engine ->
        NativeEngine.createLayer(engine, id)
        NativeEngine.writeLayer(engine, id, pixels)
        NativeEngine.markLayerDirty(engine, id)
    }
    editLayers { document.layers.add(LayerInfo(id, tr("Panels"))) }
    refreshLayers()
    requestLayerThumbnails()
}

internal fun MainActivity.settingsPanel(): View = column().apply {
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

internal class TextDraft(val editing: LayerInfo?, var text: String, var style: TextStyle, var size: Float, val color: Int)
