package com.example.tomatebutton

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.speech.tts.TextToSpeech
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class VoiceCommandExecutor(
    private val context: Context,
    private val onToggleFlashlight: () -> Unit,
    private val onMediaPlayPause: () -> Unit,
    private val onMediaNext: () -> Unit,
    private val onFindPhone: () -> Unit
) {
    interface Callbacks {
        fun onCommandExecuted(command: VoiceCommand)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val res = tts?.setLanguage(Locale("es", "ES"))
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.setLanguage(Locale.getDefault())
                }
                ttsReady = true
            }
        }
    }

    fun processRecognizedTexts(candidates: List<String>, requireWakeWord: Boolean): Boolean {
        if (candidates.isEmpty()) return false

        val wakeWord = VoiceAssistantConfig.normalizeText(VoiceAssistantConfig.getAssistantName(context))
        val commands = VoiceAssistantConfig.getCommands(context)
        if (commands.isEmpty()) {
            if (!requireWakeWord) {
                respond("No hay comandos configurados")
            }
            return false
        }

        for (raw in candidates) {
            val normalized = VoiceAssistantConfig.normalizeText(raw)
            if (normalized.isBlank()) continue

            val commandText = if (requireWakeWord) {
                val idx = normalized.indexOf(wakeWord)
                if (idx == -1) continue
                normalized.substring(idx + wakeWord.length).trim()
            } else {
                normalized
            }

            if (commandText.isBlank()) {
                if (requireWakeWord) {
                    ServiceState.addLog("Voz: '$raw' (solo nombre detectado)")
                    respond("Dime el comando")
                    return true
                }
                continue
            }

            val matched = findBestCommand(commandText, commands)
            if (matched != null) {
                ServiceState.addLog("Voz reconocida: \"$raw\" -> ${matched.describe()}")
                executeCommand(matched, commandText)
                return true
            }
        }

        val first = candidates.firstOrNull().orEmpty()
        if (!requireWakeWord) {
            ServiceState.addLog("Voz no reconocida: \"$first\"")
            respond("No encontré un comando para: $first")
        } else {
            val normFirst = VoiceAssistantConfig.normalizeText(first)
            if (normFirst.contains(wakeWord)) {
                ServiceState.addLog("Voz con nombre pero sin comando válido: \"$first\"")
                respond("No entendí ese comando")
                return true
            }
        }
        return false
    }

    private fun findBestCommand(spoken: String, commands: List<VoiceCommand>): VoiceCommand? {
        var bestCommand: VoiceCommand? = null
        var bestScore = 0.0

        for (cmd in commands) {
            val target = VoiceAssistantConfig.normalizeText(cmd.phrase)
            if (target.isBlank()) continue

            if (spoken == target) return cmd
            if (spoken.contains(target)) {
                val score = 0.95 + (target.length.toDouble() / (spoken.length + 1) * 0.04)
                if (score > bestScore) {
                    bestScore = score
                    bestCommand = cmd
                }
                continue
            }

            val targetWords = target.split(" ").filter { it.length > 1 }.toSet()
            val spokenWords = spoken.split(" ").filter { it.length > 1 }.toSet()
            if (targetWords.isNotEmpty() && spokenWords.isNotEmpty()) {
                val intersection = targetWords.intersect(spokenWords).size.toDouble()
                val score = intersection / targetWords.size.toDouble()
                if (score >= 0.7 && score > bestScore) {
                    bestScore = score
                    bestCommand = cmd
                }
            }
        }

        return bestCommand
    }

    private fun executeCommand(command: VoiceCommand, spokenNormalized: String) {
        when (command.action) {
            VoiceCommandAction.OPEN_APP -> openTargetApp(command)
            VoiceCommandAction.CALL_PHONE -> callByPhone(command, spokenNormalized)
            VoiceCommandAction.CALL_WHATSAPP -> callByWhatsApp(command, spokenNormalized)
            VoiceCommandAction.CALL_AUTO -> callSmart(command, spokenNormalized)
            VoiceCommandAction.TELL_TIME -> tellTime()
            VoiceCommandAction.TELL_DATE -> tellDate()
            VoiceCommandAction.TELL_WEATHER -> tellWeather()
            VoiceCommandAction.TELL_BATTERY -> tellBattery()
            VoiceCommandAction.TOGGLE_FLASHLIGHT -> {
                onToggleFlashlight()
                respond("Listo")
            }
            VoiceCommandAction.MEDIA_PLAY_PAUSE -> onMediaPlayPause()
            VoiceCommandAction.MEDIA_NEXT -> onMediaNext()
            VoiceCommandAction.FIND_PHONE -> onFindPhone()
        }
    }

    private fun callByPhone(command: VoiceCommand, spokenNormalized: String) {
        val fixedPhone = command.targetPhone
        val fixedName = command.targetContactName

        if (!fixedPhone.isNullOrBlank()) {
            launchPhoneCall(fixedPhone, fixedName ?: fixedPhone)
            return
        }

        val queryName = if (!fixedName.isNullOrBlank()) {
            fixedName
        } else {
            extractDynamicTarget(spokenNormalized, command.phrase)
        }

        if (queryName.isBlank()) {
            respond("Dime a quién quieres llamar")
            return
        }

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            respond("Falta permiso de contactos para buscar a $queryName")
            return
        }

        val match = findPhoneContactByName(queryName)
        if (match == null) {
            respond("No encontré el contacto $queryName")
            return
        }
        launchPhoneCall(match.second, match.first)
    }

    private fun launchPhoneCall(phoneNumber: String, displayName: String) {
        val hasCallPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED

        val action = if (hasCallPermission) Intent.ACTION_CALL else Intent.ACTION_DIAL
        try {
            val intent = Intent(action, Uri.parse("tel:${Uri.encode(phoneNumber)}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            if (hasCallPermission) {
                respond("Llamando a $displayName")
            } else {
                respond("Falta permiso de teléfono, abriendo marcador para $displayName")
            }
        } catch (e: Exception) {
            Log.e("TomateVoice", "Error iniciando llamada telefónica", e)
            respond("No se pudo iniciar la llamada")
        }
    }

    private fun callSmart(command: VoiceCommand, spokenNormalized: String) {
        val queryName = if (!command.targetContactName.isNullOrBlank()) {
            command.targetContactName
        } else {
            extractDynamicTarget(spokenNormalized, command.phrase)
        }

        if (queryName.isBlank()) {
            respond("Dime a quién quieres llamar")
            return
        }

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS)
            == PackageManager.PERMISSION_GRANTED
        ) {
            val waMatch = findWhatsAppVoipContact(queryName)
            if (waMatch != null && tryLaunchWhatsAppCall(waMatch.first, waMatch.second)) {
                return
            }
        }

        callByPhone(command, spokenNormalized)
    }

    private fun tryLaunchWhatsAppCall(displayName: String, dataId: Long): Boolean {
        val uri = Uri.parse("content://com.android.contacts/data/$dataId")
        val mime = "vnd.android.cursor.item/vnd.com.whatsapp.voip.call"
        val packagesToTry = listOf("com.whatsapp", "com.whatsapp.w4b", null)

        for (pkg in packagesToTry) {
            try {
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mime)
                    if (pkg != null) setPackage(pkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                respond("Llamando por WhatsApp a $displayName")
                return true
            } catch (_: Exception) {
            }
        }
        return false
    }

    private fun callByWhatsApp(command: VoiceCommand, spokenNormalized: String) {
        val queryName = if (!command.targetContactName.isNullOrBlank()) {
            command.targetContactName
        } else {
            extractDynamicTarget(spokenNormalized, command.phrase)
        }

        if (queryName.isBlank()) {
            respond("Dime a quién llamar por WhatsApp")
            return
        }

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            respond("Falta permiso de contactos para buscar a $queryName en WhatsApp")
            return
        }

        val match = findWhatsAppVoipContact(queryName)
        if (match == null) {
            respond("No encontré a $queryName con llamada de WhatsApp en tus contactos")
            return
        }

        if (!tryLaunchWhatsAppCall(match.first, match.second)) {
            respond("No se pudo abrir WhatsApp para llamar a ${match.first}")
        }
    }

    private fun extractDynamicTarget(spokenNormalized: String, commandPhrase: String): String {
        val normCmd = VoiceAssistantConfig.normalizeText(commandPhrase)
        val idx = spokenNormalized.indexOf(normCmd)
        if (idx == -1) return ""
        return spokenNormalized.substring(idx + normCmd.length).trim()
    }

    private fun findPhoneContactByName(queryName: String): Pair<String, String>? {
        val normQuery = VoiceAssistantConfig.normalizeText(queryName)
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        var containsMatch: Pair<String, String>? = null
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            null,
            null,
            null
        )?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameIdx) ?: continue
                val number = cursor.getString(numIdx) ?: continue
                val normName = VoiceAssistantConfig.normalizeText(name)
                if (normName == normQuery) {
                    return name to number
                }
                if (containsMatch == null && normName.contains(normQuery)) {
                    containsMatch = name to number
                }
            }
        }
        return containsMatch
    }

    private fun findWhatsAppVoipContact(queryName: String): Pair<String, Long>? {
        val normQuery = VoiceAssistantConfig.normalizeText(queryName)
        val projection = arrayOf(
            ContactsContract.Data._ID,
            ContactsContract.Data.DISPLAY_NAME
        )
        val selection = "${ContactsContract.Data.MIMETYPE} = ?"
        val selectionArgs = arrayOf("vnd.android.cursor.item/vnd.com.whatsapp.voip.call")

        var containsMatch: Pair<String, Long>? = null
        context.contentResolver.query(
            ContactsContract.Data.CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            null
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndex(ContactsContract.Data._ID)
            val nameIdx = cursor.getColumnIndex(ContactsContract.Data.DISPLAY_NAME)
            while (cursor.moveToNext()) {
                val dataId = cursor.getLong(idIdx)
                val name = cursor.getString(nameIdx) ?: continue
                val normName = VoiceAssistantConfig.normalizeText(name)
                if (normName == normQuery) {
                    return name to dataId
                }
                if (containsMatch == null && normName.contains(normQuery)) {
                    containsMatch = name to dataId
                }
            }
        }
        return containsMatch
    }

    private fun openTargetApp(command: VoiceCommand) {
        val pkg = command.targetPackage
        if (pkg.isNullOrBlank()) {
            respond("Este comando no tiene una aplicación asignada")
            return
        }
        try {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launchIntent)
                respond("Abriendo ${command.targetAppName ?: "aplicación"}")
            } else {
                respond("No se pudo abrir ${command.targetAppName ?: pkg}")
            }
        } catch (e: Exception) {
            Log.e("TomateVoice", "Error abriendo app $pkg", e)
            respond("Android bloqueó abrir la aplicación en segundo plano")
        }
    }

    private fun tellTime() {
        val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        respond("Son las $time")
    }

    private fun tellDate() {
        val date = SimpleDateFormat("EEEE d 'de' MMMM 'de' yyyy", Locale("es", "ES")).format(Date())
        respond("Hoy es $date")
    }

    private fun tellBattery() {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val msg = if (pct >= 0) {
            if (charging) "Batería al $pct por ciento, cargando" else "Batería al $pct por ciento"
        } else {
            "No pude leer el nivel de batería"
        }
        respond(msg)
    }

    private fun tellWeather() {
        val city = VoiceAssistantConfig.getWeatherCity(context)
        respond("Consultando el clima")
        executor.execute {
            try {
                val encodedCity = if (city.isNotEmpty()) URLEncoder.encode(city, "UTF-8") else ""
                val urlStr = if (encodedCity.isNotEmpty()) {
                    "https://wttr.in/$encodedCity?format=%l:+%t,+%C&lang=es"
                } else {
                    "https://wttr.in/?format=%l:+%t,+%C&lang=es"
                }
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("User-Agent", "curl/8.0")
                }
                val result = try {
                    if (conn.responseCode in 200..299) {
                        conn.inputStream.bufferedReader().use { it.readText().trim() }
                    } else {
                        throw IllegalStateException("HTTP ${conn.responseCode}")
                    }
                } finally {
                    conn.disconnect()
                }
                val cleanResult = result.replace("+", "")
                ServiceState.addLog("Clima: $cleanResult")
                respond(cleanResult)
            } catch (e: Exception) {
                Log.e("TomateVoice", "Error consultando clima", e)
                respond("No pude obtener el clima sin conexión")
            }
        }
    }

    fun respond(message: String) {
        mainHandler.post {
            Toast.makeText(context.applicationContext, message, Toast.LENGTH_SHORT).show()
            if (VoiceAssistantConfig.isSpeakResponsesEnabled(context) && ttsReady) {
                tts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "tomate_tts_${System.currentTimeMillis()}")
            }
        }
    }

    fun shutdown() {
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        executor.shutdownNow()
    }
}
