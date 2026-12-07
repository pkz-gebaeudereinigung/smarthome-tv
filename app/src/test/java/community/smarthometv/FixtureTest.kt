package community.smarthometv

import okhttp3.FormBody
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class FixtureTest {
    private val ha = Transport("http://127.0.0.1:18123")
    @Test fun originBoundary() {
        for (url in listOf("https://example.org/x","//other.local/path","http://127.0.0.1:18124/","http://user@127.0.0.1:18123/"))
            assertTrue(runCatching { ha.route(url) }.isFailure)
        assertTrue(runCatching { Transport("http://8.8.8.8") }.isFailure)
        assertEquals("Origin blocked",runCatching { ha.client.newCall(Request.Builder().url("http://127.0.0.1:18124/key").build()).execute() }.exceptionOrNull()?.message)
    }
    @Test fun pairRefreshReadDashboardAndSelectedCamera() {
        val pool = Executors.newSingleThreadExecutor()
        try {
            val refresh = Pairing(ha).use { pairing ->
                val url = pairing.begin()
                val req = Request.Builder().url(url).build()
                val html = ha.client.newCall(req).execute().use { it.body!!.string() }
                val nonce = Regex("name=\"nonce\" value=\"([^\"]+)\"").find(html)!!.groupValues[1]
                val approval = req.newBuilder().post(FormBody.Builder().add("nonce",nonce).build()).build()
                val callback = ha.client.newCall(approval).execute().use { java.net.URI(it.header("Location")!!) }
                val future = pool.submit<String> { pairing.finish() }
                for ((host,query) in listOf("other.invalid" to callback.rawQuery,
                    "127.0.0.1:38745" to "code=test&state=incorrect",
                    "127.0.0.1:38745" to (callback.rawQuery + "&code=duplicate"))) {
                    Socket("127.0.0.1",callback.port).use { socket ->
                        socket.getOutputStream().write("GET /callback?$query HTTP/1.1\r\nHost: $host\r\n\r\n".toByteArray())
                        assertTrue(socket.getInputStream().bufferedReader().readLine().contains("400"))
                    }
                }
                Socket("127.0.0.1",callback.port).use { s ->
                    s.getOutputStream().write("GET ${callback.rawPath}?${callback.rawQuery} HTTP/1.1\r\nHost: 127.0.0.1:38745\r\n\r\n".toByteArray())
                    assertTrue(s.getInputStream().bufferedReader().readLine().contains("200"))
                }
                future.get(8,TimeUnit.SECONDS)
            }
            val access = ha.token(mapOf("grant_type" to "refresh_token","refresh_token" to refresh,"client_id" to CLIENT_ID)).getString("access_token")
            ha.session(access) { session ->
                assertEquals(setOf("lovelace"),session.panels().keys)
                assertTrue(runCatching { session.views("forbidden") }.isFailure)
                val view = session.views("lovelace").single()
                assertEquals("overview",view.path)
                assertEquals("21",session.states().getValue("sensor.studio").getString("state"))
                assertEquals("custom:fixture-map",view.config.getJSONArray("cards").getJSONObject(1).getString("type"))
                val base = Request.Builder().url(ha.route("/api/camera_proxy/camera.test_pattern"))
                ha.client.newCall(base.build()).execute().use { assertEquals(401,it.code) }
                ha.client.newCall(base.header("Authorization","Bearer $access").build()).execute().use {
                    assertEquals(0xff,it.body!!.byteStream().read())
                }
                val media = session.command("camera/stream","entity_id" to "camera.test_pattern","format" to "hls") as org.json.JSONObject
                val manifest = ha.route(media.getString("url"))
                val playlist = ha.client.newCall(Request.Builder().url(manifest).build()).execute().use { it.body!!.string() }
                assertTrue(playlist.startsWith("#EXTM3U"))
                val segment = playlist.lines().first { it.endsWith(".ts") }
                ha.client.newCall(Request.Builder().url(manifest.resolve(segment)!!).build()).execute().use {
                    assertEquals(0x47,it.body!!.byteStream().read())
                }
            }
        } finally { pool.shutdownNow() }
    }
}
