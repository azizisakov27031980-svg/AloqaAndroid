package uz.oila.aloqa
import android.app.*
import android.content.*
import android.os.*
import androidx.core.app.NotificationCompat
import java.net.HttpURLConnection
import java.net.URL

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
                            val hasOffer = txt.contains("\"offer\"")
                            val hasMsg = txt.contains("\"msg\"") || txt.contains("\"img\"") || txt.contains("\"aud\"") || txt.contains("\"file\"")
                            val now = System.currentTimeMillis()
                            if ((hasOffer || hasMsg) && (now - lastAlertTime > 6000)) {
                                lastAlertTime = now
                                alertCall(
                                    if (hasOffer) "Kiruvchi qongiroq!" else "Yangi xabar keldi",
                                    "Aloqaga chiqish uchun bosing",
                                    hasOffer
                                )
                            }
                        }
                    } catch (_: Exception) {}
                }
                Thread.sleep(2500)
            }
        }.start()
        return START_STICKY
    }

    private fun alertCall(title: String, msg: String, isCall: Boolean) {
        if (MainActivity.inCall) return
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(this, 2, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(this, if (isCall) "call_ch" else "msg_ch")
            .setContentTitle(title).setContentText(msg)
            .setSmallIcon(if (isCall) android.R.drawable.sym_call_incoming else android.R.drawable.sym_action_chat)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(pi).build()
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(2, n)
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel("bg_ch", "Fon xizmati", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel("msg_ch", "Xabarlar", NotificationManager.IMPORTANCE_DEFAULT))
            nm.createNotificationChannel(NotificationChannel("call_ch", "Qongiroqlar", NotificationManager.IMPORTANCE_HIGH))
        }
    }

    override fun onDestroy() { running = false; super.onDestroy() }
    override fun onBind(intent: Intent?): IBinder? = null
}
