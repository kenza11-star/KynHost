package com.kynx.kynhost

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

internal class DesiredState(context: Context) {
    private val preferences = context.getSharedPreferences("desired-state", Context.MODE_PRIVATE)
    val awake: String? get() = preferences.getString("awake", null)

    fun setAwake(project: String?) {
        check(preferences.edit().putString("awake", project).commit()) {
            "Gagal menyimpan status bot."
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED || DesiredState(context).awake == null) return
        try {
            context.startForegroundService(Intent(context, BotService::class.java).setAction("recover"))
        } catch (error: IllegalStateException) {
            android.util.Log.w("KynHost", "Boot recovery deferred until app launch", error)
        } catch (error: SecurityException) {
            android.util.Log.w("KynHost", "Boot recovery deferred until app launch", error)
        }
    }
}
