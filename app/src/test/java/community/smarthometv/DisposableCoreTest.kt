package community.smarthometv

import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class DisposableCoreTest {
    @Test fun chromiumPairRefreshAndReadYamlView() {
        require(System.getenv("SMARTTV_CORE_QA") == "1")
        val ha = Transport("http://127.0.0.1:18124")
        val refresh = Pairing(ha).use { pairing ->
            val url = pairing.begin()
            val script = File("../qa/core-login.py").canonicalFile
            val browser = ProcessBuilder("python",script.path).redirectError(File("/dev/null")).start()
            val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
            try {
                val exchange = executor.submit<String> { pairing.finish() }
                browser.outputStream.bufferedWriter().use { it.write(url); it.newLine() }
                assertTrue(browser.waitFor(40,TimeUnit.SECONDS))
                assertEquals(0,browser.exitValue())
                exchange.get(15,TimeUnit.SECONDS)
            } finally { browser.destroyForcibly(); pairing.close(); executor.shutdownNow() }
        }
        val access = ha.token(mapOf("grant_type" to "refresh_token", "client_id" to CLIENT_ID,
            "refresh_token" to refresh)).getString("access_token")
        ha.session(access) {
            assertTrue("dashboard-qa" in it.panels())
            assertEquals("qa",it.views("dashboard-qa").single().path)
        }
    }
}
