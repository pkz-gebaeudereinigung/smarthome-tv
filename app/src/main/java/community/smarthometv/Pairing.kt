package community.smarthometv

import java.util.Base64
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.security.SecureRandom

private const val PORT = 38745
const val CLIENT_ID = "http://127.0.0.1:38745/"
private const val CALLBACK = "${CLIENT_ID}callback"
private fun encode(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
private fun random() = encode(ByteArray(32).also { SecureRandom().nextBytes(it) })

class Pairing(private val ha: Transport) : Closeable {
    private val listener = ServerSocket()
    private val state = random()
    private val verifier = random()
    fun begin(): String {
        val request = Request.Builder().url(ha.route("/.well-known/oauth-authorization-server")).build()
        ha.client.newCall(request).execute().use {
            require(it.isSuccessful)
            val metadata = JSONObject(String(requireNotNull(it.body).byteStream().readLimited(65536),Charsets.UTF_8))
            val methods = metadata.getJSONArray("code_challenge_methods_supported")
            require((0 until methods.length()).any { i -> methods.optString(i) == "S256" })
        }
        listener.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"),PORT))
        listener.soTimeout = 180000
        return ha.route("/auth/authorize").newBuilder().addQueryParameter("client_id",CLIENT_ID)
            .addQueryParameter("redirect_uri",CALLBACK).addQueryParameter("state",state)
            .addQueryParameter("code_challenge_method","S256")
            .addQueryParameter("code_challenge",encode(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray())))
            .build().toString()
    }
    fun finish(): String {
        val deadline = System.nanoTime() + 180_000_000_000L
        var code: String? = null
        while (code == null) {
            val remaining = (deadline - System.nanoTime()) / 1_000_000
            if (remaining <= 0) throw java.net.SocketTimeoutException()
            listener.soTimeout = remaining.toInt()
            listener.accept().use { peer ->
                val localDeadline = minOf(deadline, System.nanoTime() + 2_000_000_000L)
                val input = peer.getInputStream().buffered()
                val header = StringBuilder()
                try {
                    while (!header.endsWith("\r\n\r\n") && header.length < 12288) {
                        val left = (localDeadline - System.nanoTime()) / 1_000_000
                        if (left <= 0) break
                        peer.soTimeout = left.toInt()
                        val ch = input.read()
                        if (ch < 0) break
                        header.append(ch.toChar())
                    }
                    if (header.endsWith("\r\n\r\n")) code = callbackCode(header.toString())
                    val status = if (code == null) "400 Bad Request" else "200 OK"
                    val body = if (code == null) "" else "SmartHome TV - Press Back / Zurueck."
                    peer.getOutputStream().write(("HTTP/1.1 $status\r\nConnection: close\r\nCache-Control: no-store\r\n"+
                        "Referrer-Policy: no-referrer\r\nContent-Type: text/plain; charset=utf-8\r\n\r\n$body").toByteArray())
                } catch (_: java.io.IOException) {
                    // A disconnected browser or incomplete request does not consume the pending attempt.
                }
            }
        }
        return ha.token(mapOf("grant_type" to "authorization_code","client_id" to CLIENT_ID,
            "code" to requireNotNull(code),"code_verifier" to verifier)).getString("refresh_token")
    }
    private fun callbackCode(header: String): String? {
        val lines = header.split("\r\n")
        val hosts = lines.drop(1).filter { it.substringBefore(':').equals("Host",true) }
        if (hosts.size != 1 || hosts.single().substringAfter(':').trim() != "127.0.0.1:$PORT") return null
        val parts = lines.first().split(' ')
        if (parts.size != 3 || parts[0] != "GET" || parts[2] != "HTTP/1.1" ||
            !parts[1].startsWith("/callback?") || '#' in parts[1]) return null
        val url = (CLIENT_ID.dropLast(1) + parts[1]).toHttpUrlOrNull() ?: return null
        if (url.queryParameterValues("state") != listOf(state)) return null
        return url.queryParameterValues("code").singleOrNull()?.takeIf { it.isNotBlank() }
    }
    override fun close() = listener.close()
}
