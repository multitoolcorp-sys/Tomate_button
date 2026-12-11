package com.example.tomatebutton

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.webkit.JavascriptInterface
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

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
            put("tapWindowMs", ButtonConfig.getTapWindowMs(activity))
            put("vibrate", ButtonConfig.isVibrateEnabled(activity))
            put("keepAlive", ButtonConfig.isKeepAliveEnabled(activity))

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

    @JavascriptInterface
    fun removeVoiceCommand(id: String) {
        VoiceAssistantConfig.removeCommand(activity, id)
    }
}
