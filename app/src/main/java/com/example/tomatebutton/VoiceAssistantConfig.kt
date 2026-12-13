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
    WHATSAPP_MESSAGE("whatsapp_message", "Enviar mensaje por WhatsApp"),
    LIST_NOTIFICATIONS("list_notifications", "Listar notificaciones activas"),
    READ_NOTIFICATION("read_notification", "Leer descripción de 1 notificación"),
    SET_TIMER("set_timer", "Temporizador rápido (ej. 5 minutos)"),
    ADD_NOTE("add_note", "Guardar nota rápida por voz"),
    READ_NOTES("read_notes", "Leer notas guardadas"),
    VOLUME_UP("volume_up", "Subir volumen multimedia"),
    VOLUME_DOWN("volume_down", "Bajar volumen multimedia"),
    VOLUME_MUTE("volume_mute", "Silenciar / Restaurar volumen"),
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
            action == VoiceCommandAction.WHATSAPP_MESSAGE && !targetContactName.isNullOrBlank() ->
                "Mensaje WhatsApp a $targetContactName"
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
    private const val KEY_MIC_ID = "selected_mic_id"
    private const val KEY_GEMINI_ENABLED = "gemini_enabled"
    private const val KEY_ASSISTANT_MODE = "assistant_mode"
    private const val KEY_GEMINI_API_KEY = "gemini_api_key"
    private const val KEY_GEMINI_MODEL = "gemini_model"
    private const val KEY_GEMINI_MODELS_JSON = "gemini_models_json"
    private const val KEY_COMMANDS_JSON = "voice_commands_json"
    private const val KEY_NOTES_JSON = "voice_notes_json"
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

    fun getSelectedMicId(context: Context): Int {
        return prefs(context).getInt(KEY_MIC_ID, -1)
    }

    fun setSelectedMicId(context: Context, micId: Int) {
        prefs(context).edit().putInt(KEY_MIC_ID, micId).apply()
    }

    fun isGeminiEnabled(context: Context): Boolean {
        return getAssistantMode(context) != "local"
    }

    fun setGeminiEnabled(context: Context, enabled: Boolean) {
        setAssistantMode(context, if (enabled) "gemini" else "local")
    }

    fun getAssistantMode(context: Context): String {
        val p = prefs(context)
        val saved = p.getString(KEY_ASSISTANT_MODE, null)
        if (saved == "local" || saved == "gemini" || saved == "hybrid") return saved
        return if (p.getBoolean(KEY_GEMINI_ENABLED, false)) "hybrid" else "local"
    }

    fun setAssistantMode(context: Context, mode: String) {
        val clean = if (mode == "local" || mode == "gemini" || mode == "hybrid") mode else "hybrid"
        prefs(context).edit()
            .putString(KEY_ASSISTANT_MODE, clean)
            .putBoolean(KEY_GEMINI_ENABLED, clean != "local")
            .apply()
    }

    fun getGeminiApiKey(context: Context): String {
        return prefs(context).getString(KEY_GEMINI_API_KEY, "")?.trim() ?: ""
    }

    fun setGeminiApiKey(context: Context, key: String) {
        prefs(context).edit().putString(KEY_GEMINI_API_KEY, key.trim()).apply()
    }

    fun getGeminiModel(context: Context): String {
        val m = prefs(context).getString(KEY_GEMINI_MODEL, "gemini-2.5-flash")?.trim()
        return if (m.isNullOrEmpty()) "gemini-2.5-flash" else m
    }

    fun setGeminiModel(context: Context, model: String) {
        val clean = model.trim().ifEmpty { "gemini-2.5-flash" }
        prefs(context).edit().putString(KEY_GEMINI_MODEL, clean).apply()
    }

    fun getAvailableGeminiModels(context: Context): List<GeminiModelInfo> {
        val raw = prefs(context).getString(KEY_GEMINI_MODELS_JSON, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = obj.optString("id", "").trim()
                if (id.isEmpty()) null else GeminiModelInfo(id, obj.optString("displayName", id))
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun setAvailableGeminiModels(context: Context, models: List<GeminiModelInfo>) {
        val arr = JSONArray()
        for (m in models) {
            arr.put(JSONObject().apply {
                put("id", m.id)
                put("displayName", m.displayName)
            })
        }
        prefs(context).edit().putString(KEY_GEMINI_MODELS_JSON, arr.toString()).apply()
    }

    fun getNotes(context: Context): List<String> {
        val raw = prefs(context).getString(KEY_NOTES_JSON, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { arr.getString(it) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addNote(context: Context, note: String) {
        val clean = note.trim()
        if (clean.isEmpty()) return
        val list = getNotes(context).toMutableList()
        list.add(0, clean)
        prefs(context).edit().putString(KEY_NOTES_JSON, JSONArray(list).toString()).apply()
    }

    fun removeNoteAt(context: Context, index: Int) {
        val list = getNotes(context).toMutableList()
        if (index in list.indices) {
            list.removeAt(index)
            prefs(context).edit().putString(KEY_NOTES_JSON, JSONArray(list).toString()).apply()
        }
    }

    fun exportAllJson(context: Context): String {
        val root = JSONObject().apply {
            put("assistantName", getAssistantName(context))
            put("weatherCity", getWeatherCity(context))
            put("alwaysListening", isAlwaysListening(context))
            put("speakResponses", isSpeakResponsesEnabled(context))
            put("selectedMicId", getSelectedMicId(context))
            val cmds = JSONArray()
            for (c in getCommands(context)) {
                cmds.put(JSONObject().apply {
                    put("id", c.id)
                    put("phrase", c.phrase)
                    put("action", c.action.id)
                    put("targetPackage", c.targetPackage ?: "")
                    put("targetAppName", c.targetAppName ?: "")
                    put("targetContactName", c.targetContactName ?: "")
                    put("targetPhone", c.targetPhone ?: "")
                })
            }
            put("commands", cmds)
            put("notes", JSONArray(getNotes(context)))
        }
        return root.toString(2)
    }

    fun importAllJson(context: Context, rawJson: String): Boolean {
        return try {
            val root = JSONObject(rawJson)
            if (root.has("assistantName")) setAssistantName(context, root.getString("assistantName"))
            if (root.has("weatherCity")) setWeatherCity(context, root.getString("weatherCity"))
            if (root.has("alwaysListening")) setAlwaysListening(context, root.getBoolean("alwaysListening"))
            if (root.has("speakResponses")) setSpeakResponsesEnabled(context, root.getBoolean("speakResponses"))
            if (root.has("selectedMicId")) setSelectedMicId(context, root.getInt("selectedMicId"))
            val cmdsArr = root.optJSONArray("commands")
            if (cmdsArr != null) {
                val list = mutableListOf<VoiceCommand>()
                for (i in 0 until cmdsArr.length()) {
                    val obj = cmdsArr.getJSONObject(i)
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
                saveCommands(context, list)
            }
            val notesArr = root.optJSONArray("notes")
            if (notesArr != null) {
                val notes = (0 until notesArr.length()).map { notesArr.getString(it) }
                prefs(context).edit().putString(KEY_NOTES_JSON, JSONArray(notes).toString()).apply()
            }
            true
        } catch (_: Exception) {
            false
        }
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
        ),
        VoiceCommand(
            id = UUID.randomUUID().toString(),
            phrase = "lista notificaciones",
            action = VoiceCommandAction.LIST_NOTIFICATIONS
        ),
        VoiceCommand(
            id = UUID.randomUUID().toString(),
            phrase = "leer",
            action = VoiceCommandAction.READ_NOTIFICATION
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
