package uz.oila.aloqa
import android.app.*
import android.content.*
import android.os.*
import androidx.core.app.NotificationCompat
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

class BgService : Service() {
    private var running = true
    private var lastAlertTime = 0L
    private val dbUrl = "https://" + "oila-aloqa" + "-default-rtdb." + "firebaseio.com"

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannels()
        val openIntent = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notif = NotificationCompat.Builder(this, "bg_ch")
            .setContentTitle("Oilaviy Aloqa")
            .setContentText("Fonda onlayn ishlamoqda")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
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
                        if (conn.responseCode == 200) {
                            val txt = conn.inputStream.bufferedReader().readText()
                            if (txt.isNotEmpty() && txt != "null") {
                                var isCall = false
                                var sender = ""
                                var preview = ""
                                try {
                                    val j = JSONObject(txt)
                                    val keys = j.keys()
                                    while (keys.hasNext()) {
                                        val item = j.getJSONObject(keys.next())
                                        val tp = item.optString("tp")
                                        val sn = item.optString("sn").ifEmpty { item.optString("f") }
                                        if (tp == "offer") {
                                            isCall = true; sender = sn
                                            preview = if (item.optBoolean("vid")) "📹 Kiruvchi video qongiroq" else "📞 Kiruvchi ovozli qongiroq"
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
                                if (preview.isNotEmpty() && (now - lastAlertTime > 5000)) {
                                    lastAlertTime = now
                                    alertCall(
                                        if (sender.isNotEmpty()) sender else "Oilaviy Aloqa",
                                        preview,
                                        isCall,
                                        sender
                                    )
                                }
                            }
                        }
                    } catch (_: Exception) {}
                }
                Thread.sleep(2200)
            }
        }.start()
        return START_STICKY
    }

    private fun alertCall(title: String, msg: String, isCall: Boolean, callerId: String) {
        if (MainActivity.inCall) return
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(this, 2, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = NotificationCompat.Builder(this, if (isCall) "call_ch" else "msg_ch")
            .setContentTitle(title)
            .setContentText(msg)
            .setStyle(NotificationCompat.BigTextStyle().bigText(msg))
            .setSmallIcon(if (isCall) android.R.drawable.sym_call_incoming else android.R.drawable.sym_action_chat)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(if (isCall) NotificationCompat.CATEGORY_CALL else NotificationCompat.CATEGORY_MESSAGE)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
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
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(2, b.build())
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel("bg_ch", "Fon xizmati", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel("msg_ch", "Xabarlar", NotificationManager.IMPORTANCE_HIGH))
            nm.createNotificationChannel(NotificationChannel("call_ch", "Qongiroqlar", NotificationManager.IMPORTANCE_HIGH))
        }
    }

    override fun onDestroy() { running = false; super.onDestroy() }
    override fun onBind(intent: Intent?): IBinder? = null
}
