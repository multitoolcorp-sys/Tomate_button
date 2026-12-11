package com.example.tomatebutton

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.UUID

enum class VoiceCommandAction(val id: String, val label: String) {
    OPEN_APP("open_app", "Abrir aplicación"),
    CALL_PHONE("call_phone", "Llamar por teléfono (Normal)"),
    CALL_WHATSAPP("call_whatsapp", "Llamar por WhatsApp"),
    CALL_AUTO("call_auto", "Llamar (WhatsApp si permite, si no Normal)"),
    TELL_TIME("tell_time", "Decir la hora"),
    TELL_DATE("tell_date", "Decir la fecha"),
    TELL_WEATHER("tell_weather", "Clima y temperatura"),
    TELL_BATTERY("tell_battery", "Nivel de batería"),
    TOGGLE_FLASHLIGHT("toggle_flashlight", "Linterna (Encender / Apagar)"),
    MEDIA_PLAY_PAUSE("media_play_pause", "Música: Reproducir / Pausar"),
    MEDIA_NEXT("media_next", "Música: Siguiente canción"),
    FIND_PHONE("find_phone", "Alerta sonora (Buscar teléfono)");

    companion object {
        fun fromId(id: String?): VoiceCommandAction {
            return entries.firstOrNull { it.id == id } ?: TELL_TIME
        }
    }
}

data class VoiceCommand(
    val id: String,
    val phrase: String,
    val action: VoiceCommandAction,
    val targetPackage: String? = null,
    val targetAppName: String? = null,
    val targetContactName: String? = null,
    val targetPhone: String? = null
) {
    fun describe(): String {
        return when {
            action == VoiceCommandAction.OPEN_APP && !targetAppName.isNullOrBlank() ->
                "Abrir $targetAppName"
            (action == VoiceCommandAction.CALL_PHONE ||
                action == VoiceCommandAction.CALL_WHATSAPP ||
                action == VoiceCommandAction.CALL_AUTO) &&
                !targetContactName.isNullOrBlank() ->
                "${action.label}: $targetContactName"
            action == VoiceCommandAction.CALL_PHONE ||
                action == VoiceCommandAction.CALL_WHATSAPP ||
                action == VoiceCommandAction.CALL_AUTO ->
                "${action.label} (por nombre hablado)"
            else -> action.label
        }
    }
}

object VoiceAssistantConfig {
    private const val PREFS_NAME = "tomate_voice_prefs"
    private const val KEY_ASSISTANT_NAME = "assistant_name"
    private const val KEY_ALWAYS_LISTENING = "always_listening"
    private const val KEY_SPEAK_RESPONSES = "speak_responses"
    private const val KEY_WEATHER_CITY = "weather_city"
    private const val KEY_COMMANDS_JSON = "voice_commands_json"
    private const val KEY_INITIALIZED = "voice_commands_initialized"

    const val DEFAULT_ASSISTANT_NAME = "jarvis"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getAssistantName(context: Context): String {
        val name = prefs(context).getString(KEY_ASSISTANT_NAME, DEFAULT_ASSISTANT_NAME)?.trim()
        return if (name.isNullOrEmpty()) DEFAULT_ASSISTANT_NAME else name
    }

    fun setAssistantName(context: Context, name: String) {
        val clean = name.trim().ifEmpty { DEFAULT_ASSISTANT_NAME }
        prefs(context).edit().putString(KEY_ASSISTANT_NAME, clean).apply()
    }

    fun isAlwaysListening(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_ALWAYS_LISTENING, false)
    }

    fun setAlwaysListening(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ALWAYS_LISTENING, enabled).apply()
    }

    fun isSpeakResponsesEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_SPEAK_RESPONSES, true)
    }

    fun setSpeakResponsesEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SPEAK_RESPONSES, enabled).apply()
    }

    fun getWeatherCity(context: Context): String {
        return prefs(context).getString(KEY_WEATHER_CITY, "")?.trim() ?: ""
    }

    fun setWeatherCity(context: Context, city: String) {
        prefs(context).edit().putString(KEY_WEATHER_CITY, city.trim()).apply()
    }

    fun getCommands(context: Context): List<VoiceCommand> {
        val p = prefs(context)
        if (!p.getBoolean(KEY_INITIALIZED, false)) {
            val defaults = defaultCommands()
            saveCommands(context, defaults)
            p.edit().putBoolean(KEY_INITIALIZED, true).apply()
            return defaults
        }

        val raw = p.getString(KEY_COMMANDS_JSON, "[]") ?: "[]"
        return try {
            val array = JSONArray(raw)
            val list = mutableListOf<VoiceCommand>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                list.add(
                    VoiceCommand(
                        id = obj.optString("id", UUID.randomUUID().toString()),
                        phrase = obj.optString("phrase", ""),
                        action = VoiceCommandAction.fromId(obj.optString("action")),
                        targetPackage = obj.optString("targetPackage", "").ifBlank { null },
                        targetAppName = obj.optString("targetAppName", "").ifBlank { null },
                        targetContactName = obj.optString("targetContactName", "").ifBlank { null },
                        targetPhone = obj.optString("targetPhone", "").ifBlank { null }
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveCommands(context: Context, commands: List<VoiceCommand>) {
        val array = JSONArray()
        for (cmd in commands) {
            val obj = JSONObject().apply {
                put("id", cmd.id)
                put("phrase", cmd.phrase)
                put("action", cmd.action.id)
                put("targetPackage", cmd.targetPackage ?: "")
                put("targetAppName", cmd.targetAppName ?: "")
                put("targetContactName", cmd.targetContactName ?: "")
                put("targetPhone", cmd.targetPhone ?: "")
            }
            array.put(obj)
        }
        prefs(context).edit()
            .putString(KEY_COMMANDS_JSON, array.toString())
            .putBoolean(KEY_INITIALIZED, true)
            .apply()
    }

    fun addCommand(context: Context, command: VoiceCommand) {
        val current = getCommands(context).toMutableList()
        current.add(command)
        saveCommands(context, current)
    }

    fun removeCommand(context: Context, commandId: String) {
        val current = getCommands(context).filterNot { it.id == commandId }
        saveCommands(context, current)
    }

    fun defaultCommands(): List<VoiceCommand> = listOf(
        VoiceCommand(
            id = UUID.randomUUID().toString(),
            phrase = "que hora es",
            action = VoiceCommandAction.TELL_TIME
        ),
        VoiceCommand(
            id = UUID.randomUUID().toString(),
            phrase = "que clima hace",
            action = VoiceCommandAction.TELL_WEATHER
        ),
        VoiceCommand(
            id = UUID.randomUUID().toString(),
            phrase = "nivel de bateria",
            action = VoiceCommandAction.TELL_BATTERY
        ),
        VoiceCommand(
            id = UUID.randomUUID().toString(),
            phrase = "enciende la linterna",
            action = VoiceCommandAction.TOGGLE_FLASHLIGHT
        )
    )

    fun normalizeText(input: String): String {
        val decomposed = Normalizer.normalize(input.lowercase().trim(), Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
