package cl.redestv.tv

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class Resp(val code: Int, val json: JSONObject?)

class MainActivity : AppCompatActivity() {
    private val ink = Color.parseColor("#14232B")
    private val signal = Color.parseColor("#0F7B8A")
    private val amber = Color.parseColor("#B86E00")
    private var player: ExoPlayer? = null
    private var web: WebView? = null
    private var lastList: JSONObject? = null
    private var lastNotice = ""
    private val prefs by lazy { getSharedPreferences("redestv", MODE_PRIVATE) }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val w = web
                if (w != null && w.canGoBack()) { w.goBack(); return }
                if (player != null || w != null) {
                    stopPlayer(); closeWeb()
                    val l = lastList
                    if (l != null) showList(l, lastNotice) else loadChannels()
                } else finish()
            }
        })
        if (prefs.getString("token", null) != null) loadChannels() else showLogin()
    }

    override fun onStop() { super.onStop(); player?.pause() }
    override fun onDestroy() { super.onDestroy(); stopPlayer(); closeWeb() }

    // ---------- utilidades ----------
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun label(t: String, size: Float = 16f, color: Int = Color.WHITE) =
        TextView(this).apply { text = t; textSize = size; setTextColor(color) }
    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setBackgroundColor(ink); setPadding(dp(20), dp(20), dp(20), dp(20))
    }
    private fun button(t: String, f: () -> Unit) = Button(this).apply {
        text = t; setTextColor(Color.WHITE); setBackgroundColor(signal); setOnClickListener { f() }
    }
    private fun LinearLayout.add(v: View, top: Int = 12) {
        addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) })
    }

    private fun call(path: String, token: String? = null, body: JSONObject? = null): Resp {
        val c = URL(BuildConfig.SERVER_URL + path).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 15000
        if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
        if (body != null) {
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        val code = c.responseCode
        val txt = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }
        return Resp(code, try { JSONObject(txt ?: "") } catch (e: Exception) { null })
    }

    // ---------- pantallas ----------
    private fun showLogin(msg: String = "") {
        val u = EditText(this).apply {
            hint = "Usuario"; setHintTextColor(Color.GRAY); setTextColor(Color.WHITE); setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        val p = EditText(this).apply {
            hint = "Contraseña"; setHintTextColor(Color.GRAY); setTextColor(Color.WHITE); setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val err = label(msg, 14f, Color.parseColor("#FF9C8F"))
        val go = button("Ingresar") {
            val user = u.text.toString().trim(); val pass = p.text.toString()
            err.text = "Conectando..."
            Thread {
                try {
                    val r = call("/api/login", body = JSONObject().put("username", user).put("password", pass))
                    runOnUiThread {
                        if (r.code == 200 && r.json != null) {
                            prefs.edit().putString("token", r.json.getString("token")).apply(); loadChannels()
                        } else err.text = r.json?.optString("error", "No se pudo ingresar") ?: "No se pudo ingresar"
                    }
                } catch (e: Exception) { runOnUiThread { err.text = "Sin conexión con el servidor." } }
            }.start()
        }
        val root = column().apply { gravity = Gravity.CENTER_VERTICAL }
        root.add(label("Redes TV", 30f))
        root.add(label("Ingresa con el usuario y la clave que te entregamos.", 14f, Color.LTGRAY), 4)
        root.add(u, 24); root.add(p); root.add(go, 20); root.add(err, 8)
        setContentView(root)
    }

    private fun showMessage(text: String) {
        val root = column().apply { gravity = Gravity.CENTER_VERTICAL }
        root.add(label(text, 18f))
        root.add(button("Reintentar") { loadChannels() }, 24)
        root.add(button("Cerrar sesión") { logout() }, 8)
        setContentView(root)
    }

    private fun logout() {
        stopPlayer(); prefs.edit().remove("token").apply(); lastList = null; showLogin()
    }

    private fun loadChannels() {
        setContentView(column().apply { add(label("Cargando canales...")) })
        val token = prefs.getString("token", "") ?: ""
        Thread {
            try {
                val r = call("/api/channels", token)
                val n = if (r.code == 200) (call("/api/notice", token).json?.optString("message", "") ?: "") else ""
                runOnUiThread {
                    val j = r.json
                    when {
                        r.code == 200 && j != null -> { lastList = j; lastNotice = n; showList(j, n) }
                        r.code == 401 -> { prefs.edit().remove("token").apply(); showLogin("Tu sesión expiró. Ingresa nuevamente.") }
                        r.code == 403 -> showMessage(j?.optString("error", "Servicio vencido o suspendido.") ?: "Servicio vencido o suspendido.")
                        else -> showMessage("Error del servidor (${r.code}).")
                    }
                }
            } catch (e: Exception) { runOnUiThread { showMessage("Sin conexión con el servidor.") } }
        }.start()
    }

    // ---------- menú de canales (tarjetas, categorías, búsqueda y favoritos) ----------
    private val cardBg = Color.parseColor("#16262E")
    private val lineC = Color.parseColor("#243A44")
    private val soft = Color.parseColor("#8FA3AB")
    private val avatarColors = intArrayOf(Color.parseColor("#0F7B8A"), Color.parseColor("#B86E00"), Color.parseColor("#5B6FD6"),
        Color.parseColor("#2D7A46"), Color.parseColor("#A8436B"), Color.parseColor("#7A5AA6"))
    private val logos = java.util.concurrent.ConcurrentHashMap<String, Bitmap>()
    private var cat = "Todos"
    private var query = ""

    private fun shape(color: Int, r: Int, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(r).toFloat(); if (stroke != 0) setStroke(dp(2), stroke)
    }
    private fun favs(): MutableSet<String> = HashSet(prefs.getStringSet("favs", emptySet()) ?: emptySet())
    private fun initials(n: String): String {
        val w = n.split(" ").filter { it.isNotEmpty() }
        return (if (w.size >= 2) "" + w[0][0] + w[1][0] else n.take(2)).uppercase()
    }

    private fun avatar(ch: JSONObject): View {
        val name = ch.getString("name"); val logo = ch.optString("logo", "")
        val box = FrameLayout(this).apply { background = shape(avatarColors[Math.abs(name.hashCode()) % avatarColors.size], 12) }
        box.addView(TextView(this).apply {
            text = initials(name); textSize = 16f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (logo.startsWith("http")) {
            val iv = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER; setPadding(dp(5), dp(5), dp(5), dp(5))
                background = shape(Color.WHITE, 12); visibility = View.GONE
            }
            val cached = logos[logo]
            if (cached != null) { iv.setImageBitmap(cached); iv.visibility = View.VISIBLE }
            else Thread {
                try {
                    val con = URL(logo).openConnection().apply { connectTimeout = 8000; readTimeout = 8000 }
                    val bmp = BitmapFactory.decodeStream(con.getInputStream())
                    if (bmp != null) { logos[logo] = bmp; runOnUiThread { iv.setImageBitmap(bmp); iv.visibility = View.VISIBLE } }
                } catch (e: Exception) { }
            }.start()
            box.addView(iv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        return box
    }

    private fun card(ch: JSONObject, fav: Boolean, onFav: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(6), dp(12)); isFocusable = true; isClickable = true
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), shape(cardBg, 14, signal))
                addState(intArrayOf(android.R.attr.state_pressed), shape(lineC, 14))
                addState(intArrayOf(), shape(cardBg, 14, lineC))
            }
            setOnClickListener { if (ch.optString("kind", "stream") == "web") openWeb(ch) else play(ch) }
            setOnLongClickListener { onFav(); true }
        }
        row.addView(avatar(ch), LinearLayout.LayoutParams(dp(48), dp(48)))
        val txt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        txt.addView(label(ch.getString("name"), 15f).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
        txt.addView(label(ch.getString("category") + (if (ch.optString("kind", "stream") == "web") " · sitio oficial" else ""), 12f, soft).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        row.addView(txt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(10) })
        row.addView(TextView(this).apply {
            text = if (fav) "★" else "☆"; textSize = 22f
            setTextColor(if (fav) Color.parseColor("#F2B134") else Color.parseColor("#6E8791"))
            setPadding(dp(8), dp(4), dp(8), dp(4)); setOnClickListener { onFav() }
        })
        return row
    }

    private fun showList(j: JSONObject, notice: String) {
        val acc = j.getJSONObject("account"); val arr = j.getJSONArray("channels")
        val all = (0 until arr.length()).map { arr.getJSONObject(it) }
        val cats = listOf("Todos", "★ Favoritos") + all.map { it.getString("category") }.distinct()
        val root = column().apply { setPadding(dp(16), dp(16), dp(16), dp(12)) }

        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val hi = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        hi.addView(label("Hola, " + acc.getString("name"), 22f))
        hi.addView(label("Plan " + acc.getString("plan") + " · vence " + acc.getString("expiry"), 12f, soft))
        head.addView(hi, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(button("Salir") { logout() }.apply { setPadding(dp(16), 0, dp(16), 0); background = shape(cardBg, 10, lineC) })
        root.add(head, 0)
        if (notice.isNotEmpty() && acc.getInt("days_left") <= 5) {
            root.add(label(notice, 14f).apply { background = shape(amber, 10); setPadding(dp(12), dp(10), dp(12), dp(10)) }, 12)
        }

        val search = EditText(this).apply {
            hint = "Buscar canal"; setHintTextColor(Color.parseColor("#6E8791")); setTextColor(Color.WHITE); setSingleLine()
            textSize = 15f; background = shape(cardBg, 12, lineC); setPadding(dp(14), dp(10), dp(14), dp(10)); setText(query)
        }
        root.add(search, 12)
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.add(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) }, 10)

        val grid = GridView(this).apply {
            numColumns = maxOf(2, resources.configuration.screenWidthDp / 190)
            horizontalSpacing = dp(10); verticalSpacing = dp(10); selector = ColorDrawable(Color.TRANSPARENT)
        }
        root.addView(grid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(10) })
        val empty = label("No hay canales para mostrar.", 14f, soft).apply { visibility = View.GONE; gravity = Gravity.CENTER }
        root.add(empty, 16)

        var refresh: () -> Unit = {}
        fun drawChips() {
            chips.removeAllViews()
            for (c in cats) {
                val sel = c == cat
                chips.addView(label(c, 14f, if (sel) Color.WHITE else Color.parseColor("#B9CBD1")).apply {
                    setPadding(dp(14), dp(8), dp(14), dp(8)); isFocusable = true; isClickable = true
                    background = shape(if (sel) signal else cardBg, 20, if (sel) signal else lineC)
                    setOnClickListener { cat = c; drawChips(); refresh() }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(8) })
            }
        }
        refresh = {
            val f = favs(); val q = query.trim().lowercase(); val pos = grid.firstVisiblePosition
            val shown = all.filter { ch ->
                (cat == "Todos" || (cat == "★ Favoritos" && ch.get("id").toString() in f) || ch.getString("category") == cat) &&
                    (q.isEmpty() || ch.getString("name").lowercase().contains(q))
            }
            empty.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
            grid.adapter = object : BaseAdapter() {
                override fun getCount() = shown.size
                override fun getItem(p: Int): Any = shown[p]
                override fun getItemId(p: Int) = p.toLong()
                override fun getView(p: Int, v: View?, parent: ViewGroup): View {
                    val ch = shown[p]; val id = ch.get("id").toString()
                    return card(ch, id in f) {
                        val s = favs(); if (!s.add(id)) s.remove(id)
                        prefs.edit().putStringSet("favs", s).apply(); refresh()
                    }
                }
            }
            grid.setSelection(pos)
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { query = s?.toString() ?: ""; refresh() }
        })
        drawChips(); refresh()
        setContentView(root)
    }

    // ---------- reproductor con selector de calidad ----------
    private val qNames = arrayOf("Automática", "Alta (máxima)", "Media (720p)", "Baja (480p)", "Ahorro (360p)")
    private val qKeys = arrayOf("auto", "alta", "720", "480", "360")
    private fun qIndex() = qKeys.indexOf(prefs.getString("quality", "auto") ?: "auto").coerceAtLeast(0)

    private fun applyQuality(p: ExoPlayer) {
        val b = p.trackSelectionParameters.buildUpon().clearVideoSizeConstraints().setForceHighestSupportedBitrate(false)
        when (qKeys[qIndex()]) {
            "alta" -> b.setForceHighestSupportedBitrate(true)
            "720" -> b.setMaxVideoSize(1280, 720)
            "480" -> b.setMaxVideoSize(854, 480)
            "360" -> b.setMaxVideoSize(640, 360)
        }
        p.trackSelectionParameters = b.build()
    }

    private fun play(ch: JSONObject) {
        stopPlayer()
        val factory = DefaultMediaSourceFactory(
            DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setUserAgent("Mozilla/5.0"))
        // Empieza asumiendo una buena conexión, para no arrancar en baja resolución.
        val meter = DefaultBandwidthMeter.Builder(this).setInitialBitrateEstimate(6_000_000L).build()
        val load = DefaultLoadControl.Builder().setBufferDurationsMs(20000, 60000, 3000, 6000).build()
        val p = ExoPlayer.Builder(this).setMediaSourceFactory(factory).setBandwidthMeter(meter).setLoadControl(load).build()
        player = p
        applyQuality(p)
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                Toast.makeText(this@MainActivity, "No se pudo reproducir " + ch.getString("name"), Toast.LENGTH_LONG).show()
            }
        })
        val v = PlayerView(this).apply { this.player = p; setBackgroundColor(Color.BLACK) }
        val qb = TextView(this).apply {
            text = "⚙ " + qNames[qIndex()]; textSize = 13f; setTextColor(Color.WHITE)
            background = shape(Color.parseColor("#B30E1A20"), 16); setPadding(dp(14), dp(8), dp(14), dp(8))
            isFocusable = true; isClickable = true
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity).setTitle("Calidad de imagen")
                    .setSingleChoiceItems(qNames, qIndex()) { d, i ->
                        prefs.edit().putString("quality", qKeys[i]).apply()
                        applyQuality(p); text = "⚙ " + qNames[i]; d.dismiss()
                    }.show()
            }
        }
        val frame = FrameLayout(this)
        frame.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        frame.addView(qb, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END).apply { topMargin = dp(12); rightMargin = dp(12) })
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(frame)
        p.setMediaItem(MediaItem.fromUri(ch.getString("url"))); p.prepare(); p.playWhenReady = true
    }

    // ---------- canales con enlace oficial: se abre la página de la señal en vivo del propio canal ----------
    private fun closeWeb() { web?.destroy(); web = null }

    private fun openWeb(ch: JSONObject) {
        stopPlayer(); closeWeb()
        val w = WebView(this)
        web = w
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.mediaPlaybackRequiresUserGesture = false
        w.settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        w.webViewClient = WebViewClient()
        val frame = FrameLayout(this)
        val full = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        frame.addView(w, full)
        w.webChromeClient = object : WebChromeClient() {
            private var custom: View? = null
            override fun onShowCustomView(v: View, cb: WebChromeClient.CustomViewCallback) {
                custom = v; frame.addView(v, full); w.visibility = View.GONE
            }
            override fun onHideCustomView() {
                custom?.let { frame.removeView(it) }; custom = null; w.visibility = View.VISIBLE
            }
        }
        val close = TextView(this).apply {
            text = "✕ Volver"; textSize = 13f; setTextColor(Color.WHITE)
            background = shape(Color.parseColor("#B30E1A20"), 16); setPadding(dp(14), dp(8), dp(14), dp(8))
            isFocusable = true; isClickable = true
            setOnClickListener {
                closeWeb(); val l = lastList
                if (l != null) showList(l, lastNotice) else loadChannels()
            }
        }
        frame.addView(close, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.START).apply { bottomMargin = dp(12); leftMargin = dp(12) })
        setContentView(frame)
        w.loadUrl(ch.getString("url"))
    }

    private fun stopPlayer() {
        player?.release(); player = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}
