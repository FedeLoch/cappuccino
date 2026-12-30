package art.cappuccino.paint

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import java.io.File
import kotlin.math.max

// The reference library. Part of MainActivity, which holds the state.

private const val REFERENCE_SIZE = 2048

internal fun MainActivity.referencesPanel(): View = column().apply {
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
                        PICK_STUDIO_REFERENCES,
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
internal fun MainActivity.blockGrid(blocks: List<String>, all: List<File>, notes: Map<String, ReferenceNote>) = GridLayout(this).apply {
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

internal fun MainActivity.referenceGrid(files: List<File>, notes: Map<String, ReferenceNote>) = GridLayout(this).apply {
    columnCount = 3
    val cell = (dp(PANEL_WIDTH) - dp(28) - dp(8)) / 3
    files.forEach { file ->
        val open = references.containsKey(file.name)
        addView(
            FrameLayout(context).apply {
                val marked = if (pickingReferences) file.name in pickedReferences else open
                background = rounded(if (marked) SELECTED else SURFACE, 10)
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

internal fun MainActivity.referencePickActions(all: List<File>): List<View> {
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

internal fun MainActivity.manageReference(file: File) {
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

internal fun MainActivity.confirmDeleteReference(file: File) = confirmSheet(
    tr("Delete this reference?"),
    tr("It's removed from this project and every artwork using it."),
) {
    references.remove(file.name)?.dismiss()
    store.deleteReference(document.projectId, file)
    rememberReferences()
    rerender("references", ::referencesPanel)
}

internal fun MainActivity.decodeReference(file: File, targetSize: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= targetSize) sample *= 2
    return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
}

internal fun MainActivity.toggleReference(file: File) {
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

internal fun MainActivity.openReference(state: ReferenceState, bitmap: Bitmap) {
    val window = ReferenceWindow(this, canvas, state, bitmap, this)
    window.show()
    references[state.file] = window
}

internal fun MainActivity.restoreReferences() {
    if (isDestroyed) return
    val folder = store.references(document.projectId).associateBy { it.name }
    document.references.forEach { state ->
        val bitmap = folder[state.file]?.let { decodeReference(it, REFERENCE_SIZE) }
        if (bitmap != null) openReference(state.copy(), bitmap)
    }
}

internal fun MainActivity.rememberReferences() {
    document.references = references.values.map { it.state.copy() }
    markUnsaved()
}
