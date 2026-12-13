package com.example.tomatebutton

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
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
        val mode = VoiceAssistantConfig.getAssistantMode(context)
        val hasGeminiKey = VoiceAssistantConfig.getGeminiApiKey(context).isNotBlank()

        if (mode == "gemini" && hasGeminiKey) {
            return dispatchToGemini(candidates, requireWakeWord, wakeWord)
        }

        val commands = VoiceAssistantConfig.getCommands(context)
        var firstValidPrompt = ""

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

            if (firstValidPrompt.isEmpty()) {
                firstValidPrompt = if (requireWakeWord) commandText else raw.trim()
            }

            val matched = findBestCommand(commandText, commands)
            if (matched != null) {
                ServiceState.addLog("Voz reconocida: \"$raw\" -> ${matched.describe()}")
                executeCommand(matched, commandText)
                return true
            }
        }

        if (mode == "hybrid" && hasGeminiKey && firstValidPrompt.isNotBlank()) {
            askGeminiAndExecute(firstValidPrompt)
            return true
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
            VoiceCommandAction.WHATSAPP_MESSAGE -> sendWhatsAppMessage(command, spokenNormalized)
            VoiceCommandAction.LIST_NOTIFICATIONS -> listNotifications()
            VoiceCommandAction.READ_NOTIFICATION -> readOneNotification(command, spokenNormalized)
            VoiceCommandAction.SET_TIMER -> setTimerFromSpeech(command, spokenNormalized)
            VoiceCommandAction.ADD_NOTE -> addVoiceNote(command, spokenNormalized)
            VoiceCommandAction.READ_NOTES -> readVoiceNotes()
            VoiceCommandAction.VOLUME_UP -> adjustVolume(AudioManager.ADJUST_RAISE, "Subiendo volumen")
            VoiceCommandAction.VOLUME_DOWN -> adjustVolume(AudioManager.ADJUST_LOWER, "Bajando volumen")
            VoiceCommandAction.VOLUME_MUTE -> adjustVolume(AudioManager.ADJUST_TOGGLE_MUTE, "Alternando silencio")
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

    private fun dispatchToGemini(
        candidates: List<String>,
        requireWakeWord: Boolean,
        wakeWord: String
    ): Boolean {
        for (raw in candidates) {
            val normalized = VoiceAssistantConfig.normalizeText(raw)
            if (normalized.isBlank()) continue
            val prompt = if (requireWakeWord) {
                val idx = normalized.indexOf(wakeWord)
                if (idx == -1) continue
                normalized.substring(idx + wakeWord.length).trim()
            } else {
                raw.trim()
            }
            if (prompt.isBlank()) {
                if (requireWakeWord) {
                    ServiceState.addLog("Voz: '$raw' (solo nombre detectado)")
                    respond("Dime el comando")
                    return true
                }
                continue
            }
            askGeminiAndExecute(prompt)
            return true
        }
        return false
    }

    private fun askGeminiAndExecute(prompt: String) {
        ServiceState.addLog("Gemini: \"$prompt\"")
        executor.execute {
            try {
                val result = GeminiAssistantClient.ask(context, prompt)
                mainHandler.post {
                    if (result.reply.isNotBlank()) {
                        ServiceState.addLog("Gemini -> ${result.reply}")
                        respond(result.reply)
                    }
                    for (act in result.actions) {
                        ServiceState.addLog("Acción IA: ${act.type} ${act.target}".trim())
                        executeGeminiAction(act)
                    }
                }
            } catch (e: Exception) {
                Log.e("TomateVoice", "Error consultando Gemini", e)
                ServiceState.addLog("Error Gemini: ${e.message}")
                respond("Error con Gemini: ${e.message}")
            }
        }
    }

    private fun executeGeminiAction(act: GeminiAction) {
        when (act.type) {
            "toggle_flashlight" -> onToggleFlashlight()
            "media_play_pause" -> onMediaPlayPause()
            "media_next" -> onMediaNext()
            "find_phone" -> onFindPhone()
            "tell_weather" -> tellWeather()
            "tell_time" -> tellTime()
            "tell_date" -> tellDate()
            "tell_battery" -> tellBattery()
            "read_notes" -> readVoiceNotes()
            "list_notifications" -> listNotifications()
            "read_notification" -> {
                val cmd = VoiceCommand("gemini", "", VoiceCommandAction.READ_NOTIFICATION)
                readOneNotification(cmd, act.target)
            }
            "volume_up" -> adjustVolume(AudioManager.ADJUST_RAISE, "")
            "volume_down" -> adjustVolume(AudioManager.ADJUST_LOWER, "")
            "volume_mute" -> adjustVolume(AudioManager.ADJUST_TOGGLE_MUTE, "")
            "add_note" -> if (act.text.isNotBlank()) VoiceAssistantConfig.addNote(context, act.text)
            "set_timer" -> if (act.seconds > 0) {
                try {
                    val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                        putExtra(AlarmClock.EXTRA_LENGTH, act.seconds)
                        putExtra(AlarmClock.EXTRA_MESSAGE, "Tomate Button")
                        putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                } catch (_: Exception) {
                }
            }
            "open_app" -> if (act.target.isNotBlank()) openAppByName(act.target)
            "call_auto" -> if (act.target.isNotBlank()) {
                val cmd = VoiceCommand("gemini", "", VoiceCommandAction.CALL_AUTO, targetContactName = act.target)
                callSmart(cmd, act.target)
            }
            "call_phone" -> if (act.target.isNotBlank()) {
                val cmd = VoiceCommand("gemini", "", VoiceCommandAction.CALL_PHONE, targetContactName = act.target)
                callByPhone(cmd, act.target)
            }
            "call_whatsapp" -> if (act.target.isNotBlank()) {
                val cmd = VoiceCommand("gemini", "", VoiceCommandAction.CALL_WHATSAPP, targetContactName = act.target)
                callByWhatsApp(cmd, act.target)
            }
            "whatsapp_message" -> if (act.target.isNotBlank()) {
                val cmd = VoiceCommand("gemini", "", VoiceCommandAction.WHATSAPP_MESSAGE, targetContactName = act.target)
                sendWhatsAppMessage(cmd, act.target)
            }
        }
    }

    private fun openAppByName(appNameQuery: String) {
        val normQuery = VoiceAssistantConfig.normalizeText(appNameQuery)
        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcherIntent, 0)
        val match = apps.firstOrNull { info ->
            VoiceAssistantConfig.normalizeText(info.loadLabel(pm).toString()) == normQuery
        } ?: apps.firstOrNull { info ->
            val label = VoiceAssistantConfig.normalizeText(info.loadLabel(pm).toString())
            val pkg = VoiceAssistantConfig.normalizeText(info.activityInfo.packageName)
            label.contains(normQuery) || pkg.contains(normQuery)
        }

        if (match == null) {
            ServiceState.addLog("App no encontrada: $appNameQuery")
            return
        }

        try {
            val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (launch != null) {
                context.startActivity(launch)
            }
        } catch (e: Exception) {
            ServiceState.addLog("Error abriendo ${match.activityInfo.packageName}: ${e.message}")
        }
    }

    private fun listNotifications() {
        if (!NotificationStore.isAccessGranted(context)) {
            respond("Activa el acceso a notificaciones en Ajustes")
            return
        }
        val list = NotificationStore.getAll()
        if (list.isEmpty()) {
            respond("No tienes notificaciones activas")
            return
        }
        val grouped = list.groupingBy { it.appName }.eachCount()
        val summary = grouped.entries.take(5).joinToString(", ") { "${it.value} de ${it.key}" }
        val msg = "Tienes ${list.size} notificaciones: $summary. Di leer seguido de la aplicación."
        ServiceState.addLog(msg)
        respond(msg)
    }

    private fun readOneNotification(command: VoiceCommand, spokenNormalized: String) {
        if (!NotificationStore.isAccessGranted(context)) {
            respond("Activa el acceso a notificaciones en Ajustes")
            return
        }
        val list = NotificationStore.getAll()
        if (list.isEmpty()) {
            respond("No hay notificaciones para leer")
            return
        }

        val rawExtra = extractDynamicTarget(spokenNormalized, command.phrase)
        val stopWords = setOf(
            "la", "el", "los", "las", "de", "del", "una", "un",
            "notificacion", "notificaciones", "mensaje", "mensajes", "app", "aplicacion"
        )
        val tokens = rawExtra.split(" ")
            .map { it.trim() }
            .filter { it.isNotEmpty() && it !in stopWords }

        val chosen: StoredNotification? = if (tokens.isNotEmpty()) {
            val cleanQuery = tokens.joinToString(" ")
            val numberMatch = Regex("\\b(\\d+)\\b").find(cleanQuery)?.groupValues?.get(1)?.toIntOrNull()
            val ordinalIndex = when {
                numberMatch != null -> numberMatch - 1
                cleanQuery.contains("primera") || cleanQuery.contains("ultimo") || cleanQuery.contains("ultima") -> 0
                cleanQuery.contains("segunda") -> 1
                cleanQuery.contains("tercera") -> 2
                else -> -1
            }

            if (ordinalIndex in list.indices) {
                list[ordinalIndex]
            } else {
                findBestNotification(list, tokens, cleanQuery)
            }
        } else {
            list.first()
        }

        if (chosen == null) {
            val availableApps = list.map { it.appName }.distinct().take(4).joinToString(", ")
            val queryLabel = tokens.joinToString(" ")
            val msg = "No encontré notificaciones de $queryLabel. Tienes de: $availableApps"
            ServiceState.addLog(msg)
            respond(msg)
            return
        }

        val bodyPart = if (chosen.text.isNotBlank()) chosen.text else "sin descripción"
        val titlePart = if (chosen.title.isNotBlank()) "${chosen.title}, " else ""
        val msg = "Notificación de ${chosen.appName}: $titlePart$bodyPart"
        ServiceState.addLog(msg)
        respond(msg)
    }

    private fun findBestNotification(
        list: List<StoredNotification>,
        tokens: List<String>,
        cleanQuery: String
    ): StoredNotification? {
        var best: StoredNotification? = null
        var bestScore = 0

        for (item in list) {
            val app = VoiceAssistantConfig.normalizeText(item.appName)
            val title = VoiceAssistantConfig.normalizeText(item.title)
            val text = VoiceAssistantConfig.normalizeText(item.text)
            val pkg = VoiceAssistantConfig.normalizeText(item.packageName)

            var score = 0
            if (app == cleanQuery) score += 100
            else if (app.contains(cleanQuery)) score += 70
            else if (pkg.contains(cleanQuery)) score += 50

            if (title.contains(cleanQuery)) score += 45
            if (text.contains(cleanQuery)) score += 25

            for (t in tokens) {
                if (app.contains(t)) score += 30
                if (title.contains(t)) score += 20
                if (text.contains(t)) score += 10
            }

            if (score > bestScore) {
                bestScore = score
                best = item
            }
        }
        return if (bestScore > 0) best else null
    }

    private fun setTimerFromSpeech(command: VoiceCommand, spokenNormalized: String) {
        val tail = extractDynamicTarget(spokenNormalized, command.phrase).ifBlank { spokenNormalized }
        val number = Regex("\\b(\\d+)\\b").find(tail)?.groupValues?.get(1)?.toIntOrNull()
        if (number == null || number <= 0) {
            respond("Dime el tiempo del temporizador, por ejemplo 5 minutos")
            return
        }
        val seconds = when {
            tail.contains("hora") -> number * 3600
            tail.contains("segundo") -> number
            else -> number * 60
        }
        try {
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                putExtra(AlarmClock.EXTRA_MESSAGE, "Tomate Button")
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            val label = when {
                tail.contains("hora") -> "$number hora(s)"
                tail.contains("segundo") -> "$number segundos"
                else -> "$number minutos"
            }
            respond("Temporizador de $label iniciado")
        } catch (e: Exception) {
            Log.e("TomateVoice", "Error creando temporizador", e)
            respond("No se pudo iniciar el temporizador")
        }
    }

    private fun addVoiceNote(command: VoiceCommand, spokenNormalized: String) {
        val noteText = extractDynamicTarget(spokenNormalized, command.phrase)
        if (noteText.isBlank()) {
            respond("Dime qué quieres anotar")
            return
        }
        VoiceAssistantConfig.addNote(context, noteText)
        respond("Nota guardada: $noteText")
    }

    private fun readVoiceNotes() {
        val notes = VoiceAssistantConfig.getNotes(context)
        if (notes.isEmpty()) {
            respond("No tienes notas guardadas")
            return
        }
        val joined = notes.take(5).mapIndexed { idx, n -> "${idx + 1}: $n" }.joinToString(". ")
        respond("Tus notas son: $joined")
    }

    private fun adjustVolume(direction: Int, feedback: String) {
        try {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audioManager.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                direction,
                AudioManager.FLAG_SHOW_UI
            )
            if (feedback.isNotEmpty()) respond(feedback)
        } catch (e: Exception) {
            Log.e("TomateVoice", "Error ajustando volumen", e)
        }
    }

    private fun sendWhatsAppMessage(command: VoiceCommand, spokenNormalized: String) {
        var phone = command.targetPhone
        var name = command.targetContactName

        if (phone.isNullOrBlank()) {
            val query = extractDynamicTarget(spokenNormalized, command.phrase)
            if (query.isBlank()) {
                respond("Dime a quién enviar el mensaje")
                return
            }
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                respond("Falta permiso de contactos")
                return
            }
            val match = findPhoneContactByName(query)
            if (match == null) {
                respond("No encontré el contacto $query")
                return
            }
            name = match.first
            phone = match.second
        }

        val cleanDigits = phone.replace(Regex("[^0-9+]"), "")
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$cleanDigits")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            respond("Abriendo chat de WhatsApp con ${name ?: cleanDigits}")
        } catch (e: Exception) {
            respond("No se pudo abrir WhatsApp")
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
