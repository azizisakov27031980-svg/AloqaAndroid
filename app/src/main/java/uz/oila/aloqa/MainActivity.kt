package uz.oila.aloqa
import android.Manifest
import android.content.Intent
import android.media.AudioManager
import android.os.*
import android.webkit.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL

class MainActivity : AppCompatActivity() {
    companion object { var isForeground = false }
    private lateinit var wv: WebView
    private var active = true
    private val dbUrl = "https://" + "oila-aloqa" + "-default-rtdb." + "firebaseio.com"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityCompat.requestPermissions(this, arrayOf(
            Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA,
            Manifest.permission.MODIFY_AUDIO_SETTINGS, Manifest.permission.POST_NOTIFICATIONS
        ), 1)

        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        am.isSpeakerphoneOn = true

        val svc = Intent(this, BgService::class.java)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc) else startService(svc)

        startLocalBridge()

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
                }
                return true
            }
        }
        wv.loadUrl("http://localhost:18765/")
    }

    private fun startLocalBridge() {
        Thread {
            try {
                val server = ServerSocket(18765)
                while (active) {
                    val sock = server.accept()
                    Thread {
                        try {
                            val inp = sock.getInputStream().bufferedReader()
                            val first = inp.readLine() ?: return@Thread
                            val parts = first.split(" ")
                            val method = parts[0]
                            val path = parts[1]
                            var len = 0
                            var line: String?
                            while (inp.readLine().also { line = it } != null && line!!.isNotEmpty()) {
                                if (line!!.lowercase().startsWith("content-length:")) {
                                    len = line!!.substringAfter(":").trim().toInt()
                                }
                            }
                            val body = if (len > 0) {
                                val buf = CharArray(len)
                                var read = 0
                                while (read < len) {
                                    val r = inp.read(buf, read, len - read)
                                    if (r == -1) break
                                    read += r
                                }
                                String(buf, 0, read)
                            } else ""

                            val out = sock.getOutputStream()
                            if (method == "GET" && (path == "/" || path == "/ui.html")) {
                                val html = assets.open("ui.html").readBytes()
                                out.write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${html.size}\r\n\r\n".toByteArray())
                                out.write(html)
                            } else {
                                val conn = URL(dbUrl + path).openConnection() as HttpURLConnection
                                conn.requestMethod = method
                                conn.connectTimeout = 5000
                                if (method == "POST") {
                                    conn.doOutput = true
                                    conn.outputStream.write(body.toByteArray(Charsets.UTF_8))
                                }
                                val code = conn.responseCode
                                val resp = if (code in 200..299) conn.inputStream.readBytes() else ByteArray(0)
                                out.write("HTTP/1.1 $code OK\r\nContent-Type: application/json\r\nContent-Length: ${resp.size}\r\n\r\n".toByteArray())
                                out.write(resp)
                            }
                            out.flush()
                            sock.close()
                        } catch (_: Exception) { try { sock.close() } catch (_: Exception) {} }
                    }.start()
                }
            } catch (_: Exception) {}
        }.start()
    }

    override fun onResume() { super.onResume(); isForeground = true }
    override fun onPause() { super.onPause(); isForeground = false }
    override fun onDestroy() { active = false; super.onDestroy() }
}
