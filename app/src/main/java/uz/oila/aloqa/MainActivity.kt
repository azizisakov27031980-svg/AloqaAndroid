package uz.oila.aloqa
import android.Manifest
import android.app.Activity
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.*
import android.speech.tts.TextToSpeech
import android.webkit.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import java.io.DataInputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URL
import java.util.Locale

class MainActivity : AppCompatActivity() {
    companion object {
        var isForeground = false
        var inCall = false
        private var serverSocket: ServerSocket? = null
    }
    private lateinit var wv: WebView
    private var active = true
    private val dbUrl = "https://" + "oila-aloqa" + "-default-rtdb." + "firebaseio.com"
    private val port = 18765
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var tts: TextToSpeech? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityCompat.requestPermissions(this, arrayOf(
            Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA,
            Manifest.permission.MODIFY_AUDIO_SETTINGS, Manifest.permission.POST_NOTIFICATIONS
        ), 1)

        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale("uz", "UZ")
            }
        }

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
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = true
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(req: PermissionRequest) { req.grant(req.resources) }
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = filePathCallback
                val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                startActivityForResult(Intent.createChooser(intent, "Fayl tanlang"), 101)
                return true
            }
            override fun onConsoleMessage(cm: ConsoleMessage): Boolean {
                val msg = cm.message()
                if (msg.startsWith("SET_MY_ID:")) {
                    val id = msg.removePrefix("SET_MY_ID:").trim()
                    getSharedPreferences("oila", MODE_PRIVATE).edit().putString("my_id", id).apply()
                } else if (msg == "CALL_ON") {
                    inCall = true
                } else if (msg == "CALL_OFF") {
                    inCall = false
                } else if (msg == "SPEAK_CONNECTED") {
                    tts?.speak("Aloqa ulandi", TextToSpeech.QUEUE_FLUSH, null, "conn")
                }
                return true
            }
        }
        wv.loadUrl("http://" + "localhost:" + port + "/")
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 101) {
            val res = if (resultCode == Activity.RESULT_OK && data?.data != null) arrayOf(data.data!!) else null
            fileCallback?.onReceiveValue(res)
            fileCallback = null
        }
    }

    private fun startLocalBridge() {
        try { serverSocket?.close() } catch (_: Exception) {}
        Thread {
            try {
                val server = ServerSocket()
                server.reuseAddress = true
                server.bind(InetSocketAddress("127.0.0.1", port))
                serverSocket = server
                while (active && !server.isClosed) {
                    val sock = server.accept()
                    Thread {
                        try {
                            val rawIn = DataInputStream(sock.getInputStream())
                            val headerLines = mutableListOf<String>()
                            while (true) {
                                val line = rawIn.readLine() ?: break
                                if (line.isEmpty()) break
                                headerLines.add(line)
                            }
                            if (headerLines.isEmpty()) return@Thread
                            val parts = headerLines[0].split(" ")
                            val method = parts[0]
                            val path = parts[1]
                            var len = 0
                            for (h in headerLines) {
                                if (h.lowercase().startsWith("content-length:")) {
                                    len = h.substringAfter(":").trim().toInt()
                                }
                            }
                            val bodyBytes = ByteArray(len)
                            if (len > 0) rawIn.readFully(bodyBytes)

                            val out = sock.getOutputStream()
                            if (method == "GET" && (path == "/" || path == "/ui.html")) {
                                val html = assets.open("ui.html").readBytes()
                                out.write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${html.size}\r\n\r\n".toByteArray())
                                out.write(html)
                            } else {
                                val conn = URL(dbUrl + path).openConnection() as HttpURLConnection
                                conn.requestMethod = method
                                conn.connectTimeout = 10000
                                if (method == "POST") {
                                    conn.doOutput = true
                                    conn.outputStream.write(bodyBytes)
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
    override fun onDestroy() {
        active = false
        tts?.shutdown()
        try { serverSocket?.close() } catch (_: Exception) {}
        super.onDestroy()
    }
}
