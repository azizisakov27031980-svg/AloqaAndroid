package uz.oila.aloqa
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.net.HttpURLConnection
import java.net.URL

class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val callerId = intent.getStringExtra("caller_id") ?: ""
        val myId = context.getSharedPreferences("oila", Context.MODE_PRIVATE).getString("my_id", "") ?: ""
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(2)

        if (action == "ACTION_ACCEPT") {
            val open = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra("auto_accept", true)
            }
            context.startActivity(open)
        } else if (action == "ACTION_REJECT" && callerId.isNotEmpty()) {
            Thread {
                try {
                    val dbUrl = "https://" + "oila-aloqa" + "-default-rtdb." + "firebaseio.com"
                    if (myId.isNotEmpty()) {
                        val del = URL("$dbUrl/inbox/$myId.json").openConnection() as HttpURLConnection
                        del.requestMethod = "DELETE"; del.responseCode
                    }
                    val conn = URL("$dbUrl/inbox/$callerId.json").openConnection() as HttpURLConnection
                    conn.requestMethod = "POST"
                    conn.doOutput = true
                    conn.outputStream.write("{\"tp\":\"end\",\"f\":\"$myId\"}".toByteArray())
                    conn.responseCode
                } catch (_: Exception) {}
            }.start()
        }
    }
}
