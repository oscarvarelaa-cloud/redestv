package cl.redestv.tv

import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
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
    private var lastList: JSONObject? = null
    private var lastNotice = ""
    private val prefs by lazy { getSharedPreferences("redestv", MODE_PRIVATE) }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (player != null) {
                    stopPlayer()
                    val l = lastList
                    if (l != null) showList(l, lastNotice) else loadChannels()
                } else finish()
            }
        })
        if (prefs.getString("token", null) != null) loadChannels() else showLogin()
    }

    override fun onStop() { super.onStop(); player?.pause() }
    override fun onDestroy() { super.onDestroy(); stopPlayer() }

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

    private fun showList(j: JSONObject, notice: String) {
        val acc = j.getJSONObject("account"); val arr = j.getJSONArray("channels")
        val items = (0 until arr.length()).map { arr.getJSONObject(it) }
        val root = column()
        root.add(label("Hola, " + acc.getString("name"), 22f), 0)
        root.add(label("Plan " + acc.getString("plan") + " · vence " + acc.getString("expiry"), 13f, Color.LTGRAY), 2)
        if (notice.isNotEmpty() && acc.getInt("days_left") <= 5) {
            root.add(label(notice, 14f).apply { setBackgroundColor(amber); setPadding(dp(12), dp(10), dp(12), dp(10)) }, 12)
        }
        val list = ListView(this)
        list.adapter = object : ArrayAdapter<JSONObject>(this@MainActivity, android.R.layout.simple_list_item_2, android.R.id.text1, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = super.getView(position, convertView, parent)
                row.findViewById<TextView>(android.R.id.text1).apply { text = items[position].getString("name"); setTextColor(Color.WHITE) }
                row.findViewById<TextView>(android.R.id.text2).apply { text = items[position].getString("category"); setTextColor(Color.LTGRAY) }
                return row
            }
        }
        list.setOnItemClickListener { _, _, i, _ -> play(items[i]) }
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(8) })
        root.add(button("Salir") { logout() }, 8)
        setContentView(root)
    }

    private fun play(ch: JSONObject) {
        stopPlayer()
        val factory = DefaultMediaSourceFactory(
            DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setUserAgent("Mozilla/5.0"))
        val p = ExoPlayer.Builder(this).setMediaSourceFactory(factory).build()
        player = p
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                Toast.makeText(this@MainActivity, "No se pudo reproducir " + ch.getString("name"), Toast.LENGTH_LONG).show()
            }
        })
        val v = PlayerView(this).apply { this.player = p; setBackgroundColor(Color.BLACK) }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(v)
        p.setMediaItem(MediaItem.fromUri(ch.getString("url"))); p.prepare(); p.playWhenReady = true
    }

    private fun stopPlayer() {
        player?.release(); player = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}
