package uz.oila.aloqa
import android.app.*
import android.content.*
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.*
import androidx.core.app.NotificationCompat
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

class BgService : Service() {
    private var running = true
    private var lastAlertTime = 0L
    private val dbUrl = "https://" + "oila-aloqa" + "-default-rtdb." + "firebaseio.com"
    private var bgRing: Ringtone? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannels()
        val openIntent = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notif = NotificationCompat.Builder(this, "bg_ch")
            .setContentTitle("Oilaviy Aloqa")
            .setContentText("Fonda onlayn ishlamoqda")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .build()
        startForeground(1, notif)

        Thread {
            while (running) {
                val myId = getSharedPreferences("oila", MODE_PRIVATE).getString("my_id", "") ?: ""
                if (myId.isNotEmpty() && !MainActivity.isForeground && !MainActivity.inCall) {
                    try {
                        val conn = URL("$dbUrl/inbox/$myId.json").openConnection() as HttpURLConnection
                        conn.connectTimeout = 5000
                        conn.readTimeout = 5000
                        if (conn.responseCode == 200) {
                            val txt = conn.inputStream.bufferedReader().readText()
                            if (txt.isNotEmpty() && txt != "null") {
                                var isCall = false
                                var sender = ""
                                var callerNum = ""
                                var preview = ""
                                try {
                                    val j = JSONObject(txt)
                                    val keys = j.keys()
                                    while (keys.hasNext()) {
                                        val item = j.getJSONObject(keys.next())
                                        val tp = item.optString("tp")
                                        val fNum = item.optString("f")
                                        val sn = item.optString("sn").ifEmpty { fNum }
                                        if (tp == "offer") {
                                            isCall = true; sender = sn; callerNum = fNum.replace("+", "")
                                            preview = if (item.optBoolean("vid")) "📹 Kiruvchi video qongiroq" else "📞 Kiruvchi ovozli qongiroq"
                                        } else if (tp == "end") {
                                            stopBgRing()
                                            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).cancel(2)
                                        } else if (tp == "msg") {
                                            sender = sn; preview = item.optString("tx")
                                        } else if (tp == "img") {
                                            sender = sn; preview = "📷 Rasm yubordi"
                                        } else if (tp == "aud") {
                                            sender = sn; preview = "🎤 Ovozli xabar"
                                        } else if (tp == "file") {
                                            sender = sn; preview = "📎 Fayl: " + item.optString("fn")
                                        } else if (tp == "loc") {
                                            sender = sn; preview = "📍 Joylashuv yubordi"
                                        } else if (tp == "rem") {
                                            sender = sn; preview = "⏰ Eslatma: " + item.optString("tx")
                                        }
                                    }
                                } catch (_: Exception) {}

                                val now = System.currentTimeMillis()
                                if (preview.isNotEmpty() && (now - lastAlertTime > 4500)) {
                                    lastAlertTime = now
                                    if (isCall) playBgRing()
                                    alertCall(
                                        if (sender.isNotEmpty()) sender else "Oilaviy Aloqa",
                                        preview,
                                        isCall,
                                        callerNum
                                    )
                                }
                            } else {
                                stopBgRing()
                            }
                        }
                    } catch (_: Exception) {}
                } else {
                    stopBgRing()
                }
                Thread.sleep(2000)
            }
        }.start()
        return START_STICKY
    }

    private fun playBgRing() {
        try {
            if (bgRing?.isPlaying == true) return
            val prefs = getSharedPreferences("oila", MODE_PRIVATE)
            val curStr = prefs.getString("call_ring_uri", null)
            val uri = if (curStr != null) android.net.Uri.parse(curStr) else RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            bgRing = RingtoneManager.getRingtone(applicationContext, uri)
            if (Build.VERSION.SDK_INT >= 28) bgRing?.isLooping = true
            bgRing?.play()
        } catch (_: Exception) {}
    }

    private fun stopBgRing() {
        try { bgRing?.stop() } catch (_: Exception) {}
    }

    private fun alertCall(title: String, msg: String, isCall: Boolean, callerId: String) {
        if (MainActivity.inCall) return
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(this, 2, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val chId = if (isCall) "call_ch_v3" else "msg_ch_v3"
        val b = NotificationCompat.Builder(this, chId)
            .setContentTitle(title)
            .setContentText(msg)
            .setStyle(NotificationCompat.BigTextStyle().bigText(msg))
            .setSmallIcon(if (isCall) android.R.drawable.sym_call_incoming else android.R.drawable.sym_action_chat)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(if (isCall) NotificationCompat.CATEGORY_CALL else NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(!isCall)
            .setOngoing(isCall)
            .setContentIntent(pi)

        if (isCall) {
            val accIntent = Intent(this, CallActionReceiver::class.java).apply { action = "ACTION_ACCEPT"; putExtra("caller_id", callerId) }
            val rejIntent = Intent(this, CallActionReceiver::class.java).apply { action = "ACTION_REJECT"; putExtra("caller_id", callerId) }
            val accPi = PendingIntent.getBroadcast(this, 3, accIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val rejPi = PendingIntent.getBroadcast(this, 4, rejIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            b.addAction(android.R.drawable.ic_menu_call, "✅ Javob", accPi)
            b.addAction(android.R.drawable.ic_menu_close_clear_cancel, "❌ Rad etish", rejPi)
            b.setFullScreenIntent(pi, true)
        }
        val built = b.build()
        if (isCall) built.flags = built.flags or Notification.FLAG_INSISTENT or Notification.FLAG_NO_CLEAR
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(2, built)
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel("bg_ch", "Fon xizmati", NotificationManager.IMPORTANCE_LOW))
            val msgCh = NotificationChannel("msg_ch_v3", "Yangi xabarlar", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) }
            val callCh = NotificationChannel("call_ch_v3", "Kiruvchi qongiroqlar", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true); lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(msgCh)
            nm.createNotificationChannel(callCh)
        }
    }

    override fun onDestroy() { running = false; stopBgRing(); super.onDestroy() }
    override fun onBind(intent: Intent?): IBinder? = null
}
