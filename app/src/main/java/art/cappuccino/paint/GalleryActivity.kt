package art.cappuccino.paint

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val ALL = "all"
private const val DAY_MS = 24 * 60 * 60 * 1000L
private const val DOCK_WORDS_DP = 560
private const val PICK_REFERENCES = 42
private const val TOUR_SEEN = "tourSeen"
private const val CREATE_BACKUP = 43
private const val OPEN_BACKUP = 44
private const val OPEN_PSD = 45
private const val WALL_TIP = "wallTip"
private const val PAGE_MARGIN = 24
private const val HELD_SIZE = 130
private const val SHELF_EDGE = 48 // How near the end of the shelf a held artwork makes it scroll.
private const val EMPTY_HEIGHT = 340
private const val BOOK_ROUND = 14
private const val SMALL_BOOK_ROUND = 18
private const val COVER_COLUMNS = 3
private const val COVER_ROW_WIDTH = 640
private const val COVER_SIZE = 88

/**
 * Home: the companion, a shelf with your sketchbooks, a wall with their artworks, and a bar to start
 * something new. An open sketchbook shows its reference library too.
 */
class GalleryActivity : Activity() {
    private lateinit var store: ArtworkStore
    private lateinit var root: LinearLayout
    private lateinit var page: FrameLayout
    private lateinit var scroll: ScrollView
    private lateinit var shelf: HorizontalScrollView
    private lateinit var smallShelf: HorizontalScrollView
    private lateinit var dock: LinearLayout
    private var fillWall: (() -> Unit)? = null
    private val hung = ArrayList<HungArt>()
    private val books = ArrayList<BookSpot>()
    private var held: HeldArt? = null
    private val background = Executors.newSingleThreadExecutor()
    private val thumbnails = ReferenceThumbnails()
    private var referenceFilter = ""
    private var selected = ALL
    private var showingReferences = false
    private var searchText = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = ArtworkStore(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(PAGE_MARGIN), dp(18), dp(PAGE_MARGIN), dp(96))
            clipToPadding = false
        }
        scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(root)
            setOnScrollChangeListener { _, _, _, _, _ ->
                showSmallShelf()
                fillTiles()
            }
        }
        smallShelf = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(PAGE_CREAM)
            visibility = View.INVISIBLE
        }
        dock = LinearLayout(this)
        page = FrameLayout(this).apply {
            setBackgroundColor(PAGE_CREAM)
            addView(scroll)
            addView(smallShelf, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
            addView(dock, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(18) })
        }
        setContentView(page)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        render()
    }

    override fun onResume() {
        super.onResume()
        render()
        if (PendingSaves.busy) {
            // The artwork just left is still saving, so its new thumbnail comes a moment later.
            background.execute {
                PendingSaves.await()
                runOnUiThread { if (!isDestroyed) render() }
            }
        }
        val preferences = getSharedPreferences("studio", MODE_PRIVATE)
        if (!preferences.getBoolean(TOUR_SEEN, false) && store.artworks().isEmpty()) {
            preferences.edit().putBoolean(TOUR_SEEN, true).apply()
            tourSheet(CompanionLook.COFFEE_DROP) {}
        }
    }

    private fun quietChip(content: String, selected: Boolean = false, onClick: () -> Unit) =
        creamChip(content, selected, onClick)

    private fun wordmark(content: String, size: Float) = label(content, size, ESPRESSO).apply {
        typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
    }

    private fun render() {
        endHold()
        root.removeAllViews()
        books.clear()
        fillWall = null
        hung.clear()
        val projects = store.projects()
        val artworks = store.artworks()
        if (selected != ALL && selected.isNotEmpty() && projects.none { it.id == selected }) selected = ALL
        val references = selected != ALL && showingReferences
        root.addView(header(search = artworks.isNotEmpty() && !references))
        addShelves(projects, artworks)
        if (selected != ALL) root.addView(bookTabs(projects), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        if (references) renderReferences() else renderWall(artworks)
        fillDock()
        root.post {
            showSmallShelf()
            fillTiles()
        }
    }

    private fun header(search: Boolean) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(
            homeCompanion().apply {
                contentDescription = tr("Change your companion")
                pressable()
                // A tap brings the next one.
                setOnClickListener {
                    val preferences = getSharedPreferences("studio", MODE_PRIVATE)
                    look = nextLook(look, cameWithFlatWhite || preferences.getBoolean(OWNED_KEY, false))
                    preferences.edit().putString("mascot", look.name).apply()
                    cheer()
                    announceForAccessibility(tr(look.label))
                }
            },
            LinearLayout.LayoutParams(dp(48), dp(48)),
        )
        val name = wordmark("Cappuccino", 28f).apply { maxLines = 1 }
        addView(name, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
        if (search) {
            val field = EditText(context)
            fieldStyle(field, tr("Search"))
            field.background = rounded(OAT, 22)
            field.setPadding(dp(18), dp(10), dp(18), dp(10))
            field.setText(searchText)
            // A phone has no room for both the field and the name.
            fun show(open: Boolean) {
                field.visibility = if (open) View.VISIBLE else View.GONE
                name.visibility = if (open && resources.configuration.screenWidthDp < DOCK_WORDS_DP) View.GONE else View.VISIBLE
                (field.layoutParams as LinearLayout.LayoutParams).apply {
                    width = if (name.visibility == View.GONE) 0 else dp(240)
                    weight = if (name.visibility == View.GONE) 1f else 0f
                }
            }
            field.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(text: android.text.Editable?) {
                    searchText = text.toString()
                    fillWall?.invoke()
                }
            })
            addView(field, LinearLayout.LayoutParams(dp(240), dp(44)).apply { marginStart = dp(10) })
            show(searchText.isNotEmpty())
            addView(
                roundButton(R.drawable.ic_search, tr("Search")) {
                    val opening = field.visibility != View.VISIBLE
                    show(opening)
                    val keyboard = getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    if (opening) {
                        field.requestFocus()
                        keyboard.showSoftInput(field, 0)
                    } else {
                        keyboard.hideSoftInputFromWindow(field.windowToken, 0)
                        field.setText("")
                    }
                },
                LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(10) },
            )
        }
        addView(
            label("···", 15f, ESPRESSO).apply {
                gravity = Gravity.CENTER
                background = rounded(OAT, 22)
                contentDescription = tr("More")
                pressable()
                setOnClickListener { moreOptions() }
            },
            LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(10) },
        )
    }

    private fun roundButton(icon: Int, name: String, onClick: () -> Unit) = ImageView(this).apply {
        setImageResource(icon)
        setColorFilter(ESPRESSO)
        background = rounded(OAT, 22)
        setPadding(dp(12), dp(12), dp(12), dp(12))
        contentDescription = name
        pressable()
        setOnClickListener { onClick() }
    }

    // --- The shelf -----------------------------------------------------------------------------

    /** A sketchbook on either shelf, where a held artwork can land. */
    private class BookSpot(val view: View, val cover: View?, val id: String, val name: String, val small: Boolean)

    /** Every sketchbook by its cover, and a thin shelf with only names for when that one is out of sight. */
    private fun addShelves(projects: List<Project>, artworks: List<ArtworkInfo>) {
        val keptScroll = if (::shelf.isInitialized) shelf.scrollX else 0
        val covers = LinearLayout(this).apply { setPadding(dp(16), 0, dp(16), 0) }
        val names = LinearLayout(this).apply { setPadding(dp(20), dp(8), dp(20), dp(8)) }
        fun add(id: String, name: String, project: Project?, inside: List<ArtworkInfo>) {
            val (color, dark) = project?.let { SKETCHBOOK_COLORS[it.color % SKETCHBOOK_COLORS.size] } ?: (OAT to COCOA)
            val front = inside.firstOrNull { it.id == project?.cover } ?: inside.firstOrNull()
            val spine = if (project != null && front != null) color else dark
            val picture = if (id == ALL) pile(inside) else bookCover(front, color, spine)
            val count = if (inside.size == 1) tr("1 artwork") else tr("%1 artworks", inside.size)
            val book = bookRow(picture, name, count).also { bookAction(it, id, name, project, small = false) }
            covers.addView(book, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(4) })
            val small = smallBook(name, if (id == ALL) null else if (project == null) COCOA else color).also { bookAction(it, id, name, project, small = true) }
            names.addView(small, LinearLayout.LayoutParams(-2, dp(36)).apply { marginEnd = dp(4) })
            if (id != ALL) {
                books += BookSpot(book, picture, id, name, small = false)
                books += BookSpot(small, null, id, name, small = true)
            }
        }
        add(ALL, tr("All"), null, artworks)
        projects.forEach { project -> add(project.id, project.name, project, artworks.filter { it.projectId == project.id }) }
        val loose = artworks.filter { it.projectId.isEmpty() }
        if (projects.isNotEmpty() || loose.isNotEmpty()) add("", tr("Unsorted"), null, loose)
        covers.addView(newSketchbook(named = projects.isEmpty()))
        shelf = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(covers)
            post { scrollTo(keptScroll, 0) }
        }
        root.addView(
            shelf,
            LinearLayout.LayoutParams(-1, -2).apply { setMargins(-dp(PAGE_MARGIN), dp(12), -dp(PAGE_MARGIN), 0) },
        )
        smallShelf.removeAllViews()
        smallShelf.addView(names)
    }

    private fun bookAction(view: View, id: String, name: String, project: Project?, small: Boolean) = view.apply {
        if (id == selected) background = rounded(OAT, if (small) SMALL_BOOK_ROUND else BOOK_ROUND)
        isSelected = id == selected
        contentDescription = tr("Open %1", name)
        pressable()
        setOnClickListener { select(id) }
        project?.let {
            setOnLongClickListener {
                projectOptions(project)
                true
            }
        }
    }

    private fun bookRow(picture: View, name: String, count: String) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8), dp(8), dp(14), dp(8))
        addView(picture, LinearLayout.LayoutParams(dp(54), dp(72)))
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(label(name, 15f, ESPRESSO).apply { oneLine(); maxWidth = dp(180) })
                addView(label(count, 12f, COCOA).apply { oneLine() })
            },
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12) },
        )
    }

    private fun android.widget.TextView.oneLine() {
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }

    private fun smallBook(name: String, color: Int?) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), 0, dp(14), 0)
        color?.let {
            addView(View(context).apply { background = bookShape(it, 2, 4) }, LinearLayout.LayoutParams(dp(10), dp(14)).apply { marginEnd = dp(8) })
        }
        addView(label(name, 14f, ESPRESSO).apply { oneLine() })
    }

    /** Nearly square at the spine and round at the pages. */
    private fun bookShape(color: Int, spine: Int, pages: Int) = GradientDrawable().apply {
        setColor(color)
        val a = dp(spine).toFloat()
        val b = dp(pages).toFloat()
        cornerRadii = floatArrayOf(a, a, b, b, b, b, a, a)
    }

    private fun bookCover(front: ArtworkInfo?, color: Int, spine: Int) = FrameLayout(this).apply {
        background = bookShape(color, 3, 7)
        outlineProvider = object : android.view.ViewOutlineProvider() {
            // An outline needs one radius to clip, so this one is between the spine's and the pages'.
            override fun getOutline(view: View, outline: android.graphics.Outline) = outline.setRoundRect(0, 0, view.width, view.height, dp(5).toFloat())
        }
        clipToOutline = true
        front?.let { addView(picture(it, dp(108)), FrameLayout.LayoutParams(-1, -1)) }
        addView(View(context).apply { setBackgroundColor(spine) }, FrameLayout.LayoutParams(dp(7), -1))
    }

    /** The two latest artworks, one over the other. */
    private fun pile(artworks: List<ArtworkInfo>) = FrameLayout(this).apply {
        clipChildren = false
        listOf(artworks.getOrNull(1), artworks.getOrNull(0)).forEachIndexed { index, art ->
            addView(
                FrameLayout(context).apply {
                    background = rounded(PAGE_CREAM, 5)
                    setPadding(dp(2), dp(2), dp(2), dp(2))
                    rotation = index * 7f
                    addView(
                        FrameLayout(context).apply {
                            background = rounded(Color.WHITE, 4)
                            clipToOutline = true
                            art?.let { addView(picture(it, dp(92)), FrameLayout.LayoutParams(-1, -1)) }
                        },
                        FrameLayout.LayoutParams(-1, -1),
                    )
                },
                FrameLayout.LayoutParams(dp(46), dp(60)).apply { setMargins(dp(2 + index * 5), dp(6), 0, 0) },
            )
        }
    }

    private fun picture(art: ArtworkInfo, size: Int) = ImageView(this).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        showArt(art, size, this)
    }

    private fun showArt(art: ArtworkInfo, size: Int, view: ImageView) =
        thumbnails.show(if (size > ArtworkStore.THUMBNAIL_WIDTH) store.previewFile(art.id) else store.thumbnail(art.id), size, view)

    private fun newSketchbook(named: Boolean) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8), dp(8), dp(14), dp(8))
        contentDescription = tr("New sketchbook")
        addView(
            ImageView(context).apply {
                setImageResource(R.drawable.ic_add)
                setColorFilter(COCOA)
                setPadding(dp(17), dp(26), dp(17), dp(26))
                background = GradientDrawable().apply {
                    cornerRadius = dp(5).toFloat()
                    setStroke(dp(1), COCOA, dp(4).toFloat(), dp(3).toFloat())
                }
            },
            LinearLayout.LayoutParams(dp(54), dp(72)),
        )
        if (named) addView(label(tr("New sketchbook"), 15f, ESPRESSO), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12) })
        pressable()
        setOnClickListener {
            newSketchbookSheet(store.projects().size % SKETCHBOOK_COLORS.size) { name, color ->
                select(store.createProject(name, color).id)
            }
        }
    }

    private var smallShown = false

    private fun showSmallShelf() {
        if (!::shelf.isInitialized) return
        val show = shelf.height > 0 && shelf.bottom - scroll.scrollY < smallShelf.height
        if (show == smallShown) return
        smallShown = show
        smallShelf.animate().cancel()
        if (show) {
            smallShelf.visibility = View.VISIBLE
            smallShelf.translationY = -smallShelf.height.toFloat()
            smallShelf.animate().translationY(0f).setDuration(180)
        } else {
            smallShelf.animate().translationY(-smallShelf.height.toFloat()).setDuration(180).withEndAction { smallShelf.visibility = View.INVISIBLE }
        }
    }

    private fun bookTabs(projects: List<Project>) = LinearLayout(this).apply {
        // The accent is for the main action, so what's chosen here is dark.
        fun tab(name: String, on: Boolean, onClick: () -> Unit) = quietChip(name, onClick = onClick).apply {
            if (on) {
                background = rounded(ESPRESSO, 20)
                setTextColor(PAGE_CREAM)
            }
        }
        addView(tab(tr("Artworks"), !showingReferences) { showReferences(false) })
        addView(
            tab(tr("References"), showingReferences) { showReferences(true) },
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) },
        )
        addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        projects.firstOrNull { it.id == selected }?.let { project -> addView(quietChip(tr("Edit")) { projectOptions(project) }) }
    }

    // --- The wall ------------------------------------------------------------------------------

    private fun renderWall(artworks: List<ArtworkInfo>) {
        val inside = artworks.filter { selected == ALL || it.projectId == selected }
        if (inside.isEmpty()) {
            root.addView(firstCard(artworks.isNotEmpty()), LinearLayout.LayoutParams(-1, dp(EMPTY_HEIGHT)).apply { topMargin = dp(14) })
            return
        }
        val density = resources.displayMetrics.density
        val width = resources.displayMetrics.widthPixels / density - 2 * PAGE_MARGIN
        val wall = FrameLayout(this).apply { clipChildren = false }
        fun place(tile: WallTile) = FrameLayout.LayoutParams((tile.width * density).roundToInt(), (tile.height * density).roundToInt()).apply {
            leftMargin = (tile.x * density).roundToInt()
            topMargin = (tile.y * density).roundToInt()
        }
        fillWall = {
            wall.removeAllViews()
            hung.clear()
            val shown = findArtworks(inside, searchText)
            val layout = wallLayout(shown.map { it.width.toFloat() / it.height }, width)
            shown.forEachIndexed { index, art ->
                val spot = place(layout.tiles[index])
                wall.addView(tile(art, index == 0 && searchText.isBlank(), max(spot.width, spot.height)), spot)
            }
            if (searchText.isBlank()) layout.spare?.let { wall.addView(blankCard(), place(it)) }
            wall.post { fillTiles() }
        }
        fillWall?.invoke()
        root.addView(wall, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        // Said once, since nothing on the wall shows it.
        val preferences = getSharedPreferences("studio", MODE_PRIVATE)
        if (!preferences.getBoolean(WALL_TIP, false)) {
            preferences.edit().putBoolean(WALL_TIP, true).apply()
            say(tr("Hold an artwork to drop it on a sketchbook, or to see more."), long = true)
        }
    }

    /** An artwork's picture on the wall, which is only in memory while it's near what you see. */
    private class HungArt(val tile: View, val picture: ImageView, val art: ArtworkInfo, val size: Int) {
        var shown = false
    }

    private fun fillTiles() {
        val wall = hung.firstOrNull()?.tile?.parent as? View ?: return
        val top = scroll.scrollY - wall.top
        val screen = scroll.height
        hung.forEach {
            val place = it.tile.layoutParams as FrameLayout.LayoutParams
            val away = max(place.topMargin - (top + screen), top - (place.topMargin + place.height))
            if (!it.shown && away < screen) {
                it.shown = true
                showArt(it.art, it.size, it.picture)
            } else if (it.shown && away > screen * 2) {
                it.shown = false
                it.picture.tag = null
                it.picture.setImageDrawable(null)
            }
        }
    }

    /** One artwork. A tap opens it. Held, it lifts to drop on a sketchbook, or shows its options. */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun tile(art: ArtworkInfo, latest: Boolean, size: Int) = FrameLayout(this).apply {
        background = rounded(Color.WHITE, 14)
        clipToOutline = true
        contentDescription = if (latest) tr("Continue %1", art.name) else art.name
        val picture = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        addView(picture, FrameLayout.LayoutParams(-1, -1))
        hung += HungArt(this, picture, art, size)
        if (latest) {
            addView(
                LinearLayout(context).apply {
                    background = rounded(PAGE_CREAM, 18)
                    setPadding(dp(16), dp(8), dp(16), dp(8))
                    addView(label(tr("Continue"), 14f, ESPRESSO).apply { maxLines = 1 })
                    addView(
                        label(art.name, 14f, ESPRESSO).apply {
                            oneLine()
                            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        },
                        LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) },
                    )
                },
                FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(12), 0, dp(12), dp(12)) },
            )
        }
        pressable()
        setOnClickListener { openStudio(art.id) }
        var touch: MotionEvent? = null
        setOnTouchListener { view, event ->
            touch?.recycle()
            touch = if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) null else MotionEvent.obtain(event)
            if (held?.tile !== view) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> moveHeld(event)
                MotionEvent.ACTION_UP -> dropHeld()
                MotionEvent.ACTION_CANCEL -> endHold()
            }
            true
        }
        setOnLongClickListener { view ->
            // A screen reader holds without touching, so it goes straight to the options.
            touch?.let { hold(art, view, it) } ?: artworkOptions(art)
            true
        }
    }

    private inner class HeldArt(val art: ArtworkInfo, val tile: View, val picture: ImageView, val startX: Float, val startY: Float) {
        var x = startX
        var y = startY
        var moved = false
        var over: BookSpot? = null
    }

    private fun hold(art: ArtworkInfo, tile: View, touch: MotionEvent) {
        val scale = min(1f, dp(HELD_SIZE) / max(tile.width, tile.height).toFloat())
        val picture = picture(art, dp(HELD_SIZE)).apply {
            background = rounded(Color.WHITE, 10)
            clipToOutline = true
            elevation = dp(12).toFloat()
            rotation = -4f
        }
        page.addView(picture, FrameLayout.LayoutParams((tile.width * scale).roundToInt(), (tile.height * scale).roundToInt()))
        scroll.requestDisallowInterceptTouchEvent(true)
        tile.alpha = 0.35f
        held = HeldArt(art, tile, picture, touch.rawX, touch.rawY)
        moveHeld(touch)
        page.postOnAnimation(scrollShelf)
    }

    private fun moveHeld(event: MotionEvent) {
        val held = held ?: return
        held.x = event.rawX
        held.y = event.rawY
        if (hypot(held.x - held.startX, held.y - held.startY) > ViewConfiguration.get(this).scaledTouchSlop) held.moved = true
        val corner = IntArray(2).also(page::getLocationOnScreen)
        val size = held.picture.layoutParams
        held.picture.translationX = held.x - corner[0] - size.width / 2f
        held.picture.translationY = held.y - corner[1] - size.height / 2f
        val over = books.firstOrNull { it.small == smallShown && it.id != held.art.projectId && it.view.holds(held.x, held.y) }
        if (over === held.over) return
        held.over?.let { light(it, false) }
        over?.let { light(it, true) }
        held.over = over
        // Smaller over a sketchbook, so its name shows.
        val scale = if (over == null) 1f else 0.5f
        held.picture.animate().scaleX(scale).scaleY(scale).setDuration(140)
        if (over != null) held.tile.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
    }

    private fun View.holds(x: Float, y: Float): Boolean {
        val corner = IntArray(2).also(::getLocationOnScreen)
        return x >= corner[0] && x < corner[0] + width && y >= corner[1] && y < corner[1] + height
    }

    private fun light(spot: BookSpot, on: Boolean) {
        val round = if (spot.small) SMALL_BOOK_ROUND else BOOK_ROUND
        spot.view.background = when {
            on -> rounded(OAT, round).apply { setStroke(dp(2), ESPRESSO) }
            spot.id == selected -> rounded(OAT, round)
            else -> null
        }
        spot.cover?.animate()?.rotation(if (on) -4f else 0f)?.scaleX(if (on) 1.06f else 1f)?.scaleY(if (on) 1.06f else 1f)?.setDuration(140)
    }

    /** A held artwork near either end of the shelf brings the sketchbooks past it. */
    private val scrollShelf = object : Runnable {
        override fun run() {
            val held = held ?: return
            val row = if (smallShown) smallShelf else shelf
            if (row.holds(held.x, held.y)) {
                val left = IntArray(2).also(row::getLocationOnScreen)[0]
                if (held.x > left + row.width - dp(SHELF_EDGE)) row.scrollBy(dp(6), 0)
                else if (held.x < left + dp(SHELF_EDGE)) row.scrollBy(-dp(6), 0)
            }
            page.postOnAnimation(this)
        }
    }

    private fun dropHeld() {
        val held = held ?: return
        endHold()
        val over = held.over
        if (over != null) {
            store.moveArtwork(held.art.id, over.id)
            say(tr("Moved to %1", over.name))
            render()
        } else if (!held.moved) {
            artworkOptions(held.art)
        }
    }

    private fun endHold() {
        val held = held ?: return
        this.held = null
        held.over?.let { light(it, false) }
        held.tile.alpha = 1f
        held.tile.isPressed = false
        page.removeView(held.picture)
    }

    /** Takes the wall's place until there's something to hang. */
    private fun firstCard(others: Boolean) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        background = rounded(FOAM, 16)
        addView(homeCompanion(), LinearLayout.LayoutParams(dp(84), dp(84)))
        addView(
            wordmark(tr(if (others) "Start your first artwork here." else "Start your first artwork"), 22f),
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) },
        )
        addView(label(tr("A blank page, and good company."), 14f, COCOA), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4) })
        pressable()
        setOnClickListener { showNewArtwork() }
    }

    private fun blankCard() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        background = rounded(FOAM, 14)
        contentDescription = tr("New artwork")
        addView(ImageView(context).apply { setImageResource(R.drawable.ic_add); setColorFilter(COCOA) }, LinearLayout.LayoutParams(dp(24), dp(24)))
        addView(label(tr("A blank page, and good company."), 14f, COCOA), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })
        pressable()
        setOnClickListener { showNewArtwork() }
    }

    // --- Ways to start, always at hand ---------------------------------------------------------

    private fun fillDock() = with(dock) {
        removeAllViews()
        background = rounded(SURFACE, 31)
        setPadding(dp(7), dp(7), dp(7), dp(7))
        val words = resources.configuration.screenWidthDp >= DOCK_WORDS_DP
        fun item(icon: Int, name: String, main: Boolean = false, onClick: () -> Unit) {
            val shown = words || main
            val button = LinearLayout(context).apply {
                gravity = Gravity.CENTER
                if (main) background = rounded(ACCENT, 24)
                if (shown) setPadding(dp(16), 0, dp(if (main) 20 else 16), 0)
                contentDescription = name
                addView(ImageView(context).apply { setImageResource(icon) }, LinearLayout.LayoutParams(dp(20), dp(20)))
                if (shown) {
                    addView(
                        label(name, 15f, if (main) Color.WHITE else TEXT_COLOR).apply { maxLines = 1 },
                        LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(9) },
                    )
                }
                pressable()
                setOnClickListener { onClick() }
            }
            addView(button, LinearLayout.LayoutParams(if (shown) -2 else dp(48), dp(48)).apply { if (!main) marginStart = dp(4) })
        }
        item(R.drawable.ic_add, tr("New artwork"), main = true) { showNewArtwork() }
        item(R.drawable.ic_rename, tr("Warm up")) { offerWarmup() }
        item(R.drawable.ic_timer, tr("Poses")) {
            startActivity(MainActivity.posesIntent(this@GalleryActivity).putExtra(MainActivity.EXTRA_PROJECT, ""))
        }
        item(R.drawable.ic_dice, tr("Surprise me")) {
            startActivity(
                Intent(this@GalleryActivity, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_PROJECT, if (selected == ALL) "" else selected)
                    .putExtra(MainActivity.EXTRA_SURPRISE, true),
            )
        }
    }

    private fun savedLook() =
        CompanionLook.valueOf(getSharedPreferences("studio", MODE_PRIVATE).getString("mascot", null) ?: CompanionLook.COFFEE_DROP.name)

    // A Flat white from before it was sold stays in the round, so going past it doesn't lose it.
    private val cameWithFlatWhite by lazy { savedLook() == CompanionLook.FLAT_WHITE }

    private fun homeCompanion() = CompanionView(this).apply {
        look = savedLook()
        outline = COCOA
        contentDescription = tr("Your companion")
    }

    private fun offerWarmup() {
        val preferences = getSharedPreferences("studio", MODE_PRIVATE)
        val look = CompanionLook.valueOf(preferences.getString("mascot", null) ?: CompanionLook.COFFEE_DROP.name)
        val day = (System.currentTimeMillis() / DAY_MS).toInt()
        val practice = Practice(preferences)
        warmupPicker(look, practice, warmupFor(preferences.getString("warmupTopic", null), day, practice::mastered), null) { warmup, level ->
            startActivity(MainActivity.warmupIntent(this, warmup, level = level))
        }
    }

    internal fun showNewArtwork() {
        val project = if (selected == ALL) "" else selected
        NewArtworkSheet(this, store.projects(), project, ::openNew).show()
    }

    private fun openNew(width: Int, height: Int, name: String, project: String, print: PrintSetup?) {
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_PROJECT, project)
                .putExtra(MainActivity.EXTRA_NAME, name)
                .putExtra(MainActivity.EXTRA_WIDTH, width)
                .putExtra(MainActivity.EXTRA_HEIGHT, height)
                .putExtra(MainActivity.EXTRA_PRINT, print?.toJson()?.toString()),
        )
    }

    private fun pickPsd() {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),
            OPEN_PSD,
        )
    }

    private fun importPsd(uri: android.net.Uri) {
        val project = if (selected == ALL) "" else selected
        say(tr("Importing PSD"))
        background.execute {
            val failure = runCatching {
                val image = PsdReader.read(contentResolver.openInputStream(uri)!!.use { it.readBytes() })
                check(image.width <= MAX_CANVAS_SIDE && image.height <= MAX_CANVAS_SIDE) { "too large" }
                store.importPsd(image, tr("Imported PSD"), project)
            }.exceptionOrNull()
            runOnUiThread {
                if (failure != null) {
                    say(
                        if (failure is OutOfMemoryError) tr("This PSD is too big to open here.") else tr("Couldn't import this PSD. Use an 8-bit RGB file."),
                        long = true,
                    )
                }
                render()
            }
        }
    }

    private fun select(id: String) {
        selected = id
        showingReferences = false
        render()
        scroll.scrollTo(0, 0)
    }

    private fun showReferences(show: Boolean) {
        showingReferences = show
        render()
    }

    private fun spaced() = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) }

    private fun grid(cellWidth: Int) = GridLayout(this).apply {
        columnCount = gridColumns(cellWidth)
    }

    private fun gridWidth() = resources.displayMetrics.widthPixels - dp(48)

    private fun gridColumns(cellWidth: Int) = max(1, (gridWidth() + dp(12)) / (cellWidth + dp(12)))

    private fun openStudio(id: String?) {
        val project = if (selected == ALL) "" else selected
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_ARTWORK, id)
                .putExtra(MainActivity.EXTRA_PROJECT, project),
        )
    }

    internal fun artworkOptions(art: ArtworkInfo) {
        val projects = store.projects()
        artworkSheet(
            art,
            projects.firstOrNull { it.id == art.projectId }?.name ?: tr("Unsorted"),
            store.variations(art.id),
            thumbnails,
            store,
            open = ::openStudio,
            rename = {
                ask(tr("Rename artwork"), art.name) {
                    store.renameArtwork(art.id, it)
                    render()
                }
            },
            move = {
                val places = listOf("" to tr("Unsorted")) + projects.map { it.id to it.name }
                choiceSheet(
                    tr("Move to"),
                    places.map { (id, name) ->
                        SheetChoice(name) {
                            store.moveArtwork(art.id, id)
                            render()
                        }
                    },
                )
            },
            cover = if (art.projectId.isEmpty()) null else {
                {
                    store.chooseCover(art.projectId, art.id)
                    render()
                }
            },
            duplicate = {
                store.duplicateArtwork(art.id)
                render()
            },
            variation = {
                store.makeVariation(art.id)
                render()
            },
            delete = {
                confirm(tr("Delete %1?", art.name), tr("You can't undo this.")) {
                    store.deleteArtwork(art.id)
                    render()
                }
            },
        )
    }

    private fun projectOptions(project: Project) {
        choiceSheet(
            project.name,
            listOf(
                SheetChoice(tr("Rename"), R.drawable.ic_rename) {
                    ask(tr("Rename sketchbook"), project.name) {
                        store.renameProject(project.id, it)
                        render()
                    }
                },
                SheetChoice(tr("Change cover color"), R.drawable.ic_palette) { chooseCover(project) },
                SheetChoice(tr("Delete"), R.drawable.ic_trash, danger = true) {
                    confirm(
                        tr("Delete %1?", project.name),
                        tr("Its artworks move to Unsorted. Its references are deleted."),
                    ) {
                        store.deleteProject(project.id)
                        selected = ALL
                        render()
                    }
                },
            ),
        )
    }

    /** Shows every cover color as a small sketchbook, ready to tap. */
    internal fun chooseCover(project: Project) {
        lateinit var dialog: android.app.Dialog
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(20), dp(22), dp(20))
            addView(wordmark(tr("Change cover color"), 24f))
            addView(
                GridLayout(context).apply {
                    columnCount = if (resources.displayMetrics.widthPixels >= dp(COVER_ROW_WIDTH)) SKETCHBOOK_COLORS.size else COVER_COLUMNS
                    SKETCHBOOK_COLORS.forEachIndexed { index, (cover, spine) ->
                        addView(
                            FrameLayout(context).apply {
                                background = rounded(cover, 10).apply {
                                    if (index == project.color % SKETCHBOOK_COLORS.size) setStroke(dp(3), ESPRESSO)
                                }
                                contentDescription = tr("Cover color %1", index + 1)
                                addView(View(context).apply { background = rounded(spine, 5) }, FrameLayout.LayoutParams(dp(9), -1))
                                setOnClickListener {
                                    store.recolorProject(project.id, index)
                                    dialog.dismiss()
                                    render()
                                }
                            },
                            GridLayout.LayoutParams().apply {
                                width = dp(COVER_SIZE)
                                height = dp(COVER_SIZE * 4 / 5)
                                setMargins(0, 0, dp(8), dp(8))
                            },
                        )
                    }
                },
                LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(14) },
            )
        }
        dialog = sheet(content)
        dialog.show()
    }

    private fun renderReferences() {
        root.addView(
            quietChip(tr("Add references")) {
                startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("image/*")
                        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true),
                    PICK_REFERENCES,
                )
            },
            spaced(),
        )
        val all = store.references(selected)
        if (all.isEmpty()) {
            root.addView(label(tr("Collect the images that inspire this sketchbook."), 15f, COCOA), spaced())
            return
        }
        val notes = store.referenceNotes(selected)
        val boards = referenceBoards(notes)
        if (referenceFilter.isNotEmpty() && referenceFilter != STARRED_FILTER && referenceFilter !in boards) referenceFilter = ""
        root.addView(
            HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(
                    LinearLayout(context).apply {
                        val filters = listOf(tr("All") to "", "★" to STARRED_FILTER) + boards.map { tr(it) to it }
                        filters.forEach { (name, value) ->
                            addView(
                                quietChip(name, referenceFilter == value) {
                                    referenceFilter = value
                                    render()
                                },
                                LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) },
                            )
                        }
                    },
                )
            },
            spaced(),
        )
        val shown = filterReferences(all.map { it.name }, notes, referenceFilter).toSet()
        val cell = dp(180)
        val layout = grid(cell)
        all.filter { it.name in shown }.forEach { file ->
            layout.addView(referenceCell(file, cell, notes[file.name]?.starred == true, notes[file.name]?.board.orEmpty()))
        }
        root.addView(layout, spaced())
        root.addView(label(tr("Hold a reference to star, sort, move, or delete it."), 13f, COCOA), spaced())
    }

    private fun referenceCell(file: File, size: Int, starred: Boolean, block: String) = FrameLayout(this).apply {
        layoutParams = GridLayout.LayoutParams().apply {
            width = size
            height = size
            setMargins(0, 0, dp(12), dp(12))
        }
        addView(
            ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = rounded(OAT, 10)
                clipToOutline = true
                contentDescription = tr("Reference")
                thumbnails.show(file, size, this)
                setOnLongClickListener {
                    referenceOptions(
                        store, selected, file,
                        changed = { render() },
                        moved = { render() },
                        delete = {
                            confirm(tr("Delete this reference?"), tr("You can't undo this.")) {
                                store.deleteReference(selected, file)
                                render()
                            }
                        },
                    )
                    true
                }
            },
        )
        if (block.isNotEmpty()) {
            addView(
                label(tr(block), 11f, ESPRESSO).apply {
                    background = rounded(PAGE_CREAM, 7)
                    setPadding(dp(7), dp(2), dp(7), dp(2))
                },
                FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(6), 0, 0, dp(6)) },
            )
        }
        if (starred) {
            addView(
                label("★", 18f, Color.WHITE).apply { setShadowLayer(5f, 0f, 1f, Color.BLACK) },
                FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(4), dp(8), 0) },
            )
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        if (requestCode == OPEN_PSD) {
            data.data?.let(::importPsd)
            return
        }
        if (requestCode == CREATE_BACKUP || requestCode == OPEN_BACKUP) {
            data.data?.let { runBackup(it, requestCode == OPEN_BACKUP) }
            return
        }
        if (requestCode != PICK_REFERENCES) return
        val single = listOfNotNull(data.data)
        val multiple = data.clipData?.let { clip ->
            (0 until clip.itemCount).map { clip.getItemAt(it).uri }
        }.orEmpty()
        val project = selected
        background.execute {
            (multiple.ifEmpty { single }).forEach { uri -> runCatching { store.addReference(project, uri) } }
            runOnUiThread { render() }
        }
    }

    private fun moreOptions() {
        choiceSheet(
            tr("More"),
            listOf(
                SheetChoice(tr("Import PSD"), R.drawable.ic_gallery) { pickPsd() },
                SheetChoice(tr("Save a backup file"), R.drawable.ic_export) {
                    startActivityForResult(
                        Intent(Intent.ACTION_CREATE_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("application/zip")
                            .putExtra(Intent.EXTRA_TITLE, "Cappuccino backup.zip"),
                        CREATE_BACKUP,
                    )
                },
                SheetChoice(tr("Restore from a backup file"), R.drawable.ic_copy) {
                    startActivityForResult(
                        Intent(Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("application/zip"),
                        OPEN_BACKUP,
                    )
                },
                SheetChoice(tr("Language"), R.drawable.ic_rename) { chooseLanguage() },
            ),
        )
    }

    private fun chooseLanguage() {
        choiceSheet(
            tr("Language"),
            Language.entries.map { language ->
                SheetChoice(language.label) {
                    (application as CappuccinoApp).saveLanguage(language)
                    render()
                }
            },
        )
    }

    private fun runBackup(uri: android.net.Uri, restoring: Boolean) {
        say(if (restoring) tr("Restoring your work") else tr("Saving your backup"))
        background.execute {
            val done = runCatching {
                if (restoring) {
                    contentResolver.openInputStream(uri)!!.use(store::restore)
                } else {
                    contentResolver.openOutputStream(uri)!!.use(store::backup)
                }
            }.isSuccess
            runOnUiThread {
                val message = when {
                    done && restoring -> tr("Backup restored")
                    done -> tr("Backup saved")
                    restoring -> tr("Couldn't restore this backup")
                    else -> tr("Couldn't save your backup")
                }
                say(message, long = true)
                render()
            }
        }
    }

    private fun ask(title: String, current: String, done: (String) -> Unit) = askSheet(title, current, done)

    private fun confirm(title: String, message: String, action: () -> Unit) = confirmSheet(title, message, action)

    override fun onDestroy() {
        background.shutdown()
        thumbnails.close()
        super.onDestroy()
    }
}
