package ai.moeru.airi_pocket

import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.Settings
import com.getcapacitor.JSArray
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.CapacitorPlugin

@CapacitorPlugin(name = "PhoneControl")
class PhoneControlPlugin : Plugin() {

    @PluginMethod
    fun openApp(call: PluginCall) {
        val packageName = call.getString("packageName")
        if (packageName.isNullOrBlank()) {
            call.reject("packageName is required")
            return
        }

        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent == null) {
            call.reject("App not found: $packageName")
            return
        }

        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launchIntent)
        call.resolve(JSObject().put("opened", true).put("packageName", packageName))
    }

    @PluginMethod
    fun openUrl(call: PluginCall) {
        val url = call.getString("url")
        if (url.isNullOrBlank()) {
            call.reject("url is required")
            return
        }

        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        call.resolve(JSObject().put("opened", true).put("url", url))
    }

    @PluginMethod
    fun openSettings(call: PluginCall) {
        val section = call.getString("section")?.lowercase() ?: "main"
        val action = when (section) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound" -> Settings.ACTION_SOUND_SETTINGS
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "apps" -> Settings.ACTION_APPLICATION_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }

        val intent = Intent(action).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        call.resolve(JSObject().put("opened", true).put("section", section))
    }

    @PluginMethod
    fun dialNumber(call: PluginCall) {
        val number = call.getString("number")
        if (number.isNullOrBlank()) {
            call.reject("number is required")
            return
        }

        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        call.resolve(JSObject().put("opened", true).put("number", number))
    }

    @PluginMethod
    fun setAlarm(call: PluginCall) {
        val hour = call.getInt("hour")
        val minutes = call.getInt("minutes")
        val message = call.getString("message") ?: "AIRI Alarm"

        if (hour == null || minutes == null) {
            call.reject("hour and minutes are required")
            return
        }

        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minutes)
            putExtra(AlarmClock.EXTRA_MESSAGE, message)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        call.resolve(JSObject().put("scheduled", true))
    }

    @PluginMethod
    fun listInstalledApps(call: PluginCall) {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val apps = JSArray()
        for (resolveInfo in pm.queryIntentActivities(mainIntent, 0)) {
            val activityInfo = resolveInfo.activityInfo ?: continue
            val item = JSObject()
                .put("label", resolveInfo.loadLabel(pm).toString())
                .put("packageName", activityInfo.packageName)
            apps.put(item)
        }
        call.resolve(JSObject().put("apps", apps))
    }

    @PluginMethod
    fun isAccessibilityEnabled(call: PluginCall) {
        call.resolve(JSObject().put("enabled", AiriAccessibilityService.isEnabled()))
    }

    @PluginMethod
    fun tap(call: PluginCall) {
        val service = AiriAccessibilityService.instance
        if (service == null) {
            call.reject("Accessibility service is not enabled. Enable AIRI in Settings > Accessibility.")
            return
        }
        val x = call.getFloat("x")
        val y = call.getFloat("y")
        if (x == null || y == null) {
            call.reject("x and y are required")
            return
        }
        val ok = service.performTap(x, y)
        call.resolve(JSObject().put("ok", ok))
    }

    @PluginMethod
    fun swipe(call: PluginCall) {
        val service = AiriAccessibilityService.instance
        if (service == null) {
            call.reject("Accessibility service is not enabled. Enable AIRI in Settings > Accessibility.")
            return
        }
        val startX = call.getFloat("startX")
        val startY = call.getFloat("startY")
        val endX = call.getFloat("endX")
        val endY = call.getFloat("endY")
        val durationMs = call.getLong("durationMs") ?: 350L
        if (startX == null || startY == null || endX == null || endY == null) {
            call.reject("startX, startY, endX, and endY are required")
            return
        }
        val ok = service.performSwipe(startX, startY, endX, endY, durationMs)
        call.resolve(JSObject().put("ok", ok))
    }

    @PluginMethod
    fun globalAction(call: PluginCall) {
        val service = AiriAccessibilityService.instance
        if (service == null) {
            call.reject("Accessibility service is not enabled. Enable AIRI in Settings > Accessibility.")
            return
        }
        val action = call.getString("action") ?: ""
        val ok = service.runGlobalAction(action)
        call.resolve(JSObject().put("ok", ok).put("action", action))
    }

    @PluginMethod
    fun getScreenElements(call: PluginCall) {
        val service = AiriAccessibilityService.instance
        if (service == null) {
            call.reject("Accessibility service is not enabled. Enable AIRI in Settings > Accessibility.")
            return
        }
        val maxItems = call.getInt("maxItems") ?: 120
        call.resolve(JSObject().put("elements", service.getScreenElements(maxItems)))
    }

    @PluginMethod
    fun clickText(call: PluginCall) {
        val service = AiriAccessibilityService.instance
        if (service == null) {
            call.reject("Accessibility service is not enabled. Enable AIRI in Settings > Accessibility.")
            return
        }
        val text = call.getString("text")
        if (text.isNullOrBlank()) {
            call.reject("text is required")
            return
        }
        val ok = service.clickByText(text)
        call.resolve(JSObject().put("ok", ok).put("text", text))
    }

    override fun load() {
        super.load()
        AiriNotificationListenerService.onNotificationCallback = { entry ->
            notifyListeners("notificationReceived", entry)
        }
    }

    override fun handleOnDestroy() {
        AiriNotificationListenerService.onNotificationCallback = null
        super.handleOnDestroy()
    }

    @PluginMethod
    fun isNotificationAccessEnabled(call: PluginCall) {
        call.resolve(JSObject().put("enabled", AiriNotificationListenerService.isEnabled()))
    }

    @PluginMethod
    fun openNotificationAccessSettings(call: PluginCall) {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        call.resolve(JSObject().put("opened", true))
    }

    @PluginMethod
    fun getRecentNotifications(call: PluginCall) {
        val limit = call.getInt("limit") ?: 20
        call.resolve(JSObject().put("notifications", AiriNotificationListenerService.getRecent(limit)))
    }

    @PluginMethod
    fun clearNotificationsHistory(call: PluginCall) {
        AiriNotificationListenerService.clearHistory()
        call.resolve(JSObject().put("cleared", true))
    }
}
