package community.smarthometv

import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private fun lan(address: InetAddress) = address.isSiteLocalAddress || address.isLoopbackAddress ||
    address.isLinkLocalAddress || (address.address.size == 16 && (address.address[0].toInt() and 254) == 252)

class Transport(raw: String) {
    val origin = raw.trim().toHttpUrl()
    init {
        if (origin.host.contains(':') || origin.host.matches(Regex("[0-9.]+"))) require(lan(InetAddress.getByName(origin.host)))
        require(origin.username.isEmpty() && origin.password.isEmpty() && origin.encodedPath == "/" &&
            origin.query == null && origin.fragment == null)
    }
    fun local(url: HttpUrl) = url.scheme == origin.scheme && url.host == origin.host &&
        url.port == origin.port && url.username.isEmpty() && url.password.isEmpty()
    val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
        .followRedirects(false).followSslRedirects(false)
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
            val host = hostname
            if (host != origin.host) throw java.net.UnknownHostException()
            return InetAddress.getAllByName(host).toList().also { addresses ->
                if (addresses.isEmpty() || addresses.any { !lan(it) }) throw java.net.UnknownHostException()
            }
            }
        })
        .addInterceptor { chain ->
            if (!local(chain.request().url)) throw IOException("Origin blocked")
            chain.proceed(chain.request())
        }.connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).build()

    fun route(path: String) = requireNotNull(origin.resolve(path)).also { require(local(it)) }
    fun token(fields: Map<String,String>): JSONObject {
        val form = FormBody.Builder().apply { fields.forEach { (k,v) -> add(k,v) } }.build()
        val req = Request.Builder().url(route("/auth/token")).post(form).build()
        return client.newCall(req).execute().use {
            if (!it.isSuccessful) throw IOException("Authorization failed")
            JSONObject(String(requireNotNull(it.body).byteStream().readLimited(64 * 1024), Charsets.UTF_8))
        }
    }

    fun <T> session(access: String, block: (Session) -> T): T {
        val events = ArrayBlockingQueue<String>(8)
        val failed = AtomicBoolean()
        val socket = client.newWebSocket(Request.Builder().url(route("/api/websocket")).build(),
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (text.length > 4_000_000 || !events.offer(text)) {
                        failed.set(true)
                        webSocket.cancel()
                    }
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    failed.set(true)
                    events.offer("")
                }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { events.offer("") }
            })
        fun receive(): JSONObject {
            val msg = events.poll(12, TimeUnit.SECONDS)
            if (failed.get() || msg.isNullOrEmpty()) throw IOException("Connection lost")
            return JSONObject(msg)
        }
        try {
            val hello = receive()
            require(hello.getString("type") == "auth_required")
            require(socket.send(JSONObject().put("type","auth").put("access_token",access).toString()))
            require(receive().getString("type") == "auth_ok")
            return block(Session(socket, ::receive))
        } finally { socket.cancel() }
    }
}

fun java.io.InputStream.readLimited(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val n = read(buffer)
        if (n < 0) return out.toByteArray()
        require(out.size() + n <= limit)
        out.write(buffer, 0, n)
    }
}

class Session(private val socket: WebSocket, private val receive: () -> JSONObject) {
    private var id = 0
    fun command(type: String, vararg fields: Pair<String,Any>): Any {
        val msg = JSONObject().put("id",++id).put("type",type)
        fields.forEach { (k,v) -> msg.put(k,v) }
        require(socket.send(msg.toString()))
        val res = receive()
        require(res.getString("type") == "result" && res.getInt("id") == id && res.getBoolean("success"))
        return res.get("result")
    }
    fun panels(): Map<String,String> {
        val raw = command("get_panels") as JSONObject
        return raw.keys().asSequence().filter { it.matches(Regex("[a-z0-9_-]{1,128}")) }
            .filter { raw.optJSONObject(it)?.optString("component_name") == "lovelace" }
            .associateWith { raw.getJSONObject(it).optString("title").takeUnless { t -> t.isBlank() || t == "null" } ?: it }
    }
    fun views(panel: String): List<ViewSpec> {
        require(panel in panels())
        val config = (if (panel == "lovelace") command("lovelace/config")
            else command("lovelace/config","url_path" to panel)) as JSONObject
        val user = (command("auth/current_user") as JSONObject).getString("id")
        return config.getJSONArray("views").objects().mapIndexedNotNull { index, view ->
            if (view.has("visible") && view.opt("visible") != true &&
                view.optJSONArray("visible")?.objects()?.none { it.optString("user") == user } != false) null
            else ViewSpec(view.optString("path",index.toString()),view.optString("title", (index+1).toString()),view)
        }
    }
    fun states() = (command("get_states") as JSONArray).objects().associateBy { it.getString("entity_id") }
}
data class ViewSpec(val path: String,val title: String,val config: JSONObject)
fun JSONArray.objects() = (0 until length()).mapNotNull { optJSONObject(it) }
