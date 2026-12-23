package ai.moeru.airi_pocket

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.CapacitorPlugin

@CapacitorPlugin(name = "FloatingCompanion")
class FloatingCompanionPlugin : Plugin() {
    @PluginMethod fun checkOverlayPermission(call: PluginCall) {
        val result = JSObject()
        result.put("granted", Settings.canDrawOverlays(context))
        call.resolve(result)
    }
    @PluginMethod fun requestOverlayPermission(call: PluginCall) {
        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        activity.startActivity(intent)
        val result = JSObject()
        result.put("openedSettings", true)
        call.resolve(result)
    }
    @PluginMethod fun start(call: PluginCall) {
        if (!Settings.canDrawOverlays(context)) { call.reject("Please allow Display over other apps first."); return }
        try { context.startService(Intent(context, FloatingCompanionService::class.java)); val result = JSObject(); result.put("started", true); call.resolve(result) }
        catch (e: Exception) { call.reject("Could not start floating companion: ${e.message}") }
    }
    @PluginMethod fun stop(call: PluginCall) {
        context.stopService(Intent(context, FloatingCompanionService::class.java)); val result = JSObject(); result.put("stopped", true); call.resolve(result)
    }
}
