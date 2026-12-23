package ai.moeru.airi_pocket

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import android.view.KeyEvent
import com.getcapacitor.JSArray
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.CapacitorPlugin
import java.util.concurrent.Executors

/**
 * The actions on the phone that AIRI's tools use.
 *
 * modules/phone-control-tools.ts decides which of them need the owner's yes, and asks through [confirm].
 */
@CapacitorPlugin(name = "PhoneControl")
class PhoneControlPlugin : Plugin() {
    // Actions wait for the screen, so they do not run on Capacitor's shared plugin thread. One at a time, in order.
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    override fun handleOnDestroy() {
        worker.shutdownNow()
    }

    // region Screen

    @PluginMethod
    fun readScreen(call: PluginCall) = run(call) {
        val service = control()
        val settle = call.getBoolean("settle", true) == true
        if (settle) service.settle()
        var screen = service.readScreen()
        // An app that is still opening shows nothing yet.
        val giveUpAt = SystemClock.uptimeMillis() + 5000
        while (settle && !screen.getBoolean("locked") && screen.getJSONArray("elements").length() == 0 && SystemClock.uptimeMillis() < giveUpAt) {
            SystemClock.sleep(500)
            screen = service.readScreen()
        }
        screen
    }

    @PluginMethod
    fun describe(call: PluginCall) = run(call) {
        JSObject().put("element", control().describeElement(call.getInt("index") ?: -1))
    }

    @PluginMethod
    fun tap(call: PluginCall) = act(call) { control().tap(call.getInt("index") ?: -1, call.getBoolean("long", false) == true) }

    @PluginMethod
    fun type(call: PluginCall) = act(call) {
        control().type(call.getInt("index") ?: -1, call.getString("text").orEmpty(), call.getBoolean("submit", false) == true)
    }

    @PluginMethod
    fun scroll(call: PluginCall) = act(call) { control().scroll(call.getString("direction").orEmpty(), call.getInt("index") ?: -1) }

    @PluginMethod
    fun press(call: PluginCall) = act(call) { if (control().press(call.getString("key").orEmpty())) null else "This phone does not support that button." }

    // endregion

    // region Apps

    @PluginMethod
    fun listApps(call: PluginCall) = run(call) {
        val packages = context.packageManager
        val list = JSArray()
        packages.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .distinctBy { it.activityInfo.packageName }
            .filter { it.activityInfo.packageName != context.packageName }
            .map { it.loadLabel(packages).toString() to it.activityInfo.packageName }
            .sortedBy { it.first.lowercase() }
            .forEach { (name, id) -> list.put(JSObject().put("name", name).put("packageName", id)) }
        JSObject().put("apps", list)
    }

    @PluginMethod
    fun openApp(call: PluginCall) = act(call) {
        val intent = context.packageManager.getLaunchIntentForPackage(call.getString("packageName").orEmpty())
        if (intent == null) "That app is not on this phone." else open(intent)
    }

    @PluginMethod
    fun openLink(call: PluginCall) = act(call) {
        val link = Uri.parse(call.getString("url").orEmpty())
        // Other schemes can start hidden parts of apps.
        if (link.scheme?.lowercase() !in listOf("https", "http", "geo", "mailto", "smsto")) {
            "Only web, map, mail and SMS links can open."
        } else {
            open(Intent(if (link.scheme?.lowercase() in listOf("mailto", "smsto")) Intent.ACTION_SENDTO else Intent.ACTION_VIEW, link).apply {
                call.getString("text")?.let { putExtra("sms_body", it) }
            })
        }
    }

    @PluginMethod
    fun openSettings(call: PluginCall) = act(call) {
        val page = when (call.getString("page")) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "mobile_data" -> Settings.ACTION_DATA_ROAMING_SETTINGS
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound" -> Settings.ACTION_SOUND_SETTINGS
            "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY
            "storage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
            "apps" -> Settings.ACTION_APPLICATION_SETTINGS
            "airplane_mode" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        open(Intent(page))
    }

    // endregion

    // region People and messages

    @PluginMethod
    fun findContacts(call: PluginCall) = run(call) {
        require(granted(Manifest.permission.READ_CONTACTS)) { missing("Contacts") }
        val list = JSArray()
        val found = HashSet<String>()
        val uri = Uri.withAppendedPath(ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, Uri.encode(call.getString("name").orEmpty()))
        val columns = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)
        context.contentResolver.query(uri, columns, null, null, null)?.use { cursor ->
            while (cursor.moveToNext() && list.length() < 15) {
                val number = cursor.getString(1).orEmpty()
                if (found.add(number.filter(Char::isDigit))) {
                    list.put(JSObject().put("name", cursor.getString(0).orEmpty()).put("number", number))
                }
            }
        }
        JSObject().put("contacts", list)
    }

    @PluginMethod
    fun call(call: PluginCall) = act(call) {
        val number = Uri.fromParts("tel", call.getString("number").orEmpty(), null)
        // Without the permission the number waits in the phone app, and the owner presses the green button.
        open(Intent(if (granted(Manifest.permission.CALL_PHONE)) Intent.ACTION_CALL else Intent.ACTION_DIAL, number))
    }

    @PluginMethod
    fun listNotifications(call: PluginCall) = run(call) { JSObject().put("notifications", notifications().list()) }

    @PluginMethod
    fun describeNotification(call: PluginCall) = run(call) {
        JSObject().put("notification", notifications().describe(call.getString("key").orEmpty()))
    }

    @PluginMethod
    fun replyNotification(call: PluginCall) = act(call) {
        notifications().reply(call.getString("key").orEmpty(), call.getString("text").orEmpty())
    }

    // endregion

    // region Device

    @PluginMethod
    fun setAlarm(call: PluginCall) = act(call) {
        open(Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, call.getInt("hour") ?: 0)
            .putExtra(AlarmClock.EXTRA_MINUTES, call.getInt("minute") ?: 0)
            .putExtra(AlarmClock.EXTRA_MESSAGE, call.getString("label").orEmpty())
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true))
    }

    @PluginMethod
    fun setTimer(call: PluginCall) = act(call) {
        open(Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, call.getInt("seconds") ?: 60)
            .putExtra(AlarmClock.EXTRA_MESSAGE, call.getString("label").orEmpty())
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true))
    }

    @PluginMethod
    fun setVolume(call: PluginCall) = act(call) {
        val audio = context.getSystemService(AudioManager::class.java)
        val stream = when (call.getString("sound")) {
            "ring" -> AudioManager.STREAM_RING
            "alarm" -> AudioManager.STREAM_ALARM
            "call" -> AudioManager.STREAM_VOICE_CALL
            else -> AudioManager.STREAM_MUSIC
        }
        val percent = (call.getInt("percent") ?: 50).coerceIn(0, 100)
        runCatching { audio.setStreamVolume(stream, audio.getStreamMaxVolume(stream) * percent / 100, AudioManager.FLAG_SHOW_UI) }
            .fold({ null }, { "Do Not Disturb blocks this change." })
    }

    @PluginMethod
    fun media(call: PluginCall) = act(call) {
        val key = when (call.getString("action")) {
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            else -> KeyEvent.KEYCODE_MEDIA_PLAY
        }
        val audio = context.getSystemService(AudioManager::class.java)
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
        null
    }

    @PluginMethod
    fun flashlight(call: PluginCall) = act(call) {
        val cameras = context.getSystemService(CameraManager::class.java)
        val camera = cameras.cameraIdList.firstOrNull {
            cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
        if (camera == null) {
            "This phone has no flashlight."
        } else {
            cameras.setTorchMode(camera, call.getBoolean("on", true) == true)
            null
        }
    }

    @PluginMethod
    fun phoneStatus(call: PluginCall) = run(call) {
        val battery = context.getSystemService(BatteryManager::class.java)
        JSObject()
            .put("batteryPercent", battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY))
            .put("charging", battery.isCharging)
    }

    // endregion

    /** Asks the owner on the screen. Only a yes resolves with allowed. */
    @PluginMethod
    fun confirm(call: PluginCall) {
        val text = call.getString("text").orEmpty()
        main.post {
            val answer = { allowed: Boolean -> call.resolve(JSObject().put("allowed", allowed)) }
            val companion = CompanionService.instance
            if (MainActivity.inFront) {
                AlertDialog.Builder(activity)
                    .setMessage(text)
                    .setPositiveButton("Yes") { _, _ -> answer(true) }
                    .setNegativeButton("No") { _, _ -> answer(false) }
                    .setOnCancelListener { answer(false) }
                    .show()
            } else if (companion != null) {
                companion.ask(text, answer)
            } else {
                answer(false)
            }
        }
    }

    // Returns null on success, or what went wrong.
    private fun open(intent: Intent): String? =
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .fold({ null }, { "No app on this phone can do that." })

    private fun act(call: PluginCall, action: () -> String?) = run(call) {
        action()?.let { throw IllegalStateException(it) }
        JSObject()
    }

    private fun run(call: PluginCall, action: () -> JSObject) {
        worker.execute {
            runCatching(action).fold({ call.resolve(it) }, { call.reject(it.message ?: it.toString()) })
        }
    }

    private fun control() = checkNotNull(AiriAccessibilityService.instance) { missing("Accessibility") }

    private fun notifications() = checkNotNull(AiriNotificationListenerService.instance) { missing("Notification access") }

    private fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun missing(what: String) = "$what is off. Ask the user to turn it on in AIRI under Settings, Phone assistant."
}
