package art.cappuccino.paint

import android.app.UiAutomation
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.MotionEvent.PointerCoords
import android.view.MotionEvent.PointerProperties
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

private data class Pointer(val id: Int, val x: Float, val y: Float)

private const val WARMUP_SIZE_FOR_TEST = 2048f

@RunWith(AndroidJUnit4::class)
class CanvasInteractionTest {
    private val automation: UiAutomation =
        InstrumentationRegistry.getInstrumentation().uiAutomation
    private lateinit var scenario: ActivityScenario<MainActivity>
    private var width = 0f
    private var height = 0f

    @Before
    fun openApp() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity {
            width = it.window.decorView.width.toFloat()
            height = it.window.decorView.height.toFloat()
        }
        waitForPaper()
    }

    @After
    fun closeApp() = scenario.close()

    @Test
    fun everyStrokeReachesItsLastPoint() {
        val startY = height * 0.55f
        val endY = height * 0.45f
        repeat(5) { attempt ->
            val offset = attempt * 30f
            val endX = width * 0.8f
            stroke(width * 0.2f, startY + offset, endX, endY + offset)
            settle()
            assertTrue("stroke $attempt stopped early", hasInk(endX - 12f, endY + offset + 3f))
        }
    }

    @Test
    fun twoFingerTapUndoesAndThreeFingerTapRedoes() {
        val y = height * 0.5f
        stroke(width * 0.2f, y, width * 0.8f, y)
        settle()
        assertTrue("stroke was not drawn", hasInk(width / 2f, y))

        tap(2)
        settle()
        assertFalse("undo left ink behind", hasInk(width / 2f, y))

        tap(3)
        settle()
        assertTrue("redo did not restore ink", hasInk(width / 2f, y))
    }

    @Test
    fun quickTapsInARowAndHoldingKeepUndoing() {
        val rows = (0 until 5).map { height * (0.4f + it * 0.05f) }
        val x = width / 2f
        for (y in rows) {
            stroke(width * 0.2f, y, width * 0.8f, y)
            settle()
            assertTrue("stroke was not drawn", hasInk(x, y))
        }
        val a = Pointer(0, width * 0.3f, height * 0.2f)
        val b = Pointer(1, width * 0.5f, height * 0.2f)
        val c = Pointer(2, width * 0.4f, height * 0.25f)
        val d = Pointer(3, width * 0.6f, height * 0.25f)
        fun pointerAction(action: Int, index: Int) = action or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)

        // The second tap lands while a finger from the first is still resting.
        val down = SystemClock.uptimeMillis()
        inject(MotionEvent.ACTION_DOWN, down, 0, listOf(a), stylus = false)
        inject(pointerAction(MotionEvent.ACTION_POINTER_DOWN, 1), down, 5, listOf(a, b), stylus = false)
        inject(pointerAction(MotionEvent.ACTION_POINTER_UP, 1), down, 40, listOf(a, b), stylus = false)
        inject(pointerAction(MotionEvent.ACTION_POINTER_DOWN, 1), down, 60, listOf(a, c), stylus = false)
        inject(pointerAction(MotionEvent.ACTION_POINTER_DOWN, 2), down, 65, listOf(a, c, d), stylus = false)
        inject(pointerAction(MotionEvent.ACTION_POINTER_UP, 0), down, 90, listOf(a, c, d), stylus = false)
        inject(pointerAction(MotionEvent.ACTION_POINTER_UP, 1), down, 100, listOf(c, d), stylus = false)
        inject(MotionEvent.ACTION_UP, down, 100, listOf(c), stylus = false)
        settle()
        assertFalse("first quick tap did not undo", hasInk(x, rows[4]))
        assertFalse("second quick tap did not undo", hasInk(x, rows[3]))
        assertTrue("quick taps undid too much", hasInk(x, rows[2]))

        // Holding two fingers still keeps undoing.
        val hold = SystemClock.uptimeMillis()
        press(listOf(a, b), hold)
        SystemClock.sleep(900)
        release(listOf(a, b), hold)
        settle()
        assertFalse("holding did not keep undoing", hasInk(x, rows[1]))
    }

    @Test
    fun comicPanelsCoverTheGuttersAndBalloonsHoldTheirPlace() {
        var before = 0
        onStudio {
            before = it.activeLayer()!!.id
            it.addComicPage(2)
        }
        settle()
        onStudio {
            assertEquals("you stay on your layer", before, it.activeLayer()!!.id)
            assertEquals("the panels go on top", it.documentForTest.layers.last().id, it.documentForTest.nextLayerId - 1)
            it.addText("Hola", 0.05f, TextStyle(balloon = 1, tail = 2))
        }
        settle()
        onStudio {
            it.finishTransform(true)
            val balloon = it.activeLayer()!!
            assertEquals(1, balloon.textStyle.balloon)
            it.replaceText(balloon, "Chau", 0.05f, balloon.textStyle.copy(balloon = 3))
        }
        settle()
        onStudio {
            assertEquals("Chau", it.activeLayer()!!.text)
            assertEquals(3, it.activeLayer()!!.textStyle.balloon)
        }
    }

    @Test
    fun theFigureIsPosedByItsDots() {
        onStudio {
            it.openModel(0)
            it.modelPosing = true
            it.placeModel()
            it.openModel(0)
        }
        fun spot(joint: Int): FloatArray {
            var found: FloatArray? = null
            val until = SystemClock.uptimeMillis() + 5000
            while (found == null && SystemClock.uptimeMillis() < until) onStudio { found = it.jointSpotForTest(joint) }
            return requireNotNull(found) { "no dots" }
        }
        val hand = spot(5)
        val hips = spot(9)
        val shoulder = spot(3)
        val target = floatArrayOf(shoulder[0] + (hand[0] - shoulder[0]) * 0.5f + 60f, shoulder[1] + (hand[1] - shoulder[1]) * 0.5f)
        fun touch(action: Int, x: Float, y: Float) = onStudio { it.modelTouch(MotionEvent.obtain(0L, 0L, action, x, y, 0)) }
        touch(MotionEvent.ACTION_DOWN, hand[0], hand[1])
        touch(MotionEvent.ACTION_MOVE, (hand[0] + target[0]) / 2f, (hand[1] + target[1]) / 2f)
        touch(MotionEvent.ACTION_MOVE, target[0], target[1])
        touch(MotionEvent.ACTION_UP, target[0], target[1])
        settle()
        SystemClock.sleep(1500)
        fun away(a: FloatArray, b: FloatArray) = kotlin.math.hypot(a[0] - b[0], a[1] - b[1])
        assertTrue("the hand should follow: ${away(spot(5), target)}", away(spot(5), target) < 12f)
        assertTrue("the hips should stay put", away(spot(9), hips) < 4f)
        // Closing and opening it again keeps the pose.
        onStudio {
            it.placeModel()
            it.openModel(0)
        }
        SystemClock.sleep(1000)
        assertTrue("the pose was lost", away(spot(5), target) < 12f)
        onStudio { it.modelPosing = false }
    }

    @Test
    fun closingWhileASaveWaitsForTheEngineKeepsTheStroke() {
        var id = ""
        stroke(width * 0.2f, height * 0.5f, width * 0.8f, height * 0.5f)
        settle()
        onStudio {
            id = it.documentForTest.id
            // Longer than closing the surface waits for the engine.
            it.canvasForTest.snapshot { SystemClock.sleep(6000) }
            it.markUnsaved()
        }
        scenario.close()
        repeat(40) { if (PendingSaves.busy) SystemClock.sleep(250) }
        assertFalse("the save never finished", PendingSaves.busy)
        val files = InstrumentationRegistry.getInstrumentation().targetContext.filesDir
        val layer = org.json.JSONObject(java.io.File(files, "artworks/$id/manifest.json").readText()).getJSONArray("layers").getJSONObject(0)
        assertTrue("the stroke was not saved", layer.getJSONArray("tiles").length() > 0)
    }

    @Test
    fun theSizeBarMovesFromWhereItIsAndKeepsMarks() {
        var at = 0L
        fun touch(action: Int, down: Float, side: Float = 0f) = scenario.onActivity {
            val bar = it.sizeBar!!
            if (action == MotionEvent.ACTION_DOWN) at = SystemClock.uptimeMillis()
            val event = MotionEvent.obtain(at, SystemClock.uptimeMillis(), action, bar.width / 2f + side, down, 0)
            bar.dispatchTouchEvent(event)
            event.recycle()
        }
        fun value(): Int {
            var value = 0
            scenario.onActivity { value = it.sizeBar!!.value }
            return value
        }
        fun drag(from: Float, to: Float, side: Float = 0f): Int {
            val before = value()
            touch(MotionEvent.ACTION_DOWN, from)
            touch(MotionEvent.ACTION_MOVE, from + (to - from) / 2f, side)
            touch(MotionEvent.ACTION_MOVE, to, side)
            touch(MotionEvent.ACTION_UP, to, side)
            return value() - before
        }
        var tall = 0f
        onStudio {
            it.preferences.edit().remove("sizeMarks-${it.canvasForTest.brushKind.id}").commit()
            it.syncBrushSliders()
            tall = it.sizeBar!!.height.toFloat()
        }
        val start = value()
        touch(MotionEvent.ACTION_DOWN, tall * 0.1f)
        touch(MotionEvent.ACTION_UP, tall * 0.1f)
        assertEquals("a stray touch should change nothing", start, value())
        SystemClock.sleep(400)

        val up = drag(tall * 0.8f, tall * 0.4f)
        assertTrue("dragging up should make the brush bigger: $up", up > 100)
        scenario.onActivity {
            assertTrue("the card should show while the bar moves", it.brushCardWindow!!.isShowing)
            it.brushCard!!.mark.performClick()
            assertEquals(listOf(it.sizeBar!!.value), it.sizeBar!!.marks)
        }
        val marked = value()
        val coarse = drag(tall * 0.4f, tall * 0.7f)
        val fine = drag(tall * 0.7f, tall * 0.4f, side = tall)
        assertTrue("away from the bar it should move less: $coarse, $fine", fine > 0 && fine * 3 < -coarse)

        var spot = 0f
        scenario.onActivity { spot = it.sizeBar!!.spotOf(marked) }
        touch(MotionEvent.ACTION_DOWN, spot)
        touch(MotionEvent.ACTION_UP, spot)
        assertEquals("tapping the mark should go to it", marked, value())
        onStudio { it.rebuildChrome() }
        onStudio {
            assertEquals("the mark should stay with the brush", listOf(marked), it.sizeBar!!.marks)
            it.showBrushCard(true)
            it.brushCard!!.mark.performClick()
            assertEquals(emptyList<Int>(), it.sizeBar!!.marks)
        }
        var over = 0f to 0f
        scenario.onActivity { it.showBrushCard(true) }
        SystemClock.sleep(300)
        scenario.onActivity {
            val at = IntArray(2).also(it.brushCard!!::getLocationOnScreen)
            over = (at[0] + it.brushCard!!.width * 0.5f) to (at[1] + it.brushCard!!.height * 0.3f)
        }
        stroke(over.first, over.second, width * 0.8f, over.second)
        settle()
        assertTrue("the pen should paint through the card", hasInk(width * 0.6f, over.second))
        repeat(2) {
            touch(MotionEvent.ACTION_DOWN, tall * 0.1f)
            touch(MotionEvent.ACTION_UP, tall * 0.1f)
        }
        scenario.onActivity { assertEquals(it.canvasForTest.brushKind.defaultSize, it.canvasForTest.brushDiameter, 0.01f) }
        SystemClock.sleep(3400)
        scenario.onActivity { assertNull("the card should leave on its own", it.brushCardWindow) }
    }

    @Test
    fun aMilestoneKeepsHowItLookedAndComesBack() {
        var id = ""
        onStudio { id = it.documentForTest.id }
        val store = ArtworkStore(InstrumentationRegistry.getInstrumentation().targetContext)
        onStudio { it.saveMilestone("Empty page") }
        repeat(20) { if (store.versions(id).none { it.name == "Empty page" }) SystemClock.sleep(250) }
        val kept = store.versions(id).single { it.name == "Empty page" }
        stroke(width * 0.2f, height * 0.5f, width * 0.8f, height * 0.5f)
        settle()
        onStudio { it.compareWithNow(kept) }
        repeat(20) {
            var open = false
            onStudio { open = it.comparing?.isShowing == true }
            if (!open) SystemClock.sleep(250)
        }
        onStudio {
            assertTrue("the comparison did not open", it.comparing?.isShowing == true)
            it.comparing?.dismiss()
        }
        val copy = requireNotNull(store.restoreVersion(id, kept.time, kept.name))
        assertTrue("the copy should join the artwork's variations", store.variations(id).any { it.id == copy })
        val backup = ByteArrayOutputStream()
        store.backup(backup)
        store.deleteArtwork(copy)
        store.deleteVersion(id, kept.time)
        assertTrue(store.versions(id).none { it.name == "Empty page" })
        store.restore(ByteArrayInputStream(backup.toByteArray()))
        assertTrue("a backup should bring milestones back", store.versions(id).any { it.name == "Empty page" })
        store.deleteArtwork(copy)
    }

    @Test
    fun theSmallViewAndCorrectionsStayOffTheArtwork() {
        onStudio {
            if (!it.smallViewShownForTest) it.toggleSmallView()
            it.openCorrections()
            it.addCorrection(it.documentForTest.width / 2f, it.documentForTest.height / 2f, "Fix the hand")
        }
        settle()
        val spot = floatArrayOf(0f, 0f)
        onStudio { it.canvasForTest.canvasToScreen(it.documentForTest.width / 2f, it.documentForTest.height / 2f).copyInto(spot) }
        // Beside the number, where the pin is orange: little blue.
        fun pinShows() = Color.blue(screenshot().getPixel(spot[0].toInt() + 24, spot[1].toInt())) < 120
        assertTrue("the pin should show over the canvas", pinShows())
        onStudio {
            assertTrue(it.smallViewShownForTest)
            it.tickCorrection(0)
            assertTrue(it.documentForTest.corrections.single().done)
            it.toggleSmallView()
            it.closePanelForTest()
        }
        settle()
        assertFalse("a fixed correction should leave the drawing", pinShows())
    }

    @Test
    fun aFrameOpensOnItsOwnCanvas() {
        val store = ArtworkStore(InstrumentationRegistry.getInstrumentation().targetContext)
        val before = store.artworks().map { it.id }.toSet()
        onStudio { it.enlargeFrame(1) }
        repeat(40) { if (store.artworks().all { it.id in before || it.name.isEmpty() }) SystemClock.sleep(250) }
        val made = store.artworks().first { it.id !in before && it.name.endsWith("· 2") }
        val loaded = requireNotNull(store.load(made.id))
        assertEquals(2, loaded.layers.size)
        assertEquals("the clean layer should be the one you're on", loaded.layers[1].id, loaded.activeLayer)
        assertTrue("the sketch should be faint", loaded.layers[0].opacity < 0.5f)
    }

    @Test
    fun droppingAColorFillsTheArea() {
        onStudio { it.dropColorAt(Color.BLACK, width / 2f, height / 2f) }
        settle()
        assertTrue("the drop did not fill", hasInk(width / 2f, height / 2f))
    }

    @Test
    fun aLassoSelectionKeepsItsActionsAtHand() {
        onStudio { it.startSelection(SelectionTool.LASSO) }
        val down = SystemClock.uptimeMillis()
        val corners = listOf(0.3f to 0.3f, 0.6f to 0.3f, 0.6f to 0.6f, 0.3f to 0.6f, 0.3f to 0.31f)
        injectPen(MotionEvent.ACTION_DOWN, width * 0.3f, height * 0.3f, down, down)
        corners.forEachIndexed { index, (x, y) ->
            injectPen(MotionEvent.ACTION_MOVE, width * x, height * y, down, down + (index + 1) * 30L)
        }
        injectPen(MotionEvent.ACTION_UP, width * 0.3f, height * 0.31f, down, down + 200L)
        settle()
        var shown = false
        soon {
            scenario.onActivity { shown = it.selectionBarShown }
            shown
        }
        assertTrue("the selection bar should open with a selection", shown)
        onStudio { it.clearSelection() }
        scenario.onActivity { shown = it.selectionBarShown }
        assertFalse("the selection bar should close with the selection", shown)
    }

    @Test
    fun aLayerIsRenamedInPlace() {
        onStudio {
            it.openLayers()
            it.startRename(it.activeLayer()!!)
        }
        onStudio {
            it.renameField!!.setText("Sky")
            it.finishRename()
        }
        var name = ""
        scenario.onActivity { name = it.activeLayer()!!.name }
        assertEquals("Sky", name)
    }

    /** Drags a finger over the active layer's row by the given shift, in row widths and heights. */
    private fun dragRow(across: Float, down: Float, holdMs: Long = 0L) {
        var start = 0L
        fun send(action: Int, step: Float) = scenario.onActivity {
            val row = it.layerRowForTest(it.activeLayer()!!)
            if (action == MotionEvent.ACTION_DOWN) start = SystemClock.uptimeMillis()
            val event = MotionEvent.obtain(
                start, SystemClock.uptimeMillis(), action,
                row.width * (0.6f + across * step), row.height * (0.5f + down * step), 0,
            )
            row.dispatchTouchEvent(event)
            event.recycle()
        }
        send(MotionEvent.ACTION_DOWN, 0f)
        if (holdMs > 0) SystemClock.sleep(holdMs)
        for (step in 1..6) send(MotionEvent.ACTION_MOVE, step / 6f)
        send(MotionEvent.ACTION_UP, 1f)
        SystemClock.sleep(400)
    }

    @Test
    fun aLayerRowSlidesToDeleteAndToPick() {
        onStudio { it.addLayer() }
        onStudio { it.openLayers() }
        settle()
        val count = layerCount()
        dragRow(across = -0.5f, down = 0f)
        onStudio {
            val row = it.layerRowForTest(it.activeLayer()!!)
            val found = ArrayList<View>()
            row.findViewsWithText(found, tr("Delete"), View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
            assertTrue("sliding left should show Delete", found.single().isShown)
            found.single().performClick()
        }
        assertEquals(count - 1, layerCount())
        dragRow(across = 0.3f, down = 0f)
        onStudio { assertEquals(setOf(it.activeLayer()!!.id), it.pickedForTest) }
    }

    @Test
    fun holdingALayerRowCarriesItOrRenamesIt() {
        onStudio { it.addLayer() }
        onStudio { it.openLayers() }
        settle()
        var before = emptyList<Int>()
        onStudio { before = it.layerOrder }
        // A quick drag down is the list's own scroll, so it leaves the layers alone.
        dragRow(across = 0f, down = 1.4f)
        onStudio { assertEquals(before, it.layerOrder) }
        dragRow(across = 0f, down = 1.4f, holdMs = 700)
        onStudio { assertEquals(before.reversed(), it.layerOrder) }
        dragRow(across = 0f, down = 0f, holdMs = 700)
        onStudio { assertNotNull("holding still should rename", it.renameField) }
    }

    @Test
    fun aToolShowsItsDemoWhenHeldOrHovered() {
        onStudio { it.openLayers() }
        var held = false
        scenario.onActivity {
            val found = ArrayList<View>()
            it.layerRowForTest(it.activeLayer()!!).rootView.findViewsWithText(found, tr("Mask"), View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
            held = found.first().performLongClick()
            assertTrue("holding a tool should show its demo", ToolDemos.showing)
        }
        assertTrue(held)
        onStudio { it.closePanelForTest() }
        onStudio { assertFalse("the demo should leave with its panel", ToolDemos.showing) }
        fun hover(action: Int) = scenario.onActivity {
            val now = SystemClock.uptimeMillis()
            val event = MotionEvent.obtain(now, now, action, 10f, 10f, 0).apply { source = InputDevice.SOURCE_STYLUS }
            it.barButtonForTest("layers").dispatchGenericMotionEvent(event)
            event.recycle()
        }
        hover(MotionEvent.ACTION_HOVER_ENTER)
        SystemClock.sleep(900)
        scenario.onActivity {
            assertTrue("resting the pen on a bar button should show its demo", ToolDemos.showing)
            assertFalse("holding a bar button still lifts it", it.barButtonForTest("layers").isLongClickable)
        }
        hover(MotionEvent.ACTION_HOVER_EXIT)
        scenario.onActivity { assertFalse("the demo should leave with the pen", ToolDemos.showing) }
    }

    @Test
    fun styledTextLandsOnTheCanvas() {
        onStudio {
            it.setColor(Color.BLACK)
            it.addText("HELLO", 0.2f, TextStyle(font = "serif", bold = true, tracking = 0.1f))
            it.finishTransform(keep = true)
        }
        settle()
        val shot = screenshot()
        var dark = 0
        for (x in (width * 0.3f).toInt() until (width * 0.7f).toInt() step 2) {
            for (y in (height * 0.45f).toInt() until (height * 0.55f).toInt() step 2) {
                if (Color.red(shot.getPixel(x, y)) < 100) dark++
            }
        }
        assertTrue("the title was not drawn", dark > 50)
    }

    @Test
    fun printPdfIsTheCoverSizeWithBleed() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val setup = PrintSetup(6f, 9f)
        val image = Bitmap.createBitmap(setup.pixelWidth, setup.pixelHeight, Bitmap.Config.ARGB_8888)
        val file = java.io.File(context.cacheDir, "cover.pdf")
        file.outputStream().use {
            ArtworkStore(context).writePdf(it, image, setup.trimmedWidth + setup.bleed * 2, setup.trimHeight + setup.bleed * 2)
        }
        val descriptor = android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
        android.graphics.pdf.PdfRenderer(descriptor).use { renderer ->
            assertEquals(1, renderer.pageCount)
            renderer.openPage(0).use { page ->
                // 6.25 by 9.25 inches, at 72 points an inch.
                assertEquals(450, page.width)
                assertEquals(666, page.height)
            }
        }
    }

    @Test
    fun selectingTheLayerSelectsWhatsDrawnOnIt() {
        val y = height * 0.5f
        stroke(width * 0.2f, y, width * 0.8f, y)
        settle()
        onStudio { it.selectWholeLayer(it.activeLayer()!!) }
        var shown = false
        scenario.onActivity { shown = it.selectionBarShown }
        assertTrue("a drawn layer should be selected", shown)
        onStudio {
            it.clearSelection()
            it.addLayer()
            it.selectWholeLayer(it.activeLayer()!!)
        }
        scenario.onActivity { shown = it.selectionBarShown }
        assertFalse("an empty layer has nothing to select", shown)
    }

    @Test
    fun blendModesThatReadBelowMixWithTheLayerUnderneath() {
        // Red underneath, blue on top, and the expected result of each mode from the W3C formulas.
        val expected = mapOf(
            14 to intArrayOf(54, 54, 255), // Hue
            16 to intArrayOf(54, 54, 255), // Color
            17 to intArrayOf(94, 0, 0), // Luminosity
            13 to intArrayOf(255, 0, 255), // Difference
            18 to intArrayOf(0, 0, 0), // Linear burn
            19 to intArrayOf(0, 0, 255), // Darker color
            20 to intArrayOf(255, 0, 0), // Lighter color
            21 to intArrayOf(255, 0, 0), // Vivid light
            22 to intArrayOf(0, 0, 255), // Linear light
            23 to intArrayOf(0, 0, 255), // Pin light
            24 to intArrayOf(255, 0, 0), // Hard mix
            25 to intArrayOf(255, 0, 0), // Divide
        )
        onStudio { it.dropColorAt(Color.RED, width / 2f, height / 2f) }
        onStudio {
            it.addLayer()
            it.dropColorAt(Color.BLUE, width / 2f, height / 2f)
        }
        for ((mode, rgb) in expected) {
            onStudio { it.setBlend(it.activeLayer()!!, mode) }
            val pixel = screenshot().getPixel(width.toInt() / 2, height.toInt() / 2)
            val seen = intArrayOf(Color.red(pixel), Color.green(pixel), Color.blue(pixel))
            for (channel in 0..2) {
                assertTrue(
                    "mode $mode gave ${seen.joinToString()} instead of ${rgb.joinToString()}",
                    kotlin.math.abs(seen[channel] - rgb[channel]) <= 6,
                )
            }
        }
    }

    private fun penDrag(fromX: Float, fromY: Float, toX: Float, toY: Float) {
        val down = SystemClock.uptimeMillis()
        injectPen(MotionEvent.ACTION_DOWN, fromX, fromY, down, down)
        for (step in 1..10) {
            injectPen(MotionEvent.ACTION_MOVE, fromX + (toX - fromX) * step / 10f, fromY + (toY - fromY) * step / 10f, down, down + step * 16L)
        }
        injectPen(MotionEvent.ACTION_UP, toX, toY, down, down + 200L)
    }

    @Test
    fun rectangleAndPolygonLassosSelect() {
        var shown = false
        onStudio {
            it.canvasForTest.lassoShape = LassoShape.RECTANGLE
            it.startSelection(SelectionTool.LASSO)
        }
        penDrag(width * 0.3f, height * 0.3f, width * 0.6f, height * 0.6f)
        settle()
        scenario.onActivity { shown = it.selectionBarShown }
        assertTrue("a rectangle should make a selection", shown)

        onStudio {
            it.clearSelection()
            it.canvasForTest.lassoShape = LassoShape.POLYGON
            it.startSelection(SelectionTool.LASSO)
        }
        val corners = listOf(0.3f to 0.3f, 0.6f to 0.35f, 0.5f to 0.6f, 0.3f to 0.3f)
        for ((x, y) in corners) {
            tapPen(width * x, height * y)
            SystemClock.sleep(100)
        }
        settle()
        scenario.onActivity { shown = it.selectionBarShown }
        assertTrue("tapping the first corner again should close the polygon", shown)
        onStudio { it.canvasForTest.lassoShape = LassoShape.FREEHAND }
    }

    @Test
    fun ellipseLassoFillPaints() {
        onStudio {
            it.setColor(Color.BLACK)
            it.canvasForTest.lassoShape = LassoShape.ELLIPSE
            it.selectTool(BrushKind.LASSO_FILL)
        }
        penDrag(width * 0.35f, height * 0.35f, width * 0.65f, height * 0.65f)
        settle()
        onStudio { it.canvasForTest.lassoShape = LassoShape.FREEHAND }
        assertTrue("the ellipse should be filled", hasInk(width / 2f, height / 2f))
        assertFalse("the corner outside the ellipse should stay clear", hasInk(width * 0.37f, height * 0.37f))
    }

    @Test
    fun canvasSizeMakesACroppedVariation() {
        val y = height * 0.5f
        stroke(width * 0.2f, y, width * 0.8f, y)
        settle()
        onStudio { it.resizeCanvas(1000, 800, false, 0, 0) }
        val store = ArtworkStore(InstrumentationRegistry.getInstrumentation().targetContext)
        var made: ArtworkInfo? = null
        repeat(30) {
            made = store.artworks().firstOrNull { it.width == 1000 && it.height == 800 }
            if (made == null) SystemClock.sleep(500)
        }
        val copy = requireNotNull(made) { "the cropped variation was not saved" }
        val loaded = requireNotNull(store.load(copy.id))
        assertEquals(1000, loaded.width)
        assertEquals(800, loaded.height)
        assertTrue("the copy should be a variation", copy.variationOf.isNotEmpty())
    }

    @Test
    fun mergeVisibleKeepsTheDrawingInOneLayer() {
        val top = height * 0.45f
        val bottom = height * 0.55f
        stroke(width * 0.2f, top, width * 0.8f, top)
        settle()
        onStudio { it.addLayer() }
        stroke(width * 0.2f, bottom, width * 0.8f, bottom)
        settle()
        onStudio { it.mergeVisible() }
        assertEquals(1, layerCount())
        assertTrue("the first stroke should remain", hasInk(width / 2f, top))
        assertTrue("the second stroke should remain", hasInk(width / 2f, bottom))
    }

    @Test
    fun aGroupMovesWithAllItsLayers() {
        onStudio { it.addLayer() }
        onStudio { it.addLayer() }
        var before = emptyList<Int>()
        var group = 0
        onStudio {
            val top = it.activeLayer()!!
            it.toggleGroup(top)
            group = top.groupId
            before = it.layerOrder
        }
        // Bottom to top: loose, grouped, grouped. Put the group under the loose layer.
        onStudio { it.moveBlocks(listOf("l${before[0]}", "g$group")) }
        var after = emptyList<Int>()
        onStudio { after = it.layerOrder }
        assertEquals(listOf(before[1], before[2], before[0]), after)
    }

    @Test
    fun lightShadesFromWhereItComesAndSitsOnItsOwnLayer() {
        val x = width / 2f
        val y = height / 2f
        onStudio { it.setColor(Color.rgb(140, 140, 140)) }
        loop(x, y, 200f)
        settle()
        onStudio { it.dropColorAt(Color.rgb(140, 140, 140), x, y) }
        val layers = layerCount()
        val light = FILTERS.first { it.id == LIGHT_FILTER }
        // From the left, low, reaching well in from the edge.
        onStudio { it.applyFilter(light, Math.PI.toFloat(), 0.35f, 300f, 1f) }
        settle()
        assertEquals(layers + 1, layerCount())
        val shot = screenshot()
        // Near the edges, where the relief turns most.
        val left = Color.red(shot.getPixel((x - 175f).toInt(), y.toInt()))
        val right = Color.red(shot.getPixel((x + 175f).toInt(), y.toInt()))
        assertTrue("the left should be lit, $left against $right", left > right + 25)
    }

    @Test
    fun aModelLandsOnANewLayer() {
        val layers = layerCount()
        onStudio {
            it.openModel(3)
            it.placeModel()
        }
        settle()
        assertEquals(layers + 1, layerCount())
        // Its lit side is nearly as pale as paper, so this looks at the shaded side.
        val shaded = height / 2f + width * 0.14f
        assertTrue("the sphere should be drawn in the middle", !isPaper(width / 2f, shaded))
        tap(2)
        settle()
        assertTrue("undo should clear the sphere", isPaper(width / 2f, shaded))
    }

    @Test
    fun aRolledReferenceLandsAndGoesBack() {
        val layers = layerCount()
        onStudio {
            it.scenePlan = ScenePlan()
            it.openReference()
        }
        settle()
        assertEquals(layers + 1, layerCount())
        fun picture(): List<Int> {
            settle()
            val shot = screenshot()
            return (0 until 400).map { shot.getPixel((width * (it % 20 + 0.5f) / 20).toInt(), (height * (0.3f + 0.4f * (it / 20) / 20)).toInt()) }
        }
        // Without the panel, which covers a phone's canvas.
        fun closed(change: (MainActivity) -> Unit): List<Int> {
            onStudio {
                change(it)
                it.placeModel()
            }
            return picture().also { onStudio { studio -> studio.openReference() } }
        }
        val first = closed {}
        assertEquals("opening it again should keep its layer", layers + 1, layerCount())
        onStudio { it.sceneKeeps[1] = true }
        val rolled = closed { it.rollScene() }
        assertTrue("the dice should make another one", first != rolled)
        onStudio { studio ->
            assertEquals("the roof was kept", ScenePlan().seeds[1], studio.scenePlan.seeds[1])
            studio.changeScene(studio.scenePlan.copy(seeds = studio.sceneRolls.removeLast()))
        }
        assertEquals("the previous roll should look the same", first, closed {})
    }

    @Test
    fun aPhotoBecomesABrushThatPaintsAndComesBackFromABackup() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        // Dark bricks with light joints, red all over.
        val photo = Bitmap.createBitmap(600, 400, Bitmap.Config.ARGB_8888)
        for (y in 0 until 400) {
            for (x in 0 until 600) {
                val joint = y % 60 < 10 || (x + y / 60 * 45) % 90 < 10
                photo.setPixel(x, y, if (joint) Color.rgb(230, 170, 160) else Color.rgb(150, 40 + (x * 7 + y * 13) % 30, 30))
            }
        }
        val file = java.io.File(context.cacheDir, "bricks.png")
        file.outputStream().use { photo.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val store = ArtworkStore(context)
        val palettes = store.palettes().map { it.id }.toSet()
        onStudio { it.openPhotoBrush(android.net.Uri.fromFile(file)) }
        fun ready(): Boolean {
            var open = false
            onStudio { open = it.photoBrush?.making == false }
            return open
        }
        assertTrue("the photo should open", soon { ready() })
        lateinit var brush: BrushKind
        onStudio {
            val made = it.photoBrush!!
            assertTrue("the colors should come from the photo", made.colors.isNotEmpty() && made.colors.all { color -> Color.red(color) > Color.blue(color) })
            made.name = "Bricks"
            made.moveTo(0.9f, 0.5f)
            made.stale = true
            it.savePhotoBrush()
            brush = it.canvasForTest.brushKind
            it.canvasForTest.brushColor = Color.BLACK
        }
        assertEquals("Bricks", brush.label)
        assertEquals(OWN_PAPER, brush.surface.paper)
        settle()
        val y = height * 0.5f
        stroke(width * 0.3f, y, width * 0.7f, y)
        settle()
        assertTrue("the brush should paint", (0 until 20).any { hasInk(width * (0.35f + it * 0.015f), y) })

        val backup = ByteArrayOutputStream()
        store.backup(backup)
        store.deleteBrush(brush.id)
        assertTrue(store.customBrushes().none { it.id == brush.id })
        store.restore(ByteArrayInputStream(backup.toByteArray()))
        val back = store.customBrushes().single { it.id == brush.id }
        assertEquals(OWN_PAPER, back.surface.paper)
        assertTrue("its surface should come back", back.ownPaper.contentEquals(brush.ownPaper))
        assertTrue("its tip should come back", back.tip.contentEquals(brush.tip))
        store.deleteBrush(brush.id)
        val kept = store.palettes().filter { it.id !in palettes }
        assertEquals("Bricks", kept.single().name)
        store.deletePalette(kept.single().id)
        file.delete()
    }

    @Test
    fun aReferenceCanBeAskedForByType() {
        onStudio { it.openReference() }
        for (kind in SCENE_KINDS.indices) {
            for (type in 1..SCENE_KINDS[kind].types.size) {
                onStudio { it.changeScene(ScenePlan(kind = kind, fantasy = 0.3f, motion = 0.5f, type = type)) }
                SystemClock.sleep(150)
            }
        }
        settle()
        onStudio { it.placeModel() }
        settle()
        assertTrue("the last one should be on the canvas", (0 until 400).any { !isPaper(width * (0.05f + 0.9f * (it % 20) / 20), height * (0.3f + 0.4f * (it / 20) / 20)) })
    }

    @Test
    fun everyKindOfReferenceShowsAndTakesAPencil() {
        onStudio { it.openReference() }
        for (kind in SCENE_KINDS.indices) {
            onStudio {
                it.changeScene(ScenePlan(kind = kind, fantasy = 0.6f, motion = 0.8f))
                it.resetSceneView()
                it.changeModel(now = true)
            }
            settle()
        }
        var reference = 0
        var seen = 0f
        onStudio {
            reference = it.modelLayer
            it.drawOnScene()
        }
        settle()
        onStudio {
            assertTrue("a 3D layer should open", it.activeLayer()!!.sketch)
            assertFalse("the reference should wait hidden", it.layerById(reference)!!.visible)
            assertEquals(SCENE_SHAPE, it.sketchShape)
            it.canvasForTest.act { engine -> seen = NativeEngine.sketchView(engine)[0] }
        }
        settle()
        assertEquals("it should open from the side the reference was seen", SCENE_KINDS.last().view[0], seen, 0.001f)
    }

    @Test
    fun aMovingModelLeavesNoCopyBehind() {
        onStudio {
            it.openModel(3)
            it.modelMoving = true
        }
        settle()
        val shaded = height / 2f + width * 0.14f
        assertFalse("the sphere should start in the middle", isPaper(width / 2f, shaded))
        fun touch(action: Int, x: Float) = scenario.onActivity {
            val now = SystemClock.uptimeMillis()
            val event = MotionEvent.obtain(now, now, action, x, height / 2f, 0)
            it.modelTouch(event)
            event.recycle()
        }
        touch(MotionEvent.ACTION_DOWN, width / 2f)
        for (step in 1..5) touch(MotionEvent.ACTION_MOVE, width / 2f - width * 0.6f * step / 5)
        settle()
        assertTrue("only the moving sphere should show, not where it was", isPaper(width / 2f, shaded))
        touch(MotionEvent.ACTION_UP, width / 2f - width * 0.6f)
        settle()
        assertTrue("nothing should stay behind once it lands", isPaper(width / 2f, shaded))
        // Back to the middle, and off again before that move has finished landing.
        touch(MotionEvent.ACTION_DOWN, width * 0.2f)
        touch(MotionEvent.ACTION_MOVE, width * 0.8f)
        touch(MotionEvent.ACTION_UP, width * 0.8f)
        touch(MotionEvent.ACTION_DOWN, width * 0.8f)
        touch(MotionEvent.ACTION_MOVE, width * 0.2f)
        settle()
        assertTrue("a quick second move should leave no copy either", isPaper(width / 2f, shaded))
        touch(MotionEvent.ACTION_UP, width * 0.2f)
        settle()
        onStudio { it.modelTouch(MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 0f, 0f, 0)) }
        onStudio { it.modelTouch(MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_MOVE, width * 0.6f, 0f, 0)) }
        onStudio { it.modelTouch(MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_UP, width * 0.6f, 0f, 0)) }
        onStudio { it.placeModel() }
        settle()
        assertFalse("the sphere should land where it was left", isPaper(width / 2f, shaded))
    }

    @Test
    fun theFigureGuideSavesWithTheArtwork() {
        onStudio { it.openFigureGuide(face = false) }
        var body = emptyList<Float>()
        onStudio { body = it.guideBody }
        assertEquals(BODY_JOINTS * 2, body.size)
    }

    @Test
    fun fillFollowsTheReferenceLayerEvenWhenItsHidden() {
        val x = width / 2f
        val y = height / 2f
        onStudio { it.setColor(Color.BLACK) }
        loop(x, y, 160f)
        settle()
        onStudio {
            val lines = it.activeLayer()!!
            it.toggleReference(lines)
            it.addLayer()
        }
        // Hide the line art: without the reference, a fill would flood the whole canvas.
        onStudio { it.hideLayerForTest(0) }
        onStudio { it.dropColorAt(Color.BLACK, x, y) }
        settle()
        assertTrue("the fill should land inside the reference's loop", hasInk(x, y))
        assertTrue("the fill should stop at the reference's line", isPaper(x + 260f, y))
    }

    private fun onStudio(action: (MainActivity) -> Unit) {
        scenario.onActivity(action)
        settle()
    }

    private fun layerCount(): Int {
        var count = 0
        scenario.onActivity { count = it.layerCount }
        return count
    }

    @Test
    fun undoStepsThroughStrokesAndLayerChanges() {
        val firstY = height * 0.45f
        val secondY = height * 0.55f
        val x = width / 2f
        stroke(width * 0.2f, firstY, width * 0.8f, firstY)
        settle()
        onStudio { it.addLayer() }
        stroke(width * 0.2f, secondY, width * 0.8f, secondY)
        settle()
        assertTrue("second stroke was not drawn", hasInk(x, secondY))

        onStudio { it.deleteLayer(it.activeLayer()!!) }
        assertFalse("deleted layer is still visible", hasInk(x, secondY))
        assertTrue("first layer should remain", hasInk(x, firstY))

        tap(2)
        settle()
        assertEquals(2, layerCount())
        assertTrue("undo did not restore the deleted layer", hasInk(x, secondY))

        tap(2)
        settle()
        assertFalse("undo did not remove the stroke", hasInk(x, secondY))

        tap(2)
        settle()
        assertEquals("undo did not remove the added layer", 1, layerCount())
        assertTrue("first stroke should remain", hasInk(x, firstY))

        tap(3)
        settle()
        assertEquals("redo did not add the layer back", 2, layerCount())
        tap(3)
        settle()
        assertTrue("redo did not restore the stroke", hasInk(x, secondY))
    }

    @Test
    fun undoRestoresLayersAfterMergeDown() {
        val firstY = height * 0.45f
        val secondY = height * 0.55f
        val x = width / 2f
        stroke(width * 0.2f, firstY, width * 0.8f, firstY)
        settle()
        onStudio { it.addLayer() }
        stroke(width * 0.2f, secondY, width * 0.8f, secondY)
        settle()

        onStudio { it.mergeDown(it.activeLayer()!!) }
        assertEquals(1, layerCount())
        assertTrue("merge lost the upper stroke", hasInk(x, secondY))
        assertTrue("merge lost the lower stroke", hasInk(x, firstY))

        tap(2)
        settle()
        assertEquals("undo did not separate the layers", 2, layerCount())
        assertTrue(hasInk(x, secondY))
        tap(2)
        settle()
        assertFalse("the lower layer kept the merged stroke", hasInk(x, secondY))
        assertTrue(hasInk(x, firstY))
    }

    @Test
    fun fillPaintsAnAreaAndCanBeUndone() {
        val x = width / 2f
        val y = height / 2f
        onStudio {
            it.setColor(Color.BLACK)
            it.selectTool(BrushKind.FILL)
        }
        tapPen(x, y)
        repeat(20) { if (!hasInk(x, y)) SystemClock.sleep(500) }
        assertTrue("fill didn't paint the empty layer", hasInk(x, y))
        tap(2)
        settle()
        repeat(20) { if (hasInk(x, y)) SystemClock.sleep(500) }
        assertFalse("undo didn't remove the fill", hasInk(x, y))
        tap(3)
        repeat(20) { if (!hasInk(x, y)) SystemClock.sleep(500) }
        assertTrue("redo didn't bring the fill back", hasInk(x, y))
    }

    @Test
    fun aFingerTapFillsToo() {
        val x = width * 0.3f
        val y = height * 0.2f
        onStudio {
            it.setColor(Color.BLACK)
            it.selectTool(BrushKind.FILL)
        }
        tap(1)
        repeat(20) { if (!hasInk(x, y)) SystemClock.sleep(500) }
        assertTrue("a finger tap didn't fill", hasInk(x, y))
    }

    @Test
    fun aFingerHoldClosesThePickRingEvenWhenLiftedStraightAway() {
        repeat(6) {
            val down = SystemClock.uptimeMillis()
            val finger = listOf(Pointer(0, width / 2f, height / 2f))
            inject(MotionEvent.ACTION_DOWN, down, 0, finger, stylus = false)
            SystemClock.sleep(510)
            inject(MotionEvent.ACTION_UP, down, 510, finger, stylus = false)
        }
        settle()
        var ringShowing = true
        onStudio { ringShowing = it.pickRingShowing }
        assertFalse("the pick ring stayed on screen", ringShowing)
    }

    @Test
    fun pickingFromAReferenceShowsTheRingUntilItEnds() {
        var ringShowing = false
        onStudio {
            it.onReferencePick(Color.RED, 300f, 300f)
            ringShowing = it.pickRingShowing
        }
        assertTrue("the ring should show while picking", ringShowing)
        onStudio {
            it.onReferencePickEnd()
            ringShowing = it.pickRingShowing
        }
        assertFalse("the ring should close when the pick ends", ringShowing)
        var color = 0
        scenario.onActivity { color = it.currentColor }
        assertEquals("the reference color should be used", Color.RED, color)
    }

    @Test
    fun newBlendModesLeaveTheCanvasAloneWhereTheLayerIsClear() {
        val y = height / 2f
        onStudio { it.addLayer() }
        listOf(4, 5, 6, 7, 8).forEach { blend ->
            onStudio { it.setBlend(it.activeLayer()!!, blend) }
            settle()
            assertFalse("blend $blend changed the canvas through clear pixels", hasInk(width / 2f, y))
        }
        onStudio { it.setBlend(it.activeLayer()!!, 4) }
        stroke(width * 0.3f, y, width * 0.7f, y)
        settle()
        assertTrue("darken should show a dark stroke", hasInk(width / 2f, y))
    }

    @Test
    fun editingTextReplacesItAndKeepsItOnTheCanvas() {
        onStudio {
            it.setColor(Color.BLACK)
            it.addText("Hero", 0.2f)
        }
        settle()
        onStudio { it.finishTransform(true) }
        settle()
        var first = 0
        onStudio {
            first = it.activeLayer()!!.id
            it.replaceText(it.activeLayer()!!, "Villain", 0.2f)
        }
        var text: String? = null
        repeat(20) {
            onStudio { text = it.activeLayer()?.text }
            if (text != "Villain") SystemClock.sleep(300)
        }
        assertEquals("Villain", text)
        var second = 0
        onStudio { second = it.activeLayer()!!.id }
        assertTrue("the text should sit on a new layer so undo can bring it back", first != second)
    }

    @Test
    fun anImportedImageBecomesANewLayerThatCanBeUndone() {
        var before = 0
        onStudio {
            before = it.layerCount
            val image = android.graphics.Bitmap.createBitmap(1200, 1200, android.graphics.Bitmap.Config.ARGB_8888)
            image.eraseColor(Color.BLACK)
            it.addImage(image, "Photo")
        }
        settle()
        onStudio { it.finishTransform(true) }
        settle()
        var name: String? = null
        var after = 0
        onStudio {
            name = it.activeLayer()?.name
            after = it.layerCount
        }
        assertEquals("Photo", name)
        assertEquals(before + 1, after)
        repeat(20) { if (!hasInk(width / 2f, height / 2f)) SystemClock.sleep(300) }
        assertTrue("the image should show on the canvas", hasInk(width / 2f, height / 2f))
    }

    @Test
    fun aStickerIsANewTopLayerHoldingTheDrawing() {
        val y = height / 2f
        stroke(width * 0.3f, y, width * 0.7f, y)
        settle()
        var before = 0
        onStudio {
            before = it.layerCount
            it.openStickerPanel()
        }
        var ready = false
        repeat(40) {
            scenario.onActivity { ready = it.stickerReady }
            if (!ready) SystemClock.sleep(200)
        }
        assertTrue("the sticker panel should read the drawing", ready)
        onStudio { it.makeSticker(export = false) }
        var made = false
        repeat(60) {
            scenario.onActivity { made = it.activeLayer()?.sticker == true }
            if (!made) SystemClock.sleep(250)
        }
        assertTrue("the sticker should be the active layer", made)
        var count = 0
        var topIsSticker = false
        onStudio {
            count = it.layerCount
            topIsSticker = it.topLayer()?.sticker == true
        }
        assertEquals(before + 1, count)
        assertTrue("the sticker should sit on top", topIsSticker)
        onStudio { it.deleteLayerBelowForTest() }
        settle()
        repeat(20) { if (!hasInk(width / 2f, y)) SystemClock.sleep(300) }
        assertTrue("the sticker layer should hold the drawing itself", hasInk(width / 2f, y))
    }

    @Test
    fun clippedLayerOnlyShowsOverTheLayerBelow() {
        val lineY = height / 2f
        val crossX = width * 0.6f
        val offLineY = lineY + 60f
        stroke(width * 0.2f, lineY, width * 0.8f, lineY)
        settle()
        onStudio {
            it.addLayer()
            it.setClip(it.activeLayer()!!, true)
        }
        stroke(crossX, lineY - 90f, crossX, lineY + 90f)
        settle()
        assertFalse("clipped stroke leaked past the layer below", hasInk(crossX, offLineY))
        onStudio { it.setClip(it.activeLayer()!!, false) }
        assertTrue("unclipped stroke should show", hasInk(crossX, offLineY))
    }

    @Test
    fun transformMovesALayerAndCanBeUndone() {
        val y = height * 0.45f
        val movedY = y + 120f
        val x = width / 2f
        stroke(width * 0.2f, y, width * 0.8f, y)
        settle()
        onStudio { it.startTransform() }
        stroke(x, height * 0.3f, x, height * 0.3f + 120f)
        settle()
        onStudio { it.finishTransform(keep = true) }
        assertTrue("layer didn't move", hasInk(x, movedY))
        assertFalse("old position should be empty", hasInk(x, y))
        tap(2)
        settle()
        assertTrue("undo didn't restore the position", hasInk(x, y))
    }

    private val leftHalf = floatArrayOf(
        0f, 0f,
        DEFAULT_CANVAS_WIDTH / 2f, 0f,
        DEFAULT_CANVAS_WIDTH / 2f, DEFAULT_CANVAS_HEIGHT.toFloat(),
        0f, DEFAULT_CANVAS_HEIGHT.toFloat(),
    )

    @Test
    fun selectionKeepsPaintInside() {
        val y = height / 2f
        onStudio { it.finishLasso(leftHalf) }
        stroke(width * 0.2f, y, width * 0.8f, y)
        settle()
        assertTrue("paint inside was lost", hasInk(width * 0.3f, y))
        assertFalse("paint leaked outside", hasInk(width * 0.7f, y))
    }

    private fun darkestRed(x: Float, y: Float): Int {
        val shot = screenshot()
        return (-8..8).minOf { dy -> Color.red(shot.getPixel(x.toInt(), y.toInt() + dy)) }
    }

    @Test
    fun aSoftEdgeFadesPaintAcrossTheSelectionBorder() {
        var border = 0f
        onStudio {
            it.setColor(Color.BLACK)
            it.setBrushSize(120f)
            it.finishLasso(leftHalf)
            it.featherSelection(160)
            border = it.canvasToScreen(DEFAULT_CANVAS_WIDTH / 2f, 0f)[0]
        }
        val y = height / 2f
        stroke(width * 0.15f, y, width * 0.85f, y)
        settle()
        assertTrue("paint well inside should be solid", darkestRed(border - width * 0.2f, y) < 60)
        val edge = darkestRed(border, y)
        assertTrue("the border should be half painted, not $edge", edge in 60..230)
        // The area outside a selection is tinted, so it's compared with an unpainted spot beside it.
        val outside = darkestRed(border + width * 0.2f, y)
        val unpainted = darkestRed(border + width * 0.2f, y - height * 0.15f)
        assertTrue("paint well outside should stay clear, not $outside against $unpainted", outside >= unpainted - 6)
    }

    @Test
    fun distortBendsOneSideOfALayer() {
        val y = height * 0.45f
        onStudio {
            it.setColor(Color.BLACK)
            it.setBrushSize(40f)
        }
        stroke(width * 0.2f, y, width * 0.8f, y)
        settle()
        onStudio { it.startTransform() }
        settle()
        onStudio {
            it.bendTransform(1, 0f, 160f)
            it.bendTransform(2, 0f, 160f)
        }
        onStudio { it.finishTransform(keep = true) }
        assertTrue("the left end should stay put", hasInk(width * 0.22f, y))
        assertFalse("the right end should have moved", hasInk(width * 0.78f, y))
        assertTrue("the right end should sit lower", hasInk(width * 0.78f, y + 150f))
    }

    @Test
    fun smudgeFollowsSymmetry() {
        val y = height * 0.45f
        var centerX = 0f
        onStudio {
            it.setColor(Color.BLACK)
            it.setSymmetry(1)
            centerX = it.symmetryScreenX()
        }
        stroke(centerX - 260f, y, centerX - 60f, y)
        settle()
        val spot = y + 30f
        assertFalse("the mirrored spot should start clean", isTinted(centerX + 160f, spot))
        onStudio { it.selectTool(BrushKind.SMUDGE) }
        stroke(centerX - 160f, y - 40f, centerX - 160f, y + 80f)
        settle()
        assertTrue("smudge should pull color on the mirrored side too", isTinted(centerX + 160f, spot))
    }

    @Test
    fun animationShowsOneFrameWithItsNeighborFaint() {
        var first = 0f
        var second = 0f
        onStudio {
            it.setColor(Color.BLACK)
            it.setAnimation(true)
            first = it.canvasToScreen(0f, DEFAULT_CANVAS_HEIGHT * 0.3f)[1]
            second = it.canvasToScreen(0f, DEFAULT_CANVAS_HEIGHT * 0.7f)[1]
        }
        stroke(width * 0.2f, first, width * 0.8f, first)
        settle()
        onStudio { it.addLayer() }
        stroke(width * 0.2f, second, width * 0.8f, second)
        settle()
        assertTrue("the current frame should show", hasInk(width / 2f, second))
        assertFalse("the frame before should only show faintly", hasInk(width / 2f, first))
        assertTrue("onion skin should show the frame before", isTinted(width / 2f, first))
        onStudio { it.setAnimation(false) }
        assertTrue("both layers show again when animation is off", hasInk(width / 2f, first))
    }

    @Test
    fun erasingTheTopLayerLeavesTheLayerBelowWhileThePenIsDown() {
        var x = 0f
        var y = 0f
        onStudio {
            it.setColor(Color.BLACK)
            it.setBrushSize(120f)
            x = width / 2f
            y = it.canvasToScreen(0f, DEFAULT_CANVAS_HEIGHT / 2f)[1]
        }
        stroke(x - width * 0.3f, y, x + width * 0.3f, y)
        settle()
        onStudio {
            it.addLayer()
            it.setColor(Color.RED)
        }
        stroke(x, y - 150f, x, y + 150f)
        settle()
        onStudio { it.selectTool(BrushKind.entries.first { kind -> kind.id == "erase-ink" }) }
        val down = SystemClock.uptimeMillis()
        val startX = x - 90f
        inject(MotionEvent.ACTION_DOWN, down, 0, listOf(Pointer(0, startX, y)), stylus = true)
        for (step in 1..30) {
            inject(MotionEvent.ACTION_MOVE, down, step * 8L, listOf(Pointer(0, startX + step * 6f, y)), stylus = true)
        }
        SystemClock.sleep(300)
        val during = hasInk(x, y)
        inject(MotionEvent.ACTION_UP, down, 31 * 8L, listOf(Pointer(0, startX + 180f, y)), stylus = true)
        settle()
        assertTrue("the bottom layer should show while erasing above it", during)
        assertTrue("the bottom layer should show after erasing above it", hasInk(x, y))
    }

    @Test
    fun aWarmupGivesFeedbackAndLeavesNothingSaved() {
        scenario.close()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = ArtworkStore(context)
        val before = store.artworks().map { it.id }.toSet()
        val exercise = WARMUPS.first { it.kind == WarmupKind.STRAIGHT_LINES }
        val seed = 21
        scenario = ActivityScenario.launch(MainActivity.warmupIntent(context, exercise, seed))
        // Keeps clear of the sliders on the left edge of the screen.
        val (from, to) = WarmupLayout(seed).dots.maxBy { minOf(it.first.x, it.second.x) }
        waitForPaper()
        var start = floatArrayOf()
        var end = floatArrayOf()
        onStudio {
            it.setColor(Color.BLACK)
            start = it.canvasToScreen(WARMUP_SIZE_FOR_TEST * from.x, WARMUP_SIZE_FOR_TEST * from.y)
            end = it.canvasToScreen(WARMUP_SIZE_FOR_TEST * to.x, WARMUP_SIZE_FOR_TEST * to.y)
        }
        stroke(start[0], start[1], end[0], end[1])
        settle()
        assertEquals("the guide and a practice layer", 2, layerCount())
        onStudio { it.warmupFeedbackNow(exercise) }
        var note: String? = null
        repeat(20) {
            scenario.onActivity { note = it.lastWarmupNote }
            if (note == null) SystemClock.sleep(250)
        }
        assertTrue("the note should talk about straight lines: $note", note?.contains("straight") == true)
        scenario.close()
        SystemClock.sleep(1000)
        assertEquals("a warm-up shouldn't be saved", before, store.artworks().map { it.id }.toSet())
    }

    @Test
    fun everyBlendModeKeepsTheCanvasSolid() {
        val y = height / 2f
        stroke(width * 0.2f, y, width * 0.8f, y)
        settle()
        onStudio { it.addLayer() }
        for (blend in BLEND_MODES.indices) {
            onStudio { it.setBlend(it.activeLayer()!!, blend) }
            var lowest = -1
            onStudio { it.canvasOpacityForTest { value -> lowest = value } }
            repeat(10) { if (lowest < 0) SystemClock.sleep(200) }
            assertEquals("blend ${BLEND_MODES[blend]} should leave the canvas solid", 255, lowest)
        }
    }

    @Test
    fun separateStrokesStaySeparate() {
        onStudio { it.setColor(Color.BLACK) }
        val top = height * 0.35f
        val bottom = height * 0.6f
        stroke(width * 0.2f, top, width * 0.4f, top)
        settle()
        stroke(width * 0.6f, bottom, width * 0.8f, bottom)
        settle()
        assertTrue("both strokes should be there", hasInk(width * 0.3f, top) && hasInk(width * 0.7f, bottom))
        assertFalse("nothing should join the end of one stroke to the start of the next", hasInk(width * 0.5f, (top + bottom) / 2f))
    }

    @Test
    fun cutToLayerMovesPixelsAndUndoRestoresThem() {
        val y = height / 2f
        stroke(width * 0.2f, y, width * 0.8f, y)
        settle()
        onStudio { it.finishLasso(leftHalf) }
        onStudio { it.selectionToLayer(cut = true, transform = false) }
        assertEquals(2, layerCount())
        assertTrue("cut pixels should show on the new layer", hasInk(width * 0.3f, y))
        onStudio { it.deleteLayer(it.activeLayer()!!) }
        assertFalse("pixels were copied, not cut", hasInk(width * 0.3f, y))
        assertTrue("uncut pixels should stay", hasInk(width * 0.7f, y))
        tap(2)
        settle()
        tap(2)
        settle()
        assertEquals(1, layerCount())
        assertTrue("undo should restore cut pixels", hasInk(width * 0.3f, y))
    }

    @Test
    fun gradientPaintsAndCanBeUndone() {
        val y = height / 2f
        onStudio {
            it.setColor(Color.BLACK)
            it.selectTool(BrushKind.GRADIENT)
        }
        stroke(width * 0.2f, y, width * 0.8f, y)
        settle()
        settle()
        assertTrue("gradient start should be dark", hasInk(width * 0.22f, y))
        assertFalse("gradient end should fade away", hasInk(width * 0.75f, y))
        tap(2)
        settle()
        assertFalse("undo didn't remove the gradient", hasInk(width * 0.22f, y))
    }

    @Test
    fun smudgePullsColorAcrossTheCanvas() {
        val y = height / 2f
        val x = width / 2f
        stroke(width * 0.2f, y, width * 0.8f, y)
        settle()
        val spot = y + 30f
        assertFalse("spot should start clean", isTinted(x, spot))
        onStudio { it.selectTool(BrushKind.SMUDGE) }
        stroke(x, y - 40f, x, y + 80f)
        settle()
        assertTrue("smudge didn't pull color", isTinted(x, spot))
    }

    @Test
    fun hiddenGroupHidesItsLayers() {
        val y = height / 2f
        stroke(width * 0.2f, y, width * 0.8f, y)
        settle()
        onStudio {
            it.addLayer()
            it.toggleGroup(it.activeLayer()!!)
            it.hideActiveGroup()
        }
        assertFalse("group didn't hide its layers", hasInk(width / 2f, y))
        tap(2)
        settle()
        assertTrue("undo didn't show the group", hasInk(width / 2f, y))
    }

    @Test
    fun adjustmentChangesPixelsAndCanBeUndone() {
        val y = height / 2f
        stroke(width * 0.2f, y, width * 0.8f, y)
        settle()
        onStudio { it.applyAdjustment(floatArrayOf(0f, 1f, 0.5f, 0f, 0f, 0f)) }
        assertFalse("brightness didn't change the stroke", hasInk(width / 2f, y))
        tap(2)
        settle()
        assertTrue("undo didn't restore the stroke", hasInk(width / 2f, y))
    }

    private fun isTinted(x: Float, y: Float): Boolean {
        val shot = screenshot()
        for (dx in -4..4) {
            for (dy in -4..4) {
                if (Color.red(shot.getPixel(x.toInt() + dx, y.toInt() + dy)) < 235) return true
            }
        }
        return false
    }

    @Test
    fun holdingThePenPicksAColorWithoutDrawing() {
        val x = width / 2f
        val y = height / 2f
        onStudio { it.setColor(Color.BLACK) }
        val down = SystemClock.uptimeMillis()
        inject(MotionEvent.ACTION_DOWN, down, 0, listOf(Pointer(0, x, y)), stylus = true)
        SystemClock.sleep(900)
        settle()
        inject(MotionEvent.ACTION_UP, down, SystemClock.uptimeMillis() - down, listOf(Pointer(0, x, y)), stylus = true)
        settle()
        var color = 0
        scenario.onActivity { color = it.currentColor }
        assertEquals("the paper color should be picked", Color.WHITE, color)
        var ringShowing = true
        repeat(20) {
            if (ringShowing) SystemClock.sleep(100)
            onStudio { ringShowing = it.pickRingShowing }
        }
        assertFalse("the pick ring should close with the pen", ringShowing)
        assertFalse("holding should leave no mark", hasInk(x, y))
    }

    @Test
    fun maskHidesPaintAndComesBackWithTheEraser() {
        val y = height / 2f
        val x = width / 2f
        stroke(width * 0.2f, y, width * 0.8f, y)
        settle()
        onStudio {
            it.addMask()
            it.selectTool(BrushKind.INK)
            it.setBrushSize(300f)
        }
        stroke(x, y - 60f, x, y + 60f)
        settle()
        assertTrue("the mask should only hide where it was painted", hasInk(width * 0.3f, y))
        assertFalse("the mask did not hide the stroke", hasInk(x, y))
        onStudio { it.setMaskEnabled(it.activeLayer()!!, false) }
        assertTrue("turning the mask off should show the stroke", hasInk(x, y))
        onStudio { it.setMaskEnabled(it.activeLayer()!!, true) }
        assertFalse(hasInk(x, y))

        onStudio { it.applyMask(it.activeLayer()!!) }
        assertFalse("applying the mask should keep the result", hasInk(x, y))
        tap(2)
        settle()
        assertFalse("undoing apply should bring the mask back", hasInk(x, y))
        onStudio { it.setMaskEnabled(it.activeLayer()!!, false) }
        assertTrue("undoing apply should restore the pixels", hasInk(x, y))
    }

    @Test
    fun maskMovesWithItsLayerAndOneUndoRestoresBoth() {
        val y = height / 2f
        val x = width / 2f
        stroke(width * 0.2f, y, width * 0.8f, y)
        settle()
        onStudio {
            it.addMask()
            it.selectTool(BrushKind.INK)
            it.setBrushSize(300f)
        }
        stroke(x, y - 60f, x, y + 60f)
        settle()
        repeat(10) { if (hasInk(x, y)) SystemClock.sleep(500) }
        assertFalse(hasInk(x, y))
        onStudio { it.startTransform() }
        stroke(x, height * 0.3f, x, height * 0.3f + 120f)
        settle()
        onStudio { it.finishTransform(keep = true) }
        assertFalse("the mask stayed behind its layer", hasInk(x, y + 120f))
        assertTrue("the layer should have moved", hasInk(width * 0.3f, y + 120f))
        tap(2)
        settle()
        repeat(20) { if (!hasInk(width * 0.3f, y)) SystemClock.sleep(500) }
        assertTrue("undo did not move the layer back", hasInk(width * 0.3f, y))
        assertFalse("undo did not move the mask back", hasInk(x, y))
    }

    @Test
    fun liquifyPushesPaintAndCanBeUndone() {
        val y = height / 2f
        val x = width / 2f
        stroke(width * 0.2f, y, width * 0.8f, y)
        settle()
        onStudio {
            it.selectTool(BrushKind.PAINT_BRUSHES.first { kind -> kind.id == "soft" })
            it.setBrushSize(1000f)
            it.startLiquify()
        }
        stroke(x, y, x, y + 90f)
        settle()
        onStudio { it.finishLiquify(keep = true) }
        assertFalse("liquify did not move the line", hasInk(x, y))
        tap(2)
        settle()
        assertTrue("undo did not restore the line", hasInk(x, y))
    }

    @Test
    fun symmetryMirrorsStrokes() {
        val y = height * 0.4f
        var centerX = 0f
        onStudio {
            it.setSymmetry(1)
            centerX = it.symmetryScreenX()
        }
        stroke(centerX - 200f, y, centerX - 80f, y)
        settle()
        assertTrue("the stroke should remain", hasInk(centerX - 140f, y))
        assertTrue("the stroke was not mirrored", hasInk(centerX + 140f, y))
    }

    @Test
    fun pickingABrushPutsTheLassoAway() {
        onStudio {
            it.startSelection(SelectionTool.LASSO)
            it.selectTool(BrushKind.entries.first { kind -> !kind.isEraser && !kind.isTool && kind.sketch < 0 })
            assertEquals(SelectionTool.NONE, it.canvasForTest.selectionTool)
            it.startSelection(SelectionTool.LASSO)
            it.clearSelection()
            assertEquals(SelectionTool.NONE, it.canvasForTest.selectionTool)
        }
        stroke(width * 0.4f, height * 0.5f, width * 0.6f, height * 0.5f)
        assertTrue("the pen should paint again", soon { hasInk(width * 0.5f, height * 0.5f) })
    }

    @Test
    fun lassoFillPaintsAShapeAndLassoEraseRemovesIt() {
        val x = width / 2f
        val y = height / 2f
        onStudio {
            it.setColor(Color.BLACK)
            it.selectTool(BrushKind.LASSO_FILL)
        }
        loop(x, y, 120f)
        settle()
        assertTrue("lasso fill didn't paint the shape", soon { hasInk(x, y) })
        onStudio { it.selectTool(BrushKind.entries.first { kind -> kind.id == "erase-lasso" }) }
        loop(x, y, 60f)
        settle()
        assertFalse("lasso erase didn't clear the shape", hasInk(x, y))
        assertTrue("lasso erase went too far", hasInk(x + 90f, y))
        tap(2)
        settle()
        assertTrue("undo didn't restore the erased area", hasInk(x, y))
    }

    @Test
    fun holdingAtTheEndOfAStrokeMakesItStraight() {
        val y = height / 2f
        val startX = width * 0.25f
        val endX = width * 0.75f
        val down = SystemClock.uptimeMillis()
        val steps = 30
        injectPen(MotionEvent.ACTION_DOWN, startX, y, down, down)
        for (step in 1..steps) {
            val share = step / steps.toFloat()
            val wobble = kotlin.math.sin(share * 30f) * 18f
            injectPen(MotionEvent.ACTION_MOVE, startX + (endX - startX) * share, y + wobble, down, down + step * 16L)
            SystemClock.sleep(16)
        }
        SystemClock.sleep(900)
        injectPen(MotionEvent.ACTION_UP, endX, y, down, SystemClock.uptimeMillis())
        settle()
        assertTrue("the snapped line should cross the middle", hasInk(width / 2f, y))
        tap(2)
        settle()
        assertFalse("one undo should remove the snapped line", hasInk(width / 2f, y))
    }

    @Test
    fun scatterBrushLeavesMarksAwayFromThePath() {
        val y = height / 2f
        onStudio {
            it.setColor(Color.BLACK)
            it.selectTool(BrushKind.SCATTER_BRUSHES.first())
            it.setBrushSize(400f)
        }
        stroke(width * 0.2f, y, width * 0.8f, y)
        settle()
        val shot = screenshot()
        val offPath = (0 until 200).count { step ->
            val x = (width * 0.25f + step * width * 0.0025f).toInt()
            Color.red(shot.getPixel(x, (y + 45f).toInt())) < 100
        }
        assertTrue("marks should land beside the stroke", offPath > 0)
    }

    @Test
    fun filtersChangePixelsAndCanBeUndone() {
        val y = height / 2f
        val x = width / 2f
        onStudio { it.setColor(Color.BLACK) }
        stroke(width * 0.2f, y, width * 0.8f, y)
        settle()
        val depth = FILTERS.first { it.label == "Depth fade" }
        onStudio {
            it.setColor(Color.WHITE)
            it.applyFilter(depth, 1f)
        }
        repeat(20) { if (hasInk(x, y)) SystemClock.sleep(500) }
        assertFalse("depth fade should turn the line white", hasInk(x, y))
        tap(2)
        repeat(20) { if (!hasInk(x, y)) SystemClock.sleep(500) }
        assertTrue("undo should bring the line back", hasInk(x, y))
        val blur = FILTERS.first { it.label == "Blur" }
        onStudio { it.applyFilter(blur, 120f) }
        repeat(20) { if (hasInk(x, y)) SystemClock.sleep(500) }
        assertFalse("blur should soften a thin line", hasInk(x, y))
    }

    /** An adjustment recolors what's below, hides where it's painted, undoes, and merges into its layer. */
    @Test
    fun adjustmentLayersStayEditable() {
        val y = height / 2f
        val left = width * 0.35f
        val right = width * 0.65f
        fun waitForInk(x: Float, inked: Boolean) = repeat(20) { if (hasInk(x, y) != inked) SystemClock.sleep(500) }
        onStudio { it.setColor(Color.BLACK) }
        stroke(width * 0.2f, y, width * 0.8f, y)
        settle()
        val depth = ADJUSTMENT_KINDS.first { it.label == "Depth fade" }
        var layers = 0
        onStudio {
            layers = it.layerCount
            it.setColor(Color.WHITE)
            it.addAdjustment(depth)
            it.setAdjustmentLayer(it.activeLayer()!!.adjust!!.with(values = listOf(1f)))
        }
        waitForInk(left, false)
        assertFalse("the adjustment should turn the line white", hasInk(left, y))
        onStudio { it.setAdjustmentLayer(it.activeLayer()!!.adjust!!.with(values = listOf(0f))) }
        waitForInk(left, true)
        assertTrue("at zero it should leave the line alone", hasInk(left, y))
        onStudio { it.setAdjustmentLayer(it.activeLayer()!!.adjust!!.with(values = listOf(1f))) }
        waitForInk(left, false)
        onStudio {
            it.closePanelForTest()
            it.setColor(Color.RED)
        }
        settle()
        stroke(right, y - 60f, right, y + 60f)
        waitForInk(right, true)
        assertTrue("painting on it should bring the line back there", hasInk(right, y))
        assertFalse("and leave the rest adjusted", hasInk(left, y))
        onStudio { it.mergeDown(it.activeLayer()!!) }
        settle()
        onStudio { assertEquals(layers, it.layerCount) }
        assertFalse("merging keeps the look", hasInk(left, y))
        assertTrue("merging keeps what was hidden", hasInk(right, y))
        tap(2)
        settle()
        onStudio {
            assertEquals(layers + 1, it.layerCount)
            it.setAdjustmentLayer(it.activeLayer()!!.adjust!!.with(values = listOf(0f)))
        }
        waitForInk(left, true)
        assertTrue("after undoing the merge it's still editable", hasInk(left, y))
    }

    @Test
    fun guidesAreThinLines() {
        onStudio {
            it.selectTool(BrushKind.entries.first { kind -> kind.id == "dry-canvas" })
            it.setColor(Color.BLACK)
        }
        stroke(width * 0.3f, height * 0.8f, width * 0.6f, height * 0.8f)
        onStudio {
            it.setPerspectiveCount(2)
            it.setSymmetry(1)
        }
        settle()
        val shot = screenshot()
        var paper = 0
        var seen = 0
        for (x in (width * 0.3f).toInt()..(width * 0.7f).toInt() step 3) {
            for (y in (height * 0.4f).toInt()..(height * 0.6f).toInt() step 3) {
                seen++
                val color = shot.getPixel(x, y)
                if (minOf(Color.red(color), Color.green(color), Color.blue(color)) > 245) paper++
            }
        }
        assertTrue("guides should leave most of the paper clear, but $paper of $seen is", paper > seen * 0.7f)
        assertTrue("guides should show", paper < seen)
    }

    @Test
    fun aWorkSetupIsOneUndo() {
        var before = emptyList<Int>()
        onStudio {
            before = it.layerOrder
            assertTrue(it.addSetup("Character", CHARACTER_LAYERS))
        }
        settle()
        onStudio { assertEquals(before.size + CHARACTER_LAYERS.size, it.layerOrder.size) }
        val y = height / 2f
        onStudio { it.setColor(Color.BLACK) }
        stroke(width * 0.2f, y, width * 0.8f, y)
        settle()
        // The sketch layer is faint, so its black shows as gray.
        assertFalse("you can draw on the sketch right away", isPaper(width / 2f, y))
        tap(2)
        settle()
        tap(2)
        repeat(20) { if (!isPaper(width / 2f, y)) SystemClock.sleep(500) }
        onStudio { assertEquals(before, it.layerOrder) }
    }

    @Test
    fun aWetBrushMixesWithThePaintUnderIt() {
        val x = width / 2f
        val y = height / 2f
        onStudio {
            it.selectTool(BrushKind.entries.first { kind -> kind.id == "wet-oil" })
            it.setColor(0xFF1E4FA8.toInt())
        }
        repeat(3) { stroke(width * 0.2f, y - 20 + it * 20, width * 0.8f, y - 20 + it * 20) }
        onStudio { it.setColor(0xFFF2C230.toInt()) }
        stroke(x, y - height * 0.15f, x, y + height * 0.15f)
        settle()
        val shot = screenshot()
        // Somewhere along the yellow stroke there's a green that neither color has.
        val greens = (-60..60).sumOf { dx ->
            (0..120 step 4).count { dy ->
                val color = shot.getPixel((x + dx).toInt(), (y + dy).toInt())
                Color.green(color) > Color.red(color) + 25 && Color.green(color) > Color.blue(color) + 25
            }
        }
        assertTrue("blue under yellow should give some green", greens > 10)
    }

    @Test
    fun aPickedShapeKeepsItsEndsAndItsEdgeGoesFromCleanToRough() {
        val keys = listOf("shape-ink", "surface-ink", "taper-ink")
        fun pick(rough: Float) = onStudio {
            it.preferences.edit().remove("taper-ink").putString("shape-ink", "Square")
                .putString("surface-ink", BrushSurface(rough = rough).text()).apply()
            it.selectTool(BrushKind.INK)
            it.setColor(Color.BLACK)
            it.setBrushSize(300f)
        }
        // How far down from the middle the paint reaches, in every fourth column of a stroke.
        fun edge(y: Float): List<Int> {
            settle()
            val shot = screenshot()
            return ((width * 0.35f).toInt()..(width * 0.65f).toInt() step 4).map { x ->
                (0..200).firstOrNull { dy -> Color.red(shot.getPixel(x, y.toInt() + dy)) > 128 } ?: 200
            }
        }
        try {
            pick(0f)
            stroke(width * 0.25f, height * 0.42f, width * 0.75f, height * 0.42f)
            val clean = edge(height * 0.42f)
            onStudio { assertEquals("a picked shape shouldn't thin at its ends", 0f, it.canvas.brushTaper, 0f) }
            pick(1f)
            stroke(width * 0.25f, height * 0.6f, width * 0.75f, height * 0.6f)
            val torn = edge(height * 0.6f)
            assertTrue("a clean edge should be straight: $clean", clean.min() > 2 && clean.max() - clean.min() <= 2)
            assertTrue("a rough edge should wander: $torn", torn.max() - torn.min() >= 5)
        } finally {
            onStudio { studio -> studio.preferences.edit().apply { keys.forEach(::remove) }.apply() }
        }
    }

    @Test
    fun textBecomesAPlaceableLayer() {
        val x = width / 2f
        val y = height / 2f
        onStudio {
            it.setColor(Color.BLACK)
            it.addText("████", 0.09f)
        }
        assertEquals(2, layerCount())
        onStudio { it.finishTransform(keep = false) }
        assertTrue("the text should show", hasInk(x, y))
        tap(2)
        settle()
        assertEquals("undo should remove the text layer", 1, layerCount())
    }

    @Test
    fun colorVariantTurnsEveryLayerAndOneUndoRestoresThem() {
        val firstY = height * 0.45f
        val secondY = height * 0.55f
        val x = width / 2f
        fun redAt(y: Float) = (-8..8).any { dy ->
            val pixel = screenshot().getPixel(x.toInt(), y.toInt() + dy)
            Color.red(pixel) > 180 && Color.green(pixel) < 90
        }
        onStudio {
            it.setColor(Color.RED)
            it.selectTool(BrushKind.INK)
            it.setBrushSize(120f)
        }
        stroke(width * 0.2f, firstY, width * 0.8f, firstY)
        settle()
        onStudio { it.addLayer() }
        stroke(width * 0.2f, secondY, width * 0.8f, secondY)
        settle()
        assertTrue(redAt(firstY) && redAt(secondY))
        onStudio { it.applyColorVariant(0.5f) }
        repeat(20) { if (redAt(firstY)) SystemClock.sleep(500) }
        assertFalse("the first layer kept its color", redAt(firstY))
        assertFalse("the second layer kept its color", redAt(secondY))
        tap(2)
        repeat(20) { if (!redAt(firstY)) SystemClock.sleep(500) }
        assertTrue("one undo should restore the first layer", redAt(firstY))
        assertTrue("one undo should restore the second layer", redAt(secondY))
    }

    @Test
    fun variationCopiesTheArtworkAndLinksIt() {
        var original = ""
        onStudio {
            it.setColor(Color.BLACK)
            original = it.artworkId
        }
        stroke(width * 0.2f, height / 2f, width * 0.8f, height / 2f)
        settle()
        val store = ArtworkStore(InstrumentationRegistry.getInstrumentation().targetContext)
        onStudio { it.makeVariation() }
        repeat(20) { if (store.variations(original).size < 2) SystemClock.sleep(500) }
        val family = store.variations(original)
        assertEquals(2, family.size)
        assertTrue(family.any { it.id != original && it.variationOf == original && it.name.endsWith(" B") })
    }

    @Test
    fun designPanelsAndExportsOpenWithoutTrouble() {
        stroke(width * 0.2f, height / 2f, width * 0.8f, height / 2f)
        settle()
        onStudio { it.openActionsAndVariants() }
        settle()
        onStudio { it.exportDesignSheet() }
        settle()
        onStudio { it.exportThumbnailFrames() }
        settle()
        assertTrue("the studio should still be open", hasInk(width / 2f, height / 2f))
    }

    @Test
    fun aCrashKeepsStrokesFinishedAfterTheLastSave() {
        var id = ""
        var target = 0
        onStudio {
            it.setColor(Color.BLACK)
            id = it.artworkId
            target = it.activeLayer()!!.id
        }
        stroke(width * 0.2f, height * 0.3f, width * 0.8f, height * 0.3f)
        SystemClock.sleep(3500)
        scenario.close()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = ArtworkStore(context)
        val saved = store.load(id)!!
        val samples = FloatArray(200 * 5) { index ->
            val point = index / 5
            when (index % 5) {
                0 -> 1000f + point * 10f
                1 -> saved.height / 2f
                2 -> 1f
                else -> 0f
            }
        }
        store.journal(id).append(
            saved.journalSequence + 1,
            JournalEntry.Stroke(target, "ink", 80f, Color.BLACK, 1f, false, 0.75f, samples),
        )
        val intent = android.content.Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ARTWORK, id)
        scenario = ActivityScenario.launch(intent)
        repeat(20) { if (!hasInk(width / 2f, height / 2f)) SystemClock.sleep(500) }
        assertTrue("the journal should bring the stroke back", hasInk(width / 2f, height / 2f))
    }

    @Test
    fun tilesBringBackASavedArtworkAndSmallChangesStaySmall() {
        var id = ""
        onStudio {
            it.setColor(Color.BLACK)
            id = it.artworkId
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = java.io.File(context.filesDir, "artworks/$id")
        fun packBytes() = dir.listFiles().orEmpty().filter { it.name.startsWith("pack-") }.sumOf { it.length() }
        stroke(width * 0.2f, height * 0.4f, width * 0.8f, height * 0.4f)
        SystemClock.sleep(3500)
        repeat(30) { if (packBytes() == 0L) SystemClock.sleep(500) }
        val before = packBytes()
        assertTrue("a stroke should be saved as tiles", before > 0)
        val packsBefore = dir.listFiles().orEmpty().filter { it.name.startsWith("pack-") }.map { it.name }.toSet()
        stroke(width * 0.45f, height * 0.6f, width * 0.6f, height * 0.6f)
        settle()
        assertTrue("the short stroke should be drawn", hasInk(width * 0.51f, height * 0.6f))
        scenario.close()
        val newest = dir.listFiles().orEmpty().filter { it.name.startsWith("pack-") && it.name !in packsBefore }
        assertTrue("the short stroke should rewrite less than the long one", newest.sumOf { it.length() } < before)
        val intent = android.content.Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ARTWORK, id)
        scenario = ActivityScenario.launch(intent)
        repeat(20) { if (!hasInk(width / 2f, height * 0.4f)) SystemClock.sleep(500) }
        assertTrue("the long stroke should come back", hasInk(width / 2f, height * 0.4f))
        repeat(20) { if (!hasInk(width * 0.51f, height * 0.6f)) SystemClock.sleep(500) }
        assertTrue("the short stroke should come back", hasInk(width * 0.51f, height * 0.6f))
    }

    @Test
    fun olderArtworksOpenAndMoveToTiles() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val id = "older-artwork-test"
        val dir = java.io.File(context.filesDir, "artworks/$id").apply {
            deleteRecursively()
            mkdirs()
        }
        val side = 800
        val pixels = ByteArray(side * side * 4)
        for (y in 380 until 420) {
            for (x in 0 until side) {
                pixels[(y * side + x) * 4 + 3] = -1
            }
        }
        java.util.zip.DeflaterOutputStream(java.io.File(dir, "layer-1-1.bin").outputStream()).use { it.write(pixels) }
        val layer = org.json.JSONObject().put("id", 1).put("name", "Old").put("opacity", 1.0)
            .put("visible", true).put("blend", 0).put("file", "layer-1-1.bin")
        val manifest = org.json.JSONObject().put("version", 1).put("name", "Old").put("project", "")
            .put("width", side).put("height", side).put("activeLayer", 1).put("nextLayerId", 2)
            .put("layers", org.json.JSONArray().put(layer))
        java.io.File(dir, "manifest.json").writeText(manifest.toString())
        val intent = android.content.Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ARTWORK, id)
        scenario.close()
        scenario = ActivityScenario.launch(intent)
        repeat(20) { if (!hasInk(width / 2f, height / 2f)) SystemClock.sleep(500) }
        assertTrue("the older artwork should open", hasInk(width / 2f, height / 2f))
        repeat(30) { if (dir.listFiles().orEmpty().none { it.name.startsWith("pack-") }) SystemClock.sleep(500) }
        scenario.close()
        val saved = org.json.JSONObject(java.io.File(dir, "manifest.json").readText())
        assertTrue("it should have moved to tiles", saved.getJSONArray("layers").getJSONObject(0).getJSONArray("tiles").length() > 0)
        scenario = ActivityScenario.launch(intent)
        repeat(20) { if (!hasInk(width / 2f, height / 2f)) SystemClock.sleep(500) }
        assertTrue("it should still open from tiles", hasInk(width / 2f, height / 2f))
        scenario.close()
        dir.deleteRecursively()
    }

    @Test
    fun backupRestoresProjects() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = ArtworkStore(context)
        val project = store.createProject("Backup test")
        val file = ByteArrayOutputStream()
        store.backup(file)
        store.deleteProject(project.id)
        assertFalse(store.projects().any { it.id == project.id })
        store.restore(ByteArrayInputStream(file.toByteArray()))
        assertTrue("restore lost the project", store.projects().any { it.name == "Backup test" })
        store.deleteProject(project.id)
    }

    @Test
    fun pinchZoomsTheCanvas() {
        val edgeX = width * 0.5f
        val probeY = paperTop() - 30f
        assertFalse("probe should start outside the paper", isPaper(edgeX, probeY))
        pinch()
        settle()
        assertTrue("pinch did not enlarge the paper", isPaper(edgeX, probeY))
    }

    private fun drag(fromX: Float, fromY: Float, toX: Float, toY: Float) {
        val down = SystemClock.uptimeMillis()
        inject(MotionEvent.ACTION_DOWN, down, 0, listOf(Pointer(0, fromX, fromY)), stylus = false)
        for (step in 1..20) {
            val t = step / 20f
            inject(MotionEvent.ACTION_MOVE, down, step * 10L, listOf(Pointer(0, fromX + (toX - fromX) * t, fromY + (toY - fromY) * t)), stylus = false)
        }
        inject(MotionEvent.ACTION_UP, down, 220L, listOf(Pointer(0, toX, toY)), stylus = false)
    }

    @Test
    fun a3dLayerDrawsTurnsUndoesAndComesBack() {
        val y = height * 0.5f
        onStudio {
            it.setColor(Color.BLACK)
            it.addSketchLayer()
            it.selectTool(BrushKind.SKETCH_PENCILS[1])
        }
        settle()
        stroke(width * 0.4f, y, width * 0.6f, y)
        assertTrue("the pencil didn't draw on the sheet", soon { hasInk(width / 2f, y) })
        tap(2)
        assertTrue("undo left the 3D stroke", soon { !hasInk(width / 2f, y) })
        tap(3)
        assertTrue("redo didn't bring the 3D stroke back", soon { hasInk(width / 2f, y) })

        var before = emptyList<Float>()
        onStudio { before = it.documentForTest.sketchView }
        drag(width * 0.5f, height * 0.6f, width * 0.6f, height * 0.6f)
        assertTrue("a finger didn't turn the view", soon {
            var turned = false
            onStudio { turned = it.documentForTest.sketchView.size == 2 && it.documentForTest.sketchView != before }
            turned
        })

        var id = ""
        val saved = java.util.concurrent.CountDownLatch(1)
        onStudio {
            id = it.documentForTest.id
            it.markUnsaved()
            it.save { saved.countDown() }
        }
        assertTrue("saving took too long", saved.await(20, java.util.concurrent.TimeUnit.SECONDS))
        val loaded = ArtworkStore(InstrumentationRegistry.getInstrumentation().targetContext).load(id)!!
        assertTrue(loaded.layers.last().sketch)
        assertTrue("the strokes weren't saved", loaded.sketches.getValue(loaded.layers.last().id).length > 100)
        assertEquals(2, loaded.sketchView.size)
        scenario.close()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        scenario = ActivityScenario.launch(android.content.Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ARTWORK, id))
        SystemClock.sleep(2000)
        assertTrue("the 3D layer came back empty", soon { hasInk(width / 2f, y) })

        onStudio { it.convertToPaint(it.activeLayer()!!) }
        settle()
        onStudio {
            assertFalse("the copy is still 3D", it.activeLayer()!!.sketch)
            assertTrue("a flat brush comes back", it.canvasForTest.brushKind.sketch < 0)
            val kept = it.documentForTest.layers.single { layer -> layer.sketch }
            assertFalse("the 3D layer hides under it", kept.visible)
        }
        assertTrue("the painted copy is empty", hasInk(width / 2f, y))
    }

    @Test
    fun aPencilDrawsOnTheFigure() {
        onStudio {
            it.setColor(Color.BLACK)
            it.addSketchLayer()
            it.selectTool(BrushKind.SKETCH_PENCILS[1])
            it.canvasForTest.act { engine ->
                NativeEngine.setSketchView(engine, 0f, 0f)
                NativeEngine.setSketchSurface(engine, 6)
            }
        }
        settle()
        // Across the belly, which is wider than the stroke.
        stroke(width * 0.5f - 12f, height * 0.47f, width * 0.5f + 12f, height * 0.47f)
        assertTrue("the pencil missed the figure", soon { hasInk(width / 2f, height * 0.47f) })
    }

    private fun waitForPaper() {
        repeat(40) {
            val shot = screenshot()
            if (Color.red(shot.getPixel(shot.width / 2, shot.height / 2)) > 200) return
            SystemClock.sleep(250)
        }
        throw AssertionError("the canvas never appeared")
    }

    private fun paperTop(): Float {
        val shot = screenshot()
        val x = shot.width / 2
        return (shot.height / 4 until shot.height).first { Color.red(shot.getPixel(x, it)) > 100 }.toFloat()
    }

    private fun stroke(startX: Float, startY: Float, endX: Float, endY: Float) {
        val down = SystemClock.uptimeMillis()
        val steps = 40
        inject(MotionEvent.ACTION_DOWN, down, 0, listOf(Pointer(0, startX, startY)), stylus = true)
        for (step in 1..steps) {
            val t = step / steps.toFloat()
            val pointer = Pointer(0, startX + (endX - startX) * t, startY + (endY - startY) * t)
            inject(MotionEvent.ACTION_MOVE, down, step * 8L, listOf(pointer), stylus = true)
        }
        inject(
            MotionEvent.ACTION_UP, down, (steps + 1) * 8L,
            listOf(Pointer(0, endX, endY)), stylus = true,
        )
    }

    private fun loop(centerX: Float, centerY: Float, radius: Float) {
        val down = SystemClock.uptimeMillis()
        val steps = 40
        fun spot(step: Int): Pointer {
            val turn = step * 2.0 * Math.PI / steps
            return Pointer(0, centerX + radius * kotlin.math.cos(turn).toFloat(), centerY + radius * kotlin.math.sin(turn).toFloat())
        }
        inject(MotionEvent.ACTION_DOWN, down, 0, listOf(spot(0)), stylus = true)
        for (step in 1..steps) inject(MotionEvent.ACTION_MOVE, down, step * 8L, listOf(spot(step)), stylus = true)
        inject(MotionEvent.ACTION_UP, down, (steps + 1) * 8L, listOf(spot(steps)), stylus = true)
    }

    private fun injectPen(action: Int, x: Float, y: Float, down: Long, time: Long) {
        inject(action, down, time - down, listOf(Pointer(0, x, y)), stylus = true)
    }

    private fun tapPen(x: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        inject(MotionEvent.ACTION_DOWN, down, 0, listOf(Pointer(0, x, y)), stylus = true)
        inject(MotionEvent.ACTION_UP, down, 20, listOf(Pointer(0, x, y)), stylus = true)
    }

    private fun tap(fingers: Int) {
        val down = SystemClock.uptimeMillis()
        val pointers = (0 until fingers).map {
            Pointer(it, width * (0.3f + it * 0.2f), height * 0.2f)
        }
        press(pointers, down)
        release(pointers, down)
    }

    private fun pinch() {
        val down = SystemClock.uptimeMillis()
        val centerY = height * 0.5f
        val start = listOf(Pointer(0, width * 0.4f, centerY), Pointer(1, width * 0.6f, centerY))
        press(start, down)
        var last = start
        for (step in 1..30) {
            val spread = width * 0.1f + width * 0.3f * step / 30f
            last = listOf(
                Pointer(0, width / 2f - spread, centerY),
                Pointer(1, width / 2f + spread, centerY),
            )
            inject(MotionEvent.ACTION_MOVE, down, step * 8L, last, stylus = false)
        }
        release(last, down)
    }

    private fun press(pointers: List<Pointer>, down: Long) {
        inject(MotionEvent.ACTION_DOWN, down, 0, pointers.take(1), stylus = false)
        for (count in 2..pointers.size) {
            val action = MotionEvent.ACTION_POINTER_DOWN or
                ((count - 1) shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
            inject(action, down, 5, pointers.take(count), stylus = false)
        }
    }

    private fun release(pointers: List<Pointer>, down: Long) {
        val elapsed = SystemClock.uptimeMillis() - down
        for (count in pointers.size downTo 2) {
            val action = MotionEvent.ACTION_POINTER_UP or
                ((count - 1) shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
            inject(action, down, elapsed, pointers.take(count), stylus = false)
        }
        inject(MotionEvent.ACTION_UP, down, elapsed, pointers.take(1), stylus = false)
    }

    private fun inject(
        action: Int,
        down: Long,
        offset: Long,
        pointers: List<Pointer>,
        stylus: Boolean,
    ) {
        val properties = pointers.map {
            PointerProperties().apply {
                id = it.id
                toolType = if (stylus) MotionEvent.TOOL_TYPE_STYLUS else MotionEvent.TOOL_TYPE_FINGER
            }
        }.toTypedArray()
        val coords = pointers.map {
            PointerCoords().apply {
                x = it.x
                y = it.y
                pressure = 1f
                size = 1f
            }
        }.toTypedArray()
        val source = if (stylus) {
            InputDevice.SOURCE_STYLUS or InputDevice.SOURCE_TOUCHSCREEN
        } else {
            InputDevice.SOURCE_TOUCHSCREEN
        }
        val event = MotionEvent.obtain(
            down, down + offset, action, pointers.size, properties, coords,
            0, 0, 1f, 1f, 0, 0, source, 0,
        )
        assertTrue("event was not delivered", automation.injectInputEvent(event, true))
        event.recycle()
    }

    /** Time for the canvas to draw. A slow emulator can take more, with `-e settle 4000`. */
    private fun settle() = SystemClock.sleep(InstrumentationRegistry.getArguments().getString("settle")?.toLong() ?: 1200)

    /** Whether [check] comes true within a few seconds, since a busy emulator can be slow. */
    private fun soon(check: () -> Boolean): Boolean {
        repeat(10) {
            if (check()) return true
            SystemClock.sleep(400)
        }
        return check()
    }

    private fun screenshot(): Bitmap = requireNotNull(automation.takeScreenshot())

    private fun hasInk(x: Float, y: Float): Boolean {
        val shot = screenshot()
        for (dx in -8..8) {
            for (dy in -8..8) {
                if (Color.red(shot.getPixel(x.toInt() + dx, y.toInt() + dy)) < 100) return true
            }
        }
        return false
    }

    private fun isPaper(x: Float, y: Float) =
        Color.red(screenshot().getPixel(x.toInt(), y.toInt())) > 200
}
