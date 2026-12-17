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
    private val dbUrl = "https://" + "oila-aloqa-default-rtdb" + ".firebaseio.com"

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
                if (myId.isNotEmpty() && !MainActivity.isForeground) {
                    try {
                        val conn = URL("$dbUrl/inbox/$myId.json").openConnection() as HttpURLConnection
                        conn.connectTimeout = 5000
                        if (conn.responseCode == 200) {
                            val txt = conn.inputStream.bufferedReader().readText()
                            if (txt != "null" && txt.isNotEmpty()) {
                                alertCall("Yangi xabar yoki qongiroq!", "Aloqaga chiqish uchun bosing")
                            }
                        }
                    } catch (_: Exception) {}
                }
                Thread.sleep(2000)
            }
        }.start()
        return START_STICKY
    }

    private fun alertCall(title: String, msg: String) {
        val intent = Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP }
        val pi = PendingIntent.getActivity(this, 2, intent, PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, "call_ch")
            .setContentTitle(title).setContentText(msg)
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setAutoCancel(true).setContentIntent(pi).build()
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(2, n)
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel("bg_ch", "Fon xizmati", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel("call_ch", "Qongiroqlar", NotificationManager.IMPORTANCE_HIGH))
        }
    }

    override fun onDestroy() { running = false; super.onDestroy() }
    override fun onBind(intent: Intent?): IBinder? = null
}
