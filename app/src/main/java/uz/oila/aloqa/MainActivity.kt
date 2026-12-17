package uz.oila.aloqa
import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.speech.tts.TextToSpeech
import android.util.Base64
import android.view.KeyEvent
import android.webkit.*
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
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
    private lateinit var audioManager: AudioManager
    private var sysRingtone: Ringtone? = null

    inner class WebBridge {
        @JavascriptInterface
        fun saveFile(dataUrl: String, fileName: String) {
            try {
                val base64Part = dataUrl.substringAfter(",")
                val bytes = Base64.decode(base64Part, Base64.DEFAULT)
                val mime = dataUrl.substringAfter("data:").substringBefore(";")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                        put(MediaStore.Downloads.MIME_TYPE, mime)
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    }
                    val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    if (uri != null) {
                        contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    }
                } else {
                    val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    java.io.File(dir, fileName).writeBytes(bytes)
                }
                runOnUiThread { Toast.makeText(this@MainActivity, "Saqlandi: $fileName", Toast.LENGTH_LONG).show() }
            } catch (_: Exception) {
                runOnUiThread { Toast.makeText(this@MainActivity, "Saqlashda xato!", Toast.LENGTH_SHORT).show() }
            }
        }

        @JavascriptInterface
        fun pickSystemRingtone(isCall: Boolean) {
            val prefs = getSharedPreferences("oila", MODE_PRIVATE)
            val key = if (isCall) "call_ring_uri" else "msg_ring_uri"
            val curStr = prefs.getString(key, null)
            val curUri = if (curStr != null) Uri.parse(curStr) else RingtoneManager.getDefaultUri(if (isCall) RingtoneManager.TYPE_RINGTONE else RingtoneManager.TYPE_NOTIFICATION)
            val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, if (isCall) RingtoneManager.TYPE_RINGTONE else RingtoneManager.TYPE_NOTIFICATION)
                putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, if (isCall) "Chaqiruv melodiyasi" else "Xabar melodiyasi")
                putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, curUri)
                putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            }
            startActivityForResult(intent, if (isCall) 201 else 202)
        }

        @JavascriptInterface
        fun playSystemSound(isCall: Boolean) {
            stopSystemSound()
            try {
                val prefs = getSharedPreferences("oila", MODE_PRIVATE)
                val key = if (isCall) "call_ring_uri" else "msg_ring_uri"
                val curStr = prefs.getString(key, null)
                val uri = if (curStr != null) Uri.parse(curStr) else RingtoneManager.getDefaultUri(if (isCall) RingtoneManager.TYPE_RINGTONE else RingtoneManager.TYPE_NOTIFICATION)
                sysRingtone = RingtoneManager.getRingtone(applicationContext, uri)
                sysRingtone?.play()
            } catch (_: Exception) {}
        }

        @JavascriptInterface
        fun stopSystemSound() {
            try { sysRingtone?.stop() } catch (_: Exception) {}
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityCompat.requestPermissions(this, arrayOf(
            Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA,
            Manifest.permission.MODIFY_AUDIO_SETTINGS, Manifest.permission.POST_NOTIFICATIONS,
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION
        ), 1)

        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val res = tts?.setLanguage(Locale("uz", "UZ"))
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.language = Locale("tr", "TR")
                }
            }
        }

        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        audioManager.isSpeakerphoneOn = false

        val svc = Intent(this, BgService::class.java)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc) else startService(svc)

        startLocalBridge()

        wv = WebView(this)
        setContentView(wv)
        wv.addJavascriptInterface(WebBridge(), "Android")
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            setGeolocationEnabled(true)
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = true
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(req: PermissionRequest) { req.grant(req.resources) }
            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                callback.invoke(origin, true, false)
            }
            override fun onShowFileChooser(
                webView: WebView?, filePathCallback: ValueCallback<Array<Uri>>?, fileChooserParams: FileChooserParams?
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = filePathCallback
                val intent = Intent(Intent.ACTION_GET_CONTENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }
                startActivityForResult(Intent.createChooser(intent, "Fayl tanlang"), 101)
                return true
            }
            override fun onConsoleMessage(cm: ConsoleMessage): Boolean {
                val msg = cm.message()
                if (msg.startsWith("SET_MY_ID:")) {
                    val id = msg.removePrefix("SET_MY_ID:").trim()
                    getSharedPreferences("oila", MODE_PRIVATE).edit().putString("my_id", id).apply()
                } else if (msg == "CALL_ON") {
                    inCall = true; audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                } else if (msg == "CALL_OFF") {
                    inCall = false; audioManager.isSpeakerphoneOn = false; audioManager.mode = AudioManager.MODE_NORMAL
                } else if (msg == "SPEAKER_ON") {
                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION; audioManager.isSpeakerphoneOn = true
                } else if (msg == "SPEAKER_OFF") {
                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION; audioManager.isSpeakerphoneOn = false
                } else if (msg == "SPEAK_CONNECTED") {
                    tts?.speak("Aloqa ulandi", TextToSpeech.QUEUE_FLUSH, null, "conn")
                }
                return true
            }
        }
        wv.loadUrl("http://" + "localhost:" + port + "/")
        handleIncomingIntent(intent)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                wv.evaluateJavascript("if(typeof goBack==='function') goBack(); else false;") { res ->
                    if (res != "true") moveTaskToBack(true)
                }
            }
        })
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handleIncomingIntent(intent) }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.getBooleanExtra("auto_accept", false) == true) {
            intent.removeExtra("auto_accept")
            Handler(Looper.getMainLooper()).postDelayed({
                wv.evaluateJavascript("if(typeof autoAcceptCall==='function') autoAcceptCall();", null)
            }, 1200)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            wv.evaluateJavascript("if(typeof stopRing==='function') stopRing();", null)
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 101) {
            val res = if (resultCode == Activity.RESULT_OK && data?.data != null) arrayOf(data.data!!) else null
            fileCallback?.onReceiveValue(res); fileCallback = null
        } else if ((requestCode == 201 || requestCode == 202) && resultCode == Activity.RESULT_OK) {
            val uri: Uri? = data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            val key = if (requestCode == 201) "call_ring_uri" else "msg_ring_uri"
            getSharedPreferences("oila", MODE_PRIVATE).edit().putString(key, uri?.toString()).apply()
            Toast.makeText(this, "Melodiya saqlandi!", Toast.LENGTH_SHORT).show()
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
                            val method = parts[0]; val path = parts[1]
                            var len = 0
                            for (h in headerLines) {
                                if (h.lowercase().startsWith("content-length:")) len = h.substringAfter(":").trim().toInt()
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
                                conn.requestMethod = method; conn.connectTimeout = 10000
                                if (method == "POST" || method == "PUT") {
                                    conn.doOutput = true; conn.outputStream.write(bodyBytes)
                                }
                                val code = conn.responseCode
                                val resp = if (code in 200..299) conn.inputStream.readBytes() else ByteArray(0)
                                out.write("HTTP/1.1 $code OK\r\nContent-Type: application/json\r\nContent-Length: ${resp.size}\r\n\r\n".toByteArray())
                                out.write(resp)
                            }
                            out.flush(); sock.close()
                        } catch (_: Exception) { try { sock.close() } catch (_: Exception) {} }
                    }.start()
                }
            } catch (_: Exception) {}
        }.start()
    }

    override fun onResume() { super.onResume(); isForeground = true }
    override fun onPause() { super.onPause(); isForeground = false }
    override fun onDestroy() {
        active = false; tts?.shutdown(); WebBridge().stopSystemSound()
        try { serverSocket?.close() } catch (_: Exception) {}
        super.onDestroy()
    }
}
