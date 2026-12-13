package com.example.tomatebutton

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.widget.Toast
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors

class TomateJsBridge(
    private val activity: MainActivity
) {

    @JavascriptInterface
    fun getFullState(): String {
        val root = JSONObject().apply {
            put("isRunning", ServiceState.isRunning)
            put("webVersion", WebSyncManager.getLocalWebVersion(activity))
            put("appVersion", AppUpdater.getCurrentVersionName(activity))
            put("logs", JSONArray(ServiceState.getLogs()))

            val btnActions = JSONArray()
            for (a in ButtonAction.entries) {
                btnActions.put(JSONObject().apply {
                    put("id", a.id)
                    put("label", a.label)
                })
            }
            put("buttonActions", btnActions)

            val tapObj = JSONObject()
            for (t in 1..4) {
                tapObj.put(t.toString(), ButtonConfig.getActionForTaps(activity, t).id)
            }
            put("tapActions", tapObj)

            put("assistantName", VoiceAssistantConfig.getAssistantName(activity))
            put("weatherCity", VoiceAssistantConfig.getWeatherCity(activity))
            put("alwaysListening", VoiceAssistantConfig.isAlwaysListening(activity))
            put("speakResponses", VoiceAssistantConfig.isSpeakResponsesEnabled(activity))
            put("selectedMicId", VoiceAssistantConfig.getSelectedMicId(activity))
            put("assistantMode", VoiceAssistantConfig.getAssistantMode(activity))
            put("geminiEnabled", VoiceAssistantConfig.isGeminiEnabled(activity))
            put("geminiApiKey", VoiceAssistantConfig.getGeminiApiKey(activity))
            put("geminiModel", VoiceAssistantConfig.getGeminiModel(activity))

            val geminiModelsArr = JSONArray()
            for (m in VoiceAssistantConfig.getAvailableGeminiModels(activity)) {
                geminiModelsArr.put(JSONObject().apply {
                    put("id", m.id)
                    put("displayName", m.displayName)
                })
            }
            put("geminiModels", geminiModelsArr)
            put("microphones", buildMicrophonesArray())
            put("notes", JSONArray(VoiceAssistantConfig.getNotes(activity)))
            put("notificationAccess", NotificationStore.isAccessGranted(activity))

            val notifArr = JSONArray()
            for (n in NotificationStore.getAll()) {
                notifArr.put(JSONObject().apply {
                    put("appName", n.appName)
                    put("title", n.title)
                    put("text", n.text)
                })
            }
            put("activeNotifications", notifArr)

            put("tapWindowMs", ButtonConfig.getTapWindowMs(activity))
            put("vibrate", ButtonConfig.isVibrateEnabled(activity))
            put("keepAlive", ButtonConfig.isKeepAliveEnabled(activity))
            put("autoStartBoot", ButtonConfig.isAutoStartOnBoot(activity))
            put("autoStartHeadset", ButtonConfig.isAutoStartOnHeadset(activity))
            put("themeMode", ButtonConfig.getThemeMode(activity))

            val cmdArray = JSONArray()
            for (c in VoiceAssistantConfig.getCommands(activity)) {
                cmdArray.put(JSONObject().apply {
                    put("id", c.id)
                    put("phrase", c.phrase)
                    put("action", c.action.id)
                    put("description", c.describe())
                })
            }
            put("commands", cmdArray)
        }
        return root.toString()
    }

    @JavascriptInterface
    fun toggleService() {
        activity.runOnUiThread { activity.toggleServiceFromBridge() }
    }

    @JavascriptInterface
    fun toggleTestFlash() {
        activity.runOnUiThread { activity.toggleTestFlashFromBridge() }
    }

    @JavascriptInterface
    fun syncWebNow() {
        activity.runOnUiThread { activity.syncWeb(manual = true) }
    }

    @JavascriptInterface
    fun clearLogs() {
        ServiceState.clearLogs()
    }

    @JavascriptInterface
    fun testVoiceOnce() {
        activity.runOnUiThread { activity.testVoiceFromBridge() }
    }

    @JavascriptInterface
    fun setTapAction(taps: Int, actionId: String) {
        val action = ButtonAction.fromId(actionId)
        ButtonConfig.setActionForTaps(activity, taps, action)
        ServiceState.addLog("Configurado $taps toque(s) -> ${action.label}")
    }

    @JavascriptInterface
    fun setAssistantName(name: String) {
        VoiceAssistantConfig.setAssistantName(activity, name)
    }

    @JavascriptInterface
    fun setWeatherCity(city: String) {
        VoiceAssistantConfig.setWeatherCity(activity, city)
    }

    @JavascriptInterface
    fun setAlwaysListening(enabled: Boolean) {
        activity.runOnUiThread { activity.setAlwaysListeningFromBridge(enabled) }
    }

    @JavascriptInterface
    fun setSpeakResponses(enabled: Boolean) {
        VoiceAssistantConfig.setSpeakResponsesEnabled(activity, enabled)
    }

    @JavascriptInterface
    fun setTapWindowMs(ms: Long) {
        ButtonConfig.setTapWindowMs(activity, ms)
    }

    @JavascriptInterface
    fun setVibrate(enabled: Boolean) {
        ButtonConfig.setVibrateEnabled(activity, enabled)
    }

    @JavascriptInterface
    fun setKeepAlive(enabled: Boolean) {
        ButtonConfig.setKeepAliveEnabled(activity, enabled)
        if (ServiceState.isRunning) {
            val intent = Intent(activity, HeadsetButtonService::class.java).apply {
                action = HeadsetButtonService.ACTION_REFRESH_CONFIG
            }
            activity.startService(intent)
        }
    }

    @JavascriptInterface
    fun getVoiceActions(): String {
        val arr = JSONArray()
        for (a in VoiceCommandAction.entries) {
            arr.put(JSONObject().apply {
                put("id", a.id)
                put("label", a.label)
            })
        }
        return arr.toString()
    }

    @JavascriptInterface
    fun getInstalledApps(): String {
        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val pm = activity.packageManager
        val apps = pm.queryIntentActivities(launcherIntent, 0)
            .map { info ->
                info.loadLabel(pm).toString() to info.activityInfo.packageName
            }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }

        val arr = JSONArray()
        for ((name, pkg) in apps) {
            arr.put(JSONObject().apply {
                put("name", name)
                put("pkg", pkg)
            })
        }
        return arr.toString()
    }

    @JavascriptInterface
    fun getContacts(): String {
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.READ_CONTACTS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            activity.runOnUiThread { activity.requestCallAndContactsPermissions() }
            return "[]"
        }

        val whatsappNames = HashSet<String>()
        activity.contentResolver.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(ContactsContract.Data.DISPLAY_NAME),
            "${ContactsContract.Data.MIMETYPE} = ?",
            arrayOf("vnd.android.cursor.item/vnd.com.whatsapp.voip.call"),
            null
        )?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(ContactsContract.Data.DISPLAY_NAME)
            while (cursor.moveToNext()) {
                val waName = cursor.getString(nameIdx)?.trim().orEmpty()
                if (waName.isNotEmpty()) {
                    whatsappNames.add(VoiceAssistantConfig.normalizeText(waName))
                }
            }
        }

        val arr = JSONArray()
        val seen = HashSet<String>()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        activity.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            null,
            null,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
        )?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameIdx)?.trim().orEmpty()
                val num = cursor.getString(numIdx)?.trim().orEmpty()
                if (name.isNotEmpty() && num.isNotEmpty() && seen.add("$name|$num")) {
                    val hasWa = whatsappNames.contains(VoiceAssistantConfig.normalizeText(name))
                    arr.put(JSONObject().apply {
                        put("name", name)
                        put("phone", num)
                        put("hasWhatsApp", hasWa)
                    })
                }
            }
        }
        return arr.toString()
    }

    @JavascriptInterface
    fun addVoiceCommand(
        actionId: String,
        phrase: String,
        pkg: String,
        appName: String,
        contactName: String,
        phone: String
    ) {
        val action = VoiceCommandAction.fromId(actionId)
        if (action == VoiceCommandAction.CALL_PHONE ||
            action == VoiceCommandAction.CALL_WHATSAPP ||
            action == VoiceCommandAction.CALL_AUTO
        ) {
            activity.runOnUiThread { activity.requestCallAndContactsPermissions() }
        }
        val cmd = VoiceCommand(
            id = UUID.randomUUID().toString(),
            phrase = phrase.trim(),
            action = action,
            targetPackage = pkg.ifBlank { null },
            targetAppName = appName.ifBlank { null },
            targetContactName = contactName.ifBlank { null },
            targetPhone = phone.ifBlank { null }
        )
        VoiceAssistantConfig.addCommand(activity, cmd)
        ServiceState.addLog("Nuevo comando: \"${cmd.phrase}\" -> ${cmd.describe()}")
    }

    private fun buildMicrophonesArray(): JSONArray {
        val arr = JSONArray()
        arr.put(JSONObject().apply {
            put("id", -1)
            put("label", "Automático (Sistema)")
        })
        try {
            val audioManager = activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val devices = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
            for (d in devices) {
                val typeLabel = when (d.type) {
                    AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Micrófono del teléfono"
                    AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Audífonos con cable"
                    AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth (Llamada/SCO)"
                    AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth LE"
                    AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "Micrófono USB"
                    else -> "Micrófono (${d.type})"
                }
                val product = d.productName?.toString()?.trim().orEmpty()
                val label = if (product.isNotEmpty() && !product.equals("Android", ignoreCase = true)) {
                    "$typeLabel - $product"
                } else {
                    typeLabel
                }
                arr.put(JSONObject().apply {
                    put("id", d.id)
                    put("label", label)
                })
            }
        } catch (_: Exception) {
        }
        return arr
    }

    @JavascriptInterface
    fun setSelectedMicId(micId: Int) {
        VoiceAssistantConfig.setSelectedMicId(activity, micId)
        ServiceState.addLog("Micrófono seleccionado ID: $micId")
    }

    @JavascriptInterface
    fun setGeminiEnabled(enabled: Boolean) {
        VoiceAssistantConfig.setGeminiEnabled(activity, enabled)
    }

    @JavascriptInterface
    fun setAssistantMode(mode: String) {
        VoiceAssistantConfig.setAssistantMode(activity, mode)
        ServiceState.addLog("Modo de asistente: $mode")
    }

    @JavascriptInterface
    fun setGeminiApiKey(key: String) {
        VoiceAssistantConfig.setGeminiApiKey(activity, key)
    }

    @JavascriptInterface
    fun setGeminiModel(model: String) {
        VoiceAssistantConfig.setGeminiModel(activity, model)
    }

    @JavascriptInterface
    fun fetchGeminiModels() {
        Executors.newSingleThreadExecutor().execute {
            try {
                val key = VoiceAssistantConfig.getGeminiApiKey(activity)
                val models = GeminiAssistantClient.listAvailableModels(key)
                if (models.isEmpty()) {
                    throw IllegalStateException("La API no devolvió modelos compatibles con generateContent")
                }
                VoiceAssistantConfig.setAvailableGeminiModels(activity, models)

                val current = VoiceAssistantConfig.getGeminiModel(activity)
                if (models.none { it.id == current }) {
                    val preferred = models.firstOrNull {
                        it.id.contains("flash", ignoreCase = true)
                    } ?: models.first()
                    VoiceAssistantConfig.setGeminiModel(activity, preferred.id)
                }

                val msg = "Modelos Gemini detectados: ${models.size}"
                ServiceState.addLog("Prueba Gemini: $msg")
                activity.runOnUiThread {
                    Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                ServiceState.addLog("Prueba Gemini ERROR: ${e.message}")
                activity.runOnUiThread {
                    Toast.makeText(activity, "Error detectando modelos: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    @JavascriptInterface
    fun testGemini() {
        Executors.newSingleThreadExecutor().execute {
            try {
                val res = GeminiAssistantClient.ask(
                    activity,
                    "Responde únicamente en reply: Conexión exitosa con Gemini, con actions vacío."
                )
                val msg = res.reply.ifBlank { "Conexión exitosa con Gemini" }
                ServiceState.addLog("Prueba Gemini OK: $msg")
                activity.runOnUiThread {
                    Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                ServiceState.addLog("Prueba Gemini ERROR: ${e.message}")
                activity.runOnUiThread {
                    Toast.makeText(activity, "Error Gemini: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    @JavascriptInterface
    fun removeNoteAt(index: Int) {
        VoiceAssistantConfig.removeNoteAt(activity, index)
    }

    @JavascriptInterface
    fun openNotificationAccessSettings() {
        activity.runOnUiThread {
            try {
                activity.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (_: Exception) {
            }
        }
    }

    @JavascriptInterface
    fun openBatteryOptimizationSettings() {
        activity.runOnUiThread {
            try {
                activity.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
            }
        }
    }

    @JavascriptInterface
    fun setAutoStartBoot(enabled: Boolean) {
        ButtonConfig.setAutoStartOnBoot(activity, enabled)
    }

    @JavascriptInterface
    fun setAutoStartHeadset(enabled: Boolean) {
        ButtonConfig.setAutoStartOnHeadset(activity, enabled)
    }

    @JavascriptInterface
    fun setThemeMode(mode: String) {
        ButtonConfig.setThemeMode(activity, mode)
    }

    @JavascriptInterface
    fun exportConfigJson(): String {
        return VoiceAssistantConfig.exportAllJson(activity)
    }

    @JavascriptInterface
    fun importConfigJson(json: String): Boolean {
        return VoiceAssistantConfig.importAllJson(activity, json)
    }

    @JavascriptInterface
    fun removeVoiceCommand(id: String) {
        VoiceAssistantConfig.removeCommand(activity, id)
    }
}
