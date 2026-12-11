package com.example.tomatebutton

import android.content.Context

enum class ButtonAction(val id: String, val label: String) {
    NONE("none", "Ninguna"),
    TOAST("toast", "Mostrar aviso (Toast)"),
    FLASHLIGHT("flashlight", "Linterna (Encender / Apagar)"),
    CAMERA("camera", "Abrir Cámara"),
    FIND_PHONE("find_phone", "Alerta sonora (Buscar teléfono)"),
    MEDIA_PLAY_PAUSE("media_play_pause", "Música: Reproducir / Pausar"),
    MEDIA_NEXT("media_next", "Música: Siguiente canción"),
    VOICE_COMMAND("voice_command", "Asistente de voz (Escuchar comando)");

    companion object {
        fun fromId(id: String?): ButtonAction {
            return entries.firstOrNull { it.id == id } ?: NONE
        }
    }
}

object ButtonConfig {
    private const val PREFS_NAME = "tomate_button_prefs"
    private const val KEY_TAP_PREFIX = "tap_action_"
    private const val KEY_TAP_WINDOW_MS = "tap_window_ms"
    private const val KEY_VIBRATE = "vibrate_on_tap"
    private const val KEY_KEEP_ALIVE = "silent_keep_alive"
    private const val KEY_AUTO_BOOT = "auto_start_boot"
    private const val KEY_AUTO_HEADSET = "auto_start_headset"
    private const val KEY_THEME_MODE = "theme_mode"

    const val DEFAULT_TAP_WINDOW_MS = 650L
    const val MIN_TAP_WINDOW_MS = 300L
    const val MAX_TAP_WINDOW_MS = 1100L

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun defaultActionForTaps(taps: Int): ButtonAction = when (taps) {
        1 -> ButtonAction.TOAST
        2 -> ButtonAction.FLASHLIGHT
        3 -> ButtonAction.CAMERA
        4 -> ButtonAction.VOICE_COMMAND
        else -> ButtonAction.NONE
    }

    fun getActionForTaps(context: Context, taps: Int): ButtonAction {
        val saved = prefs(context).getString("$KEY_TAP_PREFIX$taps", null)
        return if (saved != null) ButtonAction.fromId(saved) else defaultActionForTaps(taps)
    }

    fun setActionForTaps(context: Context, taps: Int, action: ButtonAction) {
        prefs(context).edit().putString("$KEY_TAP_PREFIX$taps", action.id).apply()
    }

    fun getTapWindowMs(context: Context): Long {
        return prefs(context).getLong(KEY_TAP_WINDOW_MS, DEFAULT_TAP_WINDOW_MS)
            .coerceIn(MIN_TAP_WINDOW_MS, MAX_TAP_WINDOW_MS)
    }

    fun setTapWindowMs(context: Context, ms: Long) {
        prefs(context).edit()
            .putLong(KEY_TAP_WINDOW_MS, ms.coerceIn(MIN_TAP_WINDOW_MS, MAX_TAP_WINDOW_MS))
            .apply()
    }

    fun isVibrateEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_VIBRATE, true)
    }

    fun setVibrateEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_VIBRATE, enabled).apply()
    }

    fun isKeepAliveEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_KEEP_ALIVE, true)
    }

    fun setKeepAliveEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_KEEP_ALIVE, enabled).apply()
    }

    fun isAutoStartOnBoot(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_AUTO_BOOT, false)
    }

    fun setAutoStartOnBoot(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_BOOT, enabled).apply()
    }

    fun isAutoStartOnHeadset(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_AUTO_HEADSET, false)
    }

    fun setAutoStartOnHeadset(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_HEADSET, enabled).apply()
    }

    fun getThemeMode(context: Context): String {
        return prefs(context).getString(KEY_THEME_MODE, "auto") ?: "auto"
    }

    fun setThemeMode(context: Context, mode: String) {
        prefs(context).edit().putString(KEY_THEME_MODE, mode).apply()
    }
}
