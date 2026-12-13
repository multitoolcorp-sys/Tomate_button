package com.example.tomatebutton

import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class GeminiModelInfo(
    val id: String,
    val displayName: String
)

data class GeminiAction(
    val type: String,
    val target: String = "",
    val text: String = "",
    val seconds: Int = 0
)

data class GeminiResult(
    val reply: String,
    val actions: List<GeminiAction>
)

object GeminiAssistantClient {

    fun listAvailableModels(apiKey: String): List<GeminiModelInfo> {
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) {
            throw IllegalStateException("API Key de Gemini vacía")
        }
        val endpoint = "https://generativelanguage.googleapis.com/v1beta/models"
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10000
            readTimeout = 15000
            setRequestProperty("x-goog-api-key", cleanKey)
        }

        val responseText = try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val errMsg = try {
                    JSONObject(body).optJSONObject("error")?.optString("message") ?: "HTTP $code"
                } catch (_: Exception) {
                    "HTTP $code"
                }
                throw IllegalStateException(errMsg)
            }
            body
        } finally {
            conn.disconnect()
        }

        val root = JSONObject(responseText)
        val modelsArray = root.optJSONArray("models") ?: JSONArray()
        val result = mutableListOf<GeminiModelInfo>()
        for (i in 0 until modelsArray.length()) {
            val m = modelsArray.optJSONObject(i) ?: continue
            val methods = m.optJSONArray("supportedGenerationMethods") ?: continue
            var supportsGenerate = false
            for (j in 0 until methods.length()) {
                if (methods.optString(j) == "generateContent") {
                    supportsGenerate = true
                    break
                }
            }
            if (!supportsGenerate) continue

            val rawName = m.optString("name", "").removePrefix("models/").trim()
            if (rawName.isEmpty()) continue
            val display = m.optString("displayName", rawName).trim().ifEmpty { rawName }
            result.add(GeminiModelInfo(id = rawName, displayName = "$display ($rawName)"))
        }
        return result
    }

    fun ask(context: Context, userPrompt: String): GeminiResult {
        val apiKey = VoiceAssistantConfig.getGeminiApiKey(context)
        if (apiKey.isBlank()) {
            throw IllegalStateException("API Key de Gemini vacía")
        }
        val model = VoiceAssistantConfig.getGeminiModel(context).removePrefix("models/")
        val endpoint =
            "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"

        val systemContext = buildSystemPrompt(context)
        val payload = JSONObject().apply {
            put("systemInstruction", JSONObject().apply {
                put("parts", JSONArray().put(JSONObject().put("text", systemContext)))
            })
            put("contents", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))
            }))
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.2)
                put("responseMimeType", "application/json")
            })
        }

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 12000
            readTimeout = 20000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("x-goog-api-key", apiKey)
        }

        val responseText = try {
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val errMsg = try {
                    JSONObject(body).optJSONObject("error")?.optString("message") ?: "HTTP $code"
                } catch (_: Exception) {
                    "HTTP $code"
                }
                throw IllegalStateException(errMsg)
            }
            body
        } finally {
            conn.disconnect()
        }

        val root = JSONObject(responseText)
        val rawModelText = root.getJSONArray("candidates")
            .getJSONObject(0)
            .getJSONObject("content")
            .getJSONArray("parts")
            .getJSONObject(0)
            .getString("text")
            .trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        val parsed = JSONObject(rawModelText)
        val reply = parsed.optString("reply", "").trim()
        val actionsJson = parsed.optJSONArray("actions") ?: JSONArray()
        val actions = mutableListOf<GeminiAction>()
        for (i in 0 until actionsJson.length()) {
            val a = actionsJson.optJSONObject(i) ?: continue
            actions.add(
                GeminiAction(
                    type = a.optString("type", ""),
                    target = a.optString("target", ""),
                    text = a.optString("text", ""),
                    seconds = a.optInt("seconds", 0)
                )
            )
        }
        return GeminiResult(reply = reply, actions = actions)
    }

    private fun buildSystemPrompt(context: Context): String {
        val now = SimpleDateFormat("EEEE d 'de' MMMM yyyy, HH:mm", Locale("es", "ES")).format(Date())
        val notifications = NotificationStore.getAll().take(10)
        val notifSummary = if (notifications.isEmpty()) {
            "Ninguna notificación activa."
        } else {
            notifications.joinToString("\n") { n ->
                "- [${n.appName}] ${n.title}: ${n.text}".take(180)
            }
        }

        val notes = VoiceAssistantConfig.getNotes(context).take(10)
        val notesSummary = if (notes.isEmpty()) "Ninguna nota." else notes.joinToString("; ")

        val installedApps = try {
            val pm = context.packageManager
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(launcher, 0)
                .map { it.loadLabel(pm).toString().trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .sorted()
                .take(60)
                .joinToString(", ")
        } catch (_: Exception) {
            ""
        }

        return """
Eres el asistente de voz de la app Tomate Button Control en Android con control real sobre el dispositivo.
Responde SIEMPRE en JSON válido con esta estructura exacta:
{
  "reply": "Respuesta breve y natural en español para leer en voz alta (máximo 2-3 frases)",
  "actions": [
    { "type": "nombre_accion", "target": "", "text": "", "seconds": 0 }
  ]
}

REGLA OBLIGATORIA: Si el usuario pide realizar cualquier acción (abrir una app, llamar, enviar mensaje, encender linterna, poner temporizador, anotar algo, leer notas/notificaciones, subir/bajar volumen, controlar música), DEBES incluir el objeto correspondiente en "actions". Nunca respondas solo con texto fingiendo que ejecutaste la acción.

Fecha y hora actual: $now
Aplicaciones instaladas en el teléfono: $installedApps
Notas guardadas del usuario: $notesSummary
Notificaciones activas en el teléfono:
$notifSummary

Acciones disponibles para "actions" (puedes encadenar varias):
- open_app: abre una app usando "target" (usa el nombre más cercano de la lista de aplicaciones instaladas, ej. "YouTube", "WhatsApp")
- toggle_flashlight: enciende o apaga la linterna
- set_timer: inicia temporizador usando "seconds" (ej. 300 para 5 minutos)
- add_note: guarda una nota usando "text"
- read_notes: lee las notas guardadas
- list_notifications: resume las notificaciones activas
- read_notification: lee 1 notificación usando "target" (nombre de app, remitente o número)
- call_auto: llama por WhatsApp o normal usando "target" (nombre del contacto)
- call_phone: llamada normal usando "target" (nombre del contacto)
- call_whatsapp: llamada por WhatsApp usando "target" (nombre del contacto)
- whatsapp_message: abre chat de WhatsApp usando "target" (nombre del contacto)
- volume_up: sube el volumen multimedia
- volume_down: baja el volumen multimedia
- volume_mute: silencia o restaura el volumen
- media_play_pause: reproduce o pausa la música
- media_next: pasa a la siguiente canción
- tell_weather: consulta el clima actual
- tell_battery: dice el nivel de batería
- tell_time: dice la hora actual
- tell_date: dice la fecha actual
- find_phone: reproduce alerta sonora

Si el usuario solo hace una pregunta conversacional o pide resumir notificaciones ya listadas arriba, responde en "reply" con "actions": [].
        """.trimIndent()
    }
}
