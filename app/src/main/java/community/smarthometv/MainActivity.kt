package community.smarthometv

import android.app.*
import android.content.*
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.*
import androidx.media3.common.*
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.ui.PlayerView
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.Executors

open class MainActivity : Activity() {
    private lateinit var screen: Screen
    protected open fun credentials(): Credentials = Vault(this)
    private lateinit var vault: Credentials
    private lateinit var ha: Transport
    private val worker = Executors.newSingleThreadExecutor()
    private var generation = 0
    private var back: (() -> Unit)? = null
    private var pairing: Pairing? = null
    private var player: ExoPlayer? = null
    private var playerView: PlayerView? = null
    private val cameraHandler by lazy { android.os.Handler(mainLooper) }
    private var cameraScreen = false
    private var foreground = false
    private var access = ""
    private var accessOrigin: String? = null
    private var expires = 0L
    private val prefs get() = navigationFor(this,ha.origin.toString())
    private fun migrateNavigation() {
        val old = getSharedPreferences("navigation",0)
        if (old.all.isEmpty()) return
        val edit = prefs.edit()
        for (name in listOf("startPanel","startView")) old.getString(name,null)?.let { edit.putString(name,it) }
        old.getStringSet("favorites",null)?.let { edit.putStringSet("favorites",it.toSet()) }
        if (edit.commit()) old.edit().clear().commit()
    }
    private fun t(en: String,de: String) = if (resources.configuration.locales[0].language == "de") de else en
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        screen = Screen(this); setContentView(screen.root); vault = credentials()
        val saved = vault.origin
        if (saved == null) {
            getSharedPreferences("navigation",0).edit().clear().apply()
            setup()
        } else { ha = Transport(saved); migrateNavigation(); home() }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_MAIN && vault.origin != null) home()
    }
    private fun page(title: String, rows: List<Row>, parent: (() -> Unit)? = null) {
        generation++
        stopPlayer()
        cameraScreen = false
        back = parent
        screen.root.setPadding(screen.dp(48),screen.dp(24),screen.dp(48),screen.dp(20))
        screen.page(title,rows)
    }
    private fun <T> load(parent: () -> Unit, work: () -> T, done: (T) -> Unit) {
        page("SmartHome TV",listOf(Row(t("Loading…","Wird geladen…"))),parent)
        val stamp = generation
        worker.execute {
            val result = runCatching(work)
            runOnUiThread {
                if (stamp == generation && !isDestroyed) result.fold(done) {
                    page(t("Could not open","Öffnen fehlgeschlagen"),listOf(
                        Row(t("Retry","Erneut versuchen")) { load(parent,work,done) },
                        Row(t("Back","Zurück"),parent), Row(t("Connection settings","Verbindung"),::settings)),parent)
                }
            }
        }
    }
    private fun setup() {
        page("SmartHome TV",listOf(Row(t("Enter local server address","Lokale Serveradresse eingeben")) {
            val field = EditText(this).apply { isSingleLine = true; hint = "https://…"; inputType = 17 }
            AlertDialog.Builder(this).setTitle(t("Home Assistant address","Home-Assistant-Adresse"))
                .setView(field).setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(android.R.string.ok) { _,_ ->
                    val url = field.text.toString().trim()
                    runCatching { require(url.startsWith("http://") || url.startsWith("https://")); Transport(url) }
                        .onSuccess { ha = it; if (ha.origin.isHttps) authorize() else
                            AlertDialog.Builder(this).setMessage(t("Use unencrypted HTTP on this LAN?","Unverschlüsseltes HTTP in diesem LAN verwenden?"))
                                .setPositiveButton(android.R.string.ok) { _,_ -> authorize() }.setNegativeButton(android.R.string.cancel,null).show()
                        }.onFailure { Toast.makeText(this,t("Enter a server origin","Serveradresse ohne Pfad eingeben"),Toast.LENGTH_LONG).show() }
                }.show()
        }))
    }
    private fun authorize() {
        pairing?.close()
        val attempt = Pairing(ha)
        pairing = attempt
        val cancel = { attempt.close(); setup() }
        load(cancel,attempt::begin) { url ->
            page(t("Authorize in browser","Im Browser anmelden"),listOf(Row(t("Cancel","Abbrechen"),cancel)),cancel)
            try { startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url))) }
            catch (_: ActivityNotFoundException) {
                attempt.close()
                page("SmartHome TV",listOf(Row(t("A local browser is required. Back","Ein Browser auf dem TV wird benötigt. Zurück"),::setup)),::setup)
                return@load
            }
            val stamp = generation
            worker.execute {
                val result = runCatching { attempt.use { it.finish() } }
                runOnUiThread {
                    if (generation == stamp && !isDestroyed) result.fold({
                        runCatching { vault.save(ha.origin.toString(),it) }.onSuccess { catalog() }.onFailure { setup() }
                    },{ page(t("Authorization failed","Anmeldung fehlgeschlagen"),listOf(Row(t("Try again","Erneut versuchen"),::setup)),::setup) })
                }
            }
        }
    }
    private fun auth(): String {
        if (accessOrigin != ha.origin.toString() || android.os.SystemClock.elapsedRealtime() >= expires || access.isEmpty()) {
            val token = ha.token(mapOf("grant_type" to "refresh_token","client_id" to CLIENT_ID,"refresh_token" to vault.read(ha.origin.toString())))
            accessOrigin = ha.origin.toString()
            access = token.getString("access_token")
            expires = android.os.SystemClock.elapsedRealtime() + (token.optLong("expires_in",60).coerceIn(1,86400)-15)*1000
        }
        return access
    }
    private fun home() {
        val panel = prefs.getString("startPanel",null)
        val path = prefs.getString("startView",null)
        if (panel == null || path == null) catalog() else open(panel,path)
    }
    private fun catalog() = load(::settings,{ ha.session(auth()) { it.panels() } }) { panels ->
        val favorites = prefs.getStringSet("favorites",emptySet()).orEmpty()
        val rows = panels.entries.sortedWith(compareBy({ it.key !in favorites },{ it.value })).map { (p,title) ->
            Row((if (p in favorites) "★  " else "") + title) { views(p,title) }
        }
        page(t("Dashboards","Dashboards"),rows + listOf(Row(t("Cameras","Kameras"),::cameras),
            Row(t("Home","Start"),::home),Row(t("Connection settings","Verbindung"),::settings)))
    }
    private fun settings() {
        page("SmartHome TV", listOf(Row(t("Forget server and sign out locally","Server vergessen und lokal abmelden")) {
            pairing?.close(); vault.clear(); prefs.edit().clear().commit(); accessOrigin = null; access = ""; expires = 0; setup()
        },Row(t("Back","Zurück")) { if (vault.origin == null) setup() else catalog() }),
            { if (vault.origin == null) setup() else catalog() })
    }
    private fun views(panel: String,title: String) {
        load(::catalog,{ ha.session(auth()) { it.views(panel) } }) { views ->
            page(title,views.map { Row(it.title) { open(panel,it.path) } } + listOf(
                Row(t("Toggle dashboard favorite","Dashboard-Favorit umschalten")) {
                    val set = prefs.getStringSet("favorites",emptySet()).orEmpty().toMutableSet()
                    if (!set.add(panel)) set.remove(panel)
                    prefs.edit().putStringSet("favorites",set).apply(); catalog()
                },Row(t("Home","Start"),::home)),::catalog)
        }
    }
    private fun open(panel: String,path: String) {
        val parent = { views(panel,panel) }
        load(::catalog,{ ha.session(auth()) { session ->
            val view = session.views(panel).first { it.path == path }
            view to session.states()
        } }) { (view,states) ->
            val rows = mutableListOf<Row>()
            fun entity(id: String) {
                val state = states[id] ?: return
                val attrs = state.optJSONObject("attributes")
                val label = attrs?.optString("friendly_name",id) ?: id
                rows += Row("$label   ${state.optString("state")} ${attrs?.optString("unit_of_measurement").orEmpty()}")
            }
            fun card(c: JSONObject,depth: Int) {
                if (depth > 8 || rows.size >= 600) return
                when (val type = c.optString("type")) {
                    "entities","glance" -> {
                        val arr = c.optJSONArray("entities") ?: return
                        for (i in 0 until minOf(arr.length(),600)) entity(arr.optJSONObject(i)?.optString("entity") ?: arr.optString(i))
                    }
                    "entity","tile","sensor" -> entity(c.optString("entity"))
                    "heading" -> rows += Row(c.optString("heading"))
                    "vertical-stack","horizontal-stack","grid" -> c.optJSONArray("cards")?.objects()?.forEach { card(it,depth+1) }
                    else -> rows += Row(t("Unsupported card","Nicht unterstützte Karte") + " · " + type.take(100))
                }
            }
            view.config.optJSONArray("cards")?.objects()?.forEach { card(it,0) }
            view.config.optJSONArray("sections")?.objects()?.forEach { section ->
                section.optJSONArray("cards")?.objects()?.forEach { card(it,0) }
            }
            if (rows.isEmpty()) rows += Row(t("No displayable cards in this view","Keine darstellbaren Karten in dieser Ansicht"))
            rows += Row(t("Set as start view","Als Startansicht festlegen")) {
                prefs.edit().putString("startPanel",panel).putString("startView",path).apply()
                Toast.makeText(this,t("Start view saved","Startansicht gespeichert"),Toast.LENGTH_SHORT).show()
            }
            rows += Row(t("Dashboards","Dashboards"),::catalog)
            rows += Row(t("Cameras","Kameras"),::cameras)
            rows += Row(t("Home","Start"),::home)
            page(view.title,rows,parent)
        }
    }
    private fun cameras() {
        load(::catalog,{ ha.session(auth()) { s -> s.states().filterKeys { it.matches(Regex("camera\\.[a-z0-9_]+")) } } }) { cams ->
            val entries = cams.entries.toList()
            page(t("Cameras","Kameras"),entries.map { (id,state) ->
                Row(state.optJSONObject("attributes")?.optString("friendly_name",id) ?: id) { play(id) }
            } + listOf(Row(t("Home","Start"),::home)),::catalog)
            val stamp = generation
            val preview = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
            screen.root.addView(preview,LinearLayout.LayoutParams(-1,screen.dp(145)))
            val list = screen.root.getChildAt(1) as ListView
            var selected = -1
            val handler = android.os.Handler(mainLooper)
            fun snapshot(pos: Int) {
                selected = pos
                preview.setImageDrawable(null)
                val id = entries.getOrNull(pos)?.key ?: return
                handler.postDelayed({
                    if (stamp == generation && selected == pos && foreground) worker.execute {
                        val bitmap = runCatching {
                            val req = Request.Builder().url(ha.route("/api/camera_proxy/$id?width=512&height=288"))
                                .header("Authorization","Bearer ${auth()}").build()
                            ha.client.newCall(req).execute().use { res ->
                                require(res.isSuccessful)
                                val bytes = requireNotNull(res.body).byteStream().readLimited(2_000_000)
                                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
                                require(bounds.outWidth in 1..8192 && bounds.outHeight in 1..8192)
                                val opts = BitmapFactory.Options().apply { inSampleSize = maxOf(1,bounds.outWidth/512,bounds.outHeight/288) }
                                BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts)
                            }
                        }.getOrNull()
                        runOnUiThread { if (stamp == generation && selected == pos && foreground) preview.setImageBitmap(bitmap) }
                    }
                },180)
            }
            list.onItemSelectedListener = object: AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(p: AdapterView<*>?) = snapshot(-1)
                override fun onItemSelected(p: AdapterView<*>?,v: View?,pos: Int,id: Long) = snapshot(pos)
            }
            snapshot(0)
        }
    }
    private fun play(id: String) {
        if (!foreground) return
        page(t("Camera","Kamera"),emptyList(),::cameras)
        cameraScreen = true
        val stamp = generation
        screen.root.setPadding(0,0,0,0)
        screen.root.removeAllViews()
        val frame = FrameLayout(this).apply { keepScreenOn = true }
        val video = PlayerView(this).apply { useController = false }
        playerView = video
        frame.addView(video,FrameLayout.LayoutParams(-1,-1))
        val warning = TextView(this).apply {
            gravity = android.view.Gravity.CENTER
            textSize = 26f
            setTextColor(android.graphics.Color.WHITE)
            setBackgroundColor(android.graphics.Color.rgb(21,27,32))
            setPadding(screen.dp(24),screen.dp(24),screen.dp(24),screen.dp(24))
        }
        frame.addView(warning,FrameLayout.LayoutParams(-1,-1))
        val badge = TextView(this).apply {
            text = "LIVE"
            textSize = 18f
            setTextColor(android.graphics.Color.WHITE)
            setBackgroundColor(android.graphics.Color.rgb(0,105,66))
            setPadding(screen.dp(12),screen.dp(5),screen.dp(12),screen.dp(5))
            visibility = View.GONE
        }
        frame.addView(badge,FrameLayout.LayoutParams(-2,-2,
            android.view.Gravity.TOP or android.view.Gravity.START).apply {
            setMargins(screen.dp(18),screen.dp(18),0,0)
        })
        screen.root.addView(frame,LinearLayout.LayoutParams(-1,-1))
        val transport = ha
        var retries = 0
        var healthySince: Long? = null
        fun active() = foreground && !isDestroyed && cameraScreen && generation == stamp
        fun now() = android.os.SystemClock.elapsedRealtime()
        fun showStatus(live: Boolean, message: String = "") {
            video.contentDescription = if (live) t("Live camera video","Live-Kamerabild") else null
            badge.visibility = if (live) View.VISIBLE else View.GONE
            warning.visibility = if (live) View.GONE else View.VISIBLE
            if (warning.text.toString() != message) warning.text = message
        }
        val reconnecting = t("Live video interrupted. Reconnecting…","Livebild unterbrochen. Verbindung wird wiederhergestellt…")
        lateinit var connect: () -> Unit
        fun retry() {
            if (!active()) return
            releaseEngine()
            healthySince = null
            showStatus(false,reconnecting)
            val delay = retryDelayMs(retries)
            retries = (retries + 1).coerceAtMost(5)
            cameraHandler.removeCallbacksAndMessages(null)
            cameraHandler.postDelayed({ if (active()) connect() },delay)
        }
        connect = connectAttempt@{
            if (!active()) return@connectAttempt
            showStatus(false,if (retries == 0) t("Connecting to camera…","Kamera wird verbunden…") else reconnecting)
            worker.execute {
                val result = runCatching {
                    require(ha === transport)
                    transport.session(auth()) {
                        require(id in it.states())
                        val response = it.command("camera/stream","entity_id" to id,"format" to "hls") as JSONObject
                        transport.route(response.getString("url")).toString()
                    }
                }
                runOnUiThread {
                    if (!active()) return@runOnUiThread
                    result.fold({ url ->
                        val engine = ExoPlayer.Builder(this).build()
                        player = engine
                        video.player = engine
                        val health = FrameWatchdog(now())
                        engine.setVideoFrameMetadataListener { pts, _, _, _ -> health.frame(pts,now()) }
                        fun check() {
                            if (!active() || player !== engine) return
                            val time = now()
                            when (health.state(time,engine.isPlaying)) {
                                FrameHealth.LIVE -> {
                                    showStatus(true)
                                    val since = healthySince ?: time.also { healthySince = it }
                                    if (time - since >= 30_000L) retries = 0
                                }
                                FrameHealth.WAITING -> {
                                    healthySince = null
                                    showStatus(false,if (health.hasRendered() || retries > 0) reconnecting
                                        else t("Connecting to camera…","Kamera wird verbunden…"))
                                }
                                FrameHealth.STALE -> { retry(); return }
                            }
                            cameraHandler.postDelayed({ check() },1_000L)
                        }
                        engine.addListener(object: Player.Listener {
                            override fun onRenderedFirstFrame() {
                                if (active() && player === engine) {
                                    health.firstRendered(now())
                                }
                            }
                            override fun onPlayerError(error: PlaybackException) {
                                if (active() && player === engine) retry()
                            }
                            override fun onPlaybackStateChanged(state: Int) {
                                if (active() && player === engine && state == Player.STATE_ENDED) retry()
                                else if (active() && player === engine && state == Player.STATE_BUFFERING && health.hasRendered()) {
                                    showStatus(false,reconnecting)
                                }
                            }
                        })
                        try {
                            engine.setMediaSource(HlsMediaSource.Factory(OkHttpDataSource.Factory(transport.client))
                                .createMediaSource(MediaItem.fromUri(url)))
                            engine.prepare()
                            engine.playWhenReady = true
                            if (player === engine) check()
                        } catch (_: Exception) {
                            if (player === engine) retry()
                        }
                    },{ retry() })
                }
            }
        }
        connect()
    }
    override fun onKeyUp(keyCode: Int,event: android.view.KeyEvent): Boolean {
        val engine = player
        if (engine != null && keyCode in listOf(android.view.KeyEvent.KEYCODE_DPAD_CENTER,android.view.KeyEvent.KEYCODE_ENTER)) {
            val choices = engine.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }.flatMap { group ->
                (0 until group.length).filter { group.isTrackSupported(it) }.map { group to it }
            }
            if (choices.size > 1) {
                val labels = listOf(t("Automatic","Automatisch")) + choices.map { (group,index) ->
                    val format = group.getTrackFormat(index)
                    listOfNotNull(format.height.takeIf { it > 0 }?.let { "${it}p" },
                        format.bitrate.takeIf { it > 0 }?.let { "${it/1000} kbps" }).joinToString(" · ")
                        .ifEmpty { t("Track","Spur") + " " + (index+1) }
                }
                AlertDialog.Builder(this).setTitle(t("Stream quality","Streamqualität"))
                    .setItems(labels.toTypedArray()) { _,chosen ->
                        if (player === engine) {
                            val params = engine.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                            if (chosen > 0) {
                                val (group,index) = choices[chosen-1]
                                params.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup,index))
                            }
                            engine.trackSelectionParameters = params.build()
                        }
                    }.show()
            } else Toast.makeText(this,t("One available quality","Eine verfügbare Qualität"),Toast.LENGTH_SHORT).show()
            return true
        }
        return super.onKeyUp(keyCode,event)
    }
    private fun releaseEngine() {
        val old = player ?: return
        player = null
        playerView?.player = null
        old.release()
    }
    private fun stopPlayer() {
        cameraHandler.removeCallbacksAndMessages(null)
        releaseEngine()
        playerView = null
    }
    override fun onResume() { super.onResume(); foreground = true }
    override fun onPause() {
        foreground = false
        if (cameraScreen) { stopPlayer(); page(t("Playback stopped","Wiedergabe beendet"),listOf(Row(t("Cameras","Kameras"),::cameras)),::cameras) }
        super.onPause()
    }
    @Deprecated("TV Back")
    override fun onBackPressed() { back?.invoke() ?: super.onBackPressed() }
    override fun onDestroy() { generation++; pairing?.close(); stopPlayer(); worker.shutdownNow(); super.onDestroy() }
}

internal fun navigationFor(context: Context, origin: String): android.content.SharedPreferences {
    val id = java.util.UUID.nameUUIDFromBytes(origin.toByteArray(Charsets.UTF_8))
    return context.getSharedPreferences("navigation-$id",Context.MODE_PRIVATE)
}
