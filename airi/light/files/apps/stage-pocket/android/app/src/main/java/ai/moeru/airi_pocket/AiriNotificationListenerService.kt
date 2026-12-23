package ai.moeru.airi_pocket

import android.app.Notification
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.getcapacitor.JSArray
import com.getcapacitor.JSObject

/** Reads the notifications that are on the phone now, and answers messages from them. Nothing is stored. */
class AiriNotificationListenerService : NotificationListenerService() {
    companion object {
        @Volatile
        var instance: AiriNotificationListenerService? = null
            private set
    }

    override fun onListenerConnected() {
        instance = this
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun list(): JSArray {
        val result = JSArray()
        readable().sortedByDescending { it.postTime }.take(25).forEach { item ->
            val extras = item.notification.extras
            val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.takeLast(6)?.joinToString("\n")
            val text = lines ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            result.put(JSObject().apply {
                put("key", item.key)
                put("app", appLabel(item.packageName))
                put("title", extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty())
                put("text", text.take(500))
                put("minutesAgo", (System.currentTimeMillis() - item.postTime) / 60_000)
                put("canReply", replyAction(item) != null)
            })
        }
        return result
    }

    fun describe(key: String): JSObject? = readable().find { it.key == key }?.let { item ->
        JSObject().apply {
            put("app", appLabel(item.packageName))
            put("title", item.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty())
        }
    }

    /** Returns null on success, or what went wrong in words for the model. */
    fun reply(key: String, text: String): String? {
        val item = readable().find { it.key == key } ?: return "That notification is gone."
        val action = replyAction(item) ?: return "This notification has no reply button. Open the app instead."
        val answers = Bundle()
        action.remoteInputs.filter { it.allowFreeFormInput }.forEach { answers.putCharSequence(it.resultKey, text) }
        val intent = Intent()
        RemoteInput.addResultsToIntent(action.remoteInputs, intent, answers)
        return runCatching { action.actionIntent.send(this, 0, intent) }
            .fold({ null }, { "The app did not accept the reply: ${it.message}" })
    }

    private fun readable(): List<StatusBarNotification> = runCatching { activeNotifications.orEmpty().toList() }.getOrDefault(emptyList())
        .filter { it.packageName != packageName && !it.isOngoing && it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }

    private fun replyAction(item: StatusBarNotification): Notification.Action? =
        item.notification.actions?.firstOrNull { action -> action.remoteInputs?.any { it.allowFreeFormInput } == true }

    private fun appLabel(name: String): String = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(name, 0)).toString()
    }.getOrDefault(name)
}
