package uz.oila.aloqa
import android.Manifest
import android.content.Intent
import android.os.*
import android.webkit.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

class MainActivity : AppCompatActivity() {
    companion object { var isForeground = false }
    private lateinit var wv: WebView
    private var active = true
    private val dbUrl = "https://" + "oila-aloqa-default-rtdb" + ".firebaseio.com"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityCompat.requestPermissions(this, arrayOf(
            Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS
        ), 1)

        val svc = Intent(this, BgService::class.java)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc) else startService(svc)

        wv = WebView(this)
        setContentView(wv)
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = true
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(req: PermissionRequest) { req.grant(req.resources) }
            override fun onConsoleMessage(cm: ConsoleMessage): Boolean {
                val msg = cm.message()
                if (msg.startsWith("SET_MY_ID:")) {
                    val id = msg.removePrefix("SET_MY_ID:").trim()
                    getSharedPreferences("oila", MODE_PRIVATE).edit().putString("my_id", id).apply()
                } else if (msg.startsWith("SEND_SIG:")) {
                    sendFirebase(msg.removePrefix("SEND_SIG:").trim())
                }
                return true
            }
        }
        wv.loadUrl("file:///android_asset/ui.html")
        startPoll()
    }

    private fun sendFirebase(raw: String) {
        Thread {
            try {
                val obj = JSONObject(raw)
                val to = obj.optString("to", "")
                obj.remove("to")
                if (to.isNotEmpty()) {
                    val conn = URL("$dbUrl/inbox/$to.json").openConnection() as HttpURLConnection
                    conn.requestMethod = "POST"
                    conn.doOutput = true
                    conn.outputStream.write(obj.toString().toByteArray())
                    conn.responseCode
                }
            } catch (_: Exception) {}
        }.start()
    }

    private fun startPoll() {
        Thread {
            while (active) {
                val myId = getSharedPreferences("oila", MODE_PRIVATE).getString("my_id", "") ?: ""
                if (myId.isNotEmpty()) {
                    try {
                        val conn = URL("$dbUrl/inbox/$myId.json").openConnection() as HttpURLConnection
                        conn.connectTimeout = 5000
                        if (conn.responseCode == 200) {
                            runOnUiThread { wv.evaluateJavascript("setNetStatus(true);", null) }
                            val txt = conn.inputStream.bufferedReader().readText()
                            if (txt != "null" && txt.isNotEmpty()) {
                                val del = URL("$dbUrl/inbox/$myId.json").openConnection() as HttpURLConnection
                                del.requestMethod = "DELETE"; del.responseCode
                                val json = JSONObject(txt)
                                val keys = json.keys()
                                while (keys.hasNext()) {
                                    val item = json.getJSONObject(keys.next()).toString()
                                    val safe = JSONObject.quote(item)
                                    runOnUiThread { wv.evaluateJavascript("onIncomingData($safe);", null) }
                                }
                            }
                        } else { runOnUiThread { wv.evaluateJavascript("setNetStatus(false);", null) } }
                    } catch (_: Exception) { runOnUiThread { wv.evaluateJavascript("setNetStatus(false);", null) } }
                }
                Thread.sleep(1200)
            }
        }.start()
    }

    override fun onResume() { super.onResume(); isForeground = true }
    override fun onPause() { super.onPause(); isForeground = false }
    override fun onDestroy() { active = false; super.onDestroy() }
}
