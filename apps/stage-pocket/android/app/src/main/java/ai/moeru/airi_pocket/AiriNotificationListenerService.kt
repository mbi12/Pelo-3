package ai.moeru.airi_pocket

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.getcapacitor.JSArray
import com.getcapacitor.JSObject
import java.util.concurrent.CopyOnWriteArrayList

class AiriNotificationListenerService : NotificationListenerService() {

    companion object {
        private const val MAX_HISTORY = 50
        private val history = CopyOnWriteArrayList<JSObject>()

        @Volatile
        var instance: AiriNotificationListenerService? = null
            private set

        @Volatile
        var onNotificationCallback: ((JSObject) -> Unit)? = null

        fun isEnabled(): Boolean = instance != null

        fun getRecent(limit: Int = 20): JSArray {
            val out = JSArray()
            val start = (history.size - limit).coerceAtLeast(0)
            for (i in history.size - 1 downTo start) {
                out.put(history[i])
            }
            return out
        }

        fun clearHistory() {
            history.clear()
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
    }

    override fun onListenerDisconnected() {
        if (instance === this) {
            instance = null
        }
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        // Ignore our own notifications to avoid loops.
        if (sbn.packageName == packageName) return

        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()

        val entry = JSObject()
            .put("id", sbn.id)
            .put("packageName", sbn.packageName)
            .put("title", title)
            .put("text", if (bigText.isNotBlank()) bigText else text)
            .put("timestamp", sbn.postTime)

        history.add(entry)
        while (history.size > MAX_HISTORY) {
            history.removeAt(0)
        }

        onNotificationCallback?.invoke(entry)
    }
}
