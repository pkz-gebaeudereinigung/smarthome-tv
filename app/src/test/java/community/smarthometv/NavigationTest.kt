package community.smarthometv

import android.app.AlertDialog
import android.content.DialogInterface
import android.os.Looper
import android.view.KeyEvent
import android.widget.*
import okhttp3.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import java.net.URI
import java.net.Socket
import java.time.Duration

class MemoryActivity : MainActivity() {
    override fun credentials(): Credentials = memory
    companion object {
        val memory = object : Credentials {
            override var origin: String? = null
            var token = ""
            override fun save(origin: String,token: String) { this.origin = origin; this.token = token }
            override fun read(origin: String) = token
            override fun clear() { origin = null; token = "" }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28,30], qualifiers = "en-land-television-1920x1080")
class NavigationTest {
    @Test fun serverIdentitySeparatesFavoritesAndStart() {
        val context = RuntimeEnvironment.getApplication()
        val a = navigationFor(context,"https://fixture.local/")
        val b = navigationFor(context,"http://fixture.local:8123/")
        a.edit().putString("startPanel","lovelace").putStringSet("favorites",setOf("lovelace")).commit()
        assertTrue(b.all.isEmpty())
        assertEquals("lovelace",navigationFor(context,"https://fixture.local/").getString("startPanel",null))
    }
    @Test fun launchPairNavigateChooseStartAndStopCamera() {
        MemoryActivity.memory.clear()
        val controller = Robolectric.buildActivity(MemoryActivity::class.java).setup()
        val activity = controller.get()
        val main = Shadows.shadowOf(Looper.getMainLooper())
        fun until(predicate: () -> Boolean) {
            val end = System.nanoTime() + 15_000_000_000
            while (!predicate() && System.nanoTime() < end) {
                main.idleFor(Duration.ofMillis(25))
                Thread.sleep(12)
            }
            assertTrue("UI transition timed out",predicate())
        }
        fun root() = activity.findViewById<FrameLayout>(android.R.id.content).getChildAt(0) as LinearLayout
        fun menu() = root().getChildAt(1) as? ListView
        fun labels() = menu()?.adapter?.let { a -> (0 until a.count).map { (a.getItem(it) as Row).label } }.orEmpty()
        fun key(code: Int) {
            activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN,code))
            activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP,code))
            main.idle()
        }
        fun choose(label: String) {
            until { label in labels() }
            val list = menu()!!
            list.requestFocus()
            main.idle()
            val position = labels().indexOf(label)
            repeat(labels().size+1) {
                if (list.selectedItemPosition == position) return@repeat
                key(if (list.selectedItemPosition < position) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP)
            }
            assertEquals(position,list.selectedItemPosition)
            key(KeyEvent.KEYCODE_DPAD_CENTER)
        }
        try {
            choose("Enter local server address")
            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            fun field(v: android.view.View): EditText? {
                if (v is EditText) return v
                if (v is android.view.ViewGroup) for (i in 0 until v.childCount) field(v.getChildAt(i))?.let { return it }
                return null
            }
            field(dialog.window!!.decorView)!!.setText("http://127.0.0.1:18123")
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick(); main.idle()
            ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick(); main.idle()
            val shadow = Shadows.shadowOf(activity)
            var authorize: String? = null
            until {
                if (authorize == null) authorize = shadow.nextStartedActivity?.dataString
                authorize != null
            }
            val ha = Transport("http://127.0.0.1:18123")
            val request = Request.Builder().url(authorize!!).build()
            val html = ha.client.newCall(request).execute().use { it.body!!.string() }
            val nonce = Regex("name=\"nonce\" value=\"([^\"]+)\"").find(html)!!.groupValues[1]
            val approval = FormBody.Builder().add("nonce",nonce).build()
            val callback = ha.client.newCall(request.newBuilder().post(approval).build()).execute().use { URI(it.header("Location")!!) }
            Socket("127.0.0.1",callback.port).use {
                it.getOutputStream().write("GET ${callback.rawPath}?${callback.rawQuery} HTTP/1.1\r\nHost: 127.0.0.1:38745\r\n\r\n".toByteArray())
                it.getInputStream().bufferedReader().readLine()
            }
            choose("House"); choose("Overview")
            until { labels().any { it.startsWith("Studio") } }
            assertTrue(labels().contains("Unsupported card · custom:fixture-map"))
            choose("Set as start view"); choose("Dashboards"); choose("Home")
            until { labels().any { it.startsWith("Studio") } }
            choose("Cameras"); choose("Test pattern")
            until { root().getChildAt(0) is androidx.media3.ui.PlayerView }
            val video = root().getChildAt(0) as androidx.media3.ui.PlayerView
            assertTrue(video.player!!.playWhenReady)
            controller.pause()
            assertNull(video.player)
            assertTrue("Cameras" in labels())
            controller.resume()
            choose("Cameras"); choose("Test pattern")
            until { root().getChildAt(0) is androidx.media3.ui.PlayerView }
            val second = root().getChildAt(0) as androidx.media3.ui.PlayerView
            key(KeyEvent.KEYCODE_BACK)
            assertNull(second.player)
            until { "Test pattern" in labels() }
            key(KeyEvent.KEYCODE_BACK)
            until { "House" in labels() }
        } finally { controller.pause().stop().destroy() }
    }
}
