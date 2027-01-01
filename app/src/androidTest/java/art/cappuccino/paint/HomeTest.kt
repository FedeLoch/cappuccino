package art.cappuccino.paint

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The home screen: a shelf of sketchbooks over a wall of artworks. */
@RunWith(AndroidJUnit4::class)
class HomeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val store = ArtworkStore(instrumentation.targetContext)
    private val made = ArrayList<String>()
    private lateinit var book: Project

    @Before
    fun hangSomeArtworks() {
        // First on the shelf, so it's in sight even on a phone.
        book = store.createProject("Home test", 2)
        made += art("Loose leaf", "")
        made += art("In the book", book.id)
    }

    @After
    fun takeThemDown() {
        made.forEach(store::deleteArtwork)
        store.deleteProject(book.id)
    }

    private fun art(name: String, project: String): String {
        val pixels = ByteArray(60 * 40 * 4) { 120 }
        val id = store.importPsd(PsdImage(60, 40, listOf(PsdImport("Layer", 1f, true, 0, false) { pixels })), name, project)
        SystemClock.sleep(20)
        return id
    }

    private fun home(steps: (ActivityScenario<GalleryActivity>) -> Unit) =
        ActivityScenario.launch(GalleryActivity::class.java).use {
            SystemClock.sleep(1500)
            steps(it)
        }

    private fun ActivityScenario<GalleryActivity>.views(description: String): List<View> {
        val found = ArrayList<View>()
        onActivity { it.window.decorView.findViewsWithText(found, description, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION) }
        return found
    }

    /** Where to touch a view, after bringing it into sight. */
    private fun middle(view: View): Pair<Float, Float> {
        val corner = IntArray(2)
        instrumentation.runOnMainSync { view.requestRectangleOnScreen(android.graphics.Rect(0, 0, view.width, view.height), true) }
        SystemClock.sleep(300)
        instrumentation.runOnMainSync { view.getLocationOnScreen(corner) }
        return corner[0] + view.width / 2f to corner[1] + view.height / 2f
    }

    private fun touch(action: Int, down: Long, x: Float, y: Float) {
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        instrumentation.uiAutomation.injectInputEvent(event, true)
        event.recycle()
    }

    private fun projectOf(id: String) = store.artworks().single { it.id == id }.projectId

    @Test
    fun aSketchbookFiltersTheWall() = home { home ->
        assertEquals(1, home.views("Loose leaf").size)
        assertEquals(1, home.views("In the book").size)
        val spot = home.views(tr("Open %1", "Home test")).first()
        instrumentation.runOnMainSync { spot.performClick() }
        SystemClock.sleep(300)
        assertEquals(0, home.views("Loose leaf").size)
        assertEquals(1, home.views("In the book").size)
        val all = home.views(tr("Open %1", tr("All"))).first()
        instrumentation.runOnMainSync { all.performClick() }
        SystemClock.sleep(300)
        assertEquals(1, home.views("Loose leaf").size)
    }

    @Test
    fun aHeldArtworkDropsOnASketchbook() = home { home ->
        val (x, y) = middle(home.views("Loose leaf").single())
        val cover = home.views(tr("Open %1", "Home test")).first()
        val corner = IntArray(2)
        instrumentation.runOnMainSync { cover.getLocationOnScreen(corner) }
        val toX = corner[0] + cover.width / 2f
        val toY = corner[1] + cover.height / 2f
        val down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, down, x, y)
        SystemClock.sleep(900)
        for (step in 1..12) {
            touch(MotionEvent.ACTION_MOVE, down, x + (toX - x) * step / 12, y + (toY - y) * step / 12)
            SystemClock.sleep(16)
        }
        touch(MotionEvent.ACTION_UP, down, toX, toY)
        SystemClock.sleep(500)
        assertEquals(book.id, projectOf(made[0]))
        assertEquals("nothing should open or go missing", 1, home.views("Loose leaf").size)
    }

    @Test
    fun theCoverIsTheLatestArtworkOrTheOneYouChose() {
        assertEquals("", store.projects().single { it.id == book.id }.cover)
        store.chooseCover(book.id, made[1])
        store.renameProject(book.id, "Home test 2")
        assertEquals(made[1], store.projects().single { it.id == book.id }.cover)
        home { assertNotNull(it.views(tr("Open %1", "Home test 2")).firstOrNull()) }
    }

    @Test
    fun surpriseMeOpensTheStudioWithAReference() {
        val intent = android.content.Intent(instrumentation.targetContext, MainActivity::class.java).putExtra(MainActivity.EXTRA_SURPRISE, true)
        var id = ""
        ActivityScenario.launch<MainActivity>(intent).use { studio ->
            var layers = 0
            repeat(20) {
                if (layers < 2) SystemClock.sleep(300)
                studio.onActivity {
                    layers = it.document.layers.size
                    id = it.document.id
                }
            }
            assertTrue("the reference should be on a layer of its own", layers == 2)
        }
        SystemClock.sleep(2500)
        made += id
    }

    @Test
    fun aCoverTakesAnyColor() {
        home { home ->
            home.onActivity { it.chooseCover(store.projects().single { project -> project.id == book.id }) }
            SystemClock.sleep(600)
            val picker = android.view.inspector.WindowInspector.getGlobalWindowViews().firstNotNullOf { root ->
                ArrayList<View>().also { root.findViewsWithText(it, tr("Your color"), View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION) }.firstOrNull()
            }
            val (x, y) = middle(picker)
            val down = SystemClock.uptimeMillis()
            touch(MotionEvent.ACTION_DOWN, down, x, y)
            touch(MotionEvent.ACTION_UP, down, x, y)
            val save = ArrayList<View>()
            instrumentation.runOnMainSync {
                picker.rootView.findViewsWithText(save, tr("Save"), View.FIND_VIEWS_WITH_TEXT)
                save.single().performClick()
            }
            SystemClock.sleep(300)
        }
        val color = store.projects().single { it.id == book.id }.color
        assertEquals(ownCover(coverColors(color).first), color)
    }
}
