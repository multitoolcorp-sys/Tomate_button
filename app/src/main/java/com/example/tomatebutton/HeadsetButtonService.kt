package com.example.tomatebutton

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.MediaStore
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import android.view.KeyEvent
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media.session.MediaButtonReceiver
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

object ServiceState {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val logs = ArrayDeque<String>(30)

    @Volatile
    var isRunning: Boolean = false
        private set

    fun setRunning(running: Boolean) {
        isRunning = running
        notifyListeners()
    }

    fun addLog(message: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        synchronized(logs) {
            if (logs.size >= 25) {
                logs.removeLast()
            }
            logs.addFirst("[$time] $message")
        }
        notifyListeners()
    }

    fun getLogs(): List<String> = synchronized(logs) { logs.toList() }

    fun clearLogs() {
        synchronized(logs) { logs.clear() }
        notifyListeners()
    }

    fun addListener(listener: () -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyListeners() {
        mainHandler.post {
            for (listener in listeners) {
                listener()
            }
        }
    }
}

class HeadsetButtonService : Service() {

    companion object {
        const val ACTION_STOP = "com.example.tomatebutton.ACTION_STOP"
        const val ACTION_REFRESH_CONFIG = "com.example.tomatebutton.ACTION_REFRESH_CONFIG"
        const val ACTION_START_VOICE_ONCE = "com.example.tomatebutton.ACTION_START_VOICE_ONCE"
        private const val CHANNEL_ID = "tomate_button_channel"
        private const val NOTIFICATION_ID = 1001
        private const val TAG = "TomateButton"
    }

    private lateinit var mediaSession: MediaSessionCompat
    private lateinit var voiceExecutor: VoiceCommandExecutor
    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false
    private var singleShotVoiceMode = false

    private var silentTrack: AudioTrack? = null
    private var isFlashOn = false
    private var torchCameraId: String? = null

    private var tapCount = 0
    private val handler = Handler(Looper.getMainLooper())

    private val restartAlwaysListeningRunnable = Runnable {
        if (ServiceState.isRunning &&
            VoiceAssistantConfig.isAlwaysListening(this) &&
            !singleShotVoiceMode &&
            !isListening
        ) {
            startVoiceListening(singleShot = false)
        }
    }

    private val executeActionRunnable = Runnable {
        val totalTaps = tapCount
        tapCount = 0
        handleDetectedTaps(totalTaps)
    }

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == torchCameraId) {
                isFlashOn = enabled
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        initTorchCamera()
        voiceExecutor = VoiceCommandExecutor(
            context = this,
            onToggleFlashlight = { toggleFlashlight() },
            onMediaPlayPause = { forwardMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) },
            onMediaNext = { forwardMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT) },
            onFindPhone = { playAlertTone() }
        )
        startForegroundServiceNotification()
        if (ButtonConfig.isKeepAliveEnabled(this)) {
            startSilentAudioKeepAlive()
        }
        setupMediaSession()
        ServiceState.setRunning(true)
        ServiceState.addLog("Servicio iniciado y escuchando")
        if (VoiceAssistantConfig.isAlwaysListening(this)) {
            handler.postDelayed(restartAlwaysListeningRunnable, 500L)
        }
    }

    private fun initTorchCamera() {
        try {
            val cameraManager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            var fallbackId: String? = null
            for (id in cameraManager.cameraIdList) {
                val chars = cameraManager.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                if (!hasFlash) continue
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                if (facing == CameraCharacteristics.LENS_FACING_BACK) {
                    torchCameraId = id
                    break
                } else if (fallbackId == null) {
                    fallbackId = id
                }
            }
            if (torchCameraId == null) {
                torchCameraId = fallbackId
            }
            cameraManager.registerTorchCallback(torchCallback, handler)
        } catch (e: Exception) {
            Log.e(TAG, "No se pudo inicializar la linterna", e)
        }
    }

    private fun setupMediaSession() {
        mediaSession = MediaSessionCompat(this, "TomateHeadsetSession").apply {
            setFlags(
                MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS
            )

            setPlaybackState(
                PlaybackStateCompat.Builder()
                    .setActions(
                        PlaybackStateCompat.ACTION_PLAY or
                            PlaybackStateCompat.ACTION_PAUSE or
                            PlaybackStateCompat.ACTION_PLAY_PAUSE or
                            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
                    )
                    .setState(PlaybackStateCompat.STATE_PLAYING, 0, 1.0f)
                    .build()
            )

            setCallback(object : MediaSessionCompat.Callback() {
                override fun onMediaButtonEvent(mediaButtonEvent: Intent?): Boolean {
                    val keyEvent: KeyEvent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        mediaButtonEvent?.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        mediaButtonEvent?.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
                    }

                    if (keyEvent != null && keyEvent.action == KeyEvent.ACTION_DOWN && keyEvent.repeatCount == 0) {
                        processKeyCode(keyEvent.keyCode)
                    }
                    return true
                }
            })

            isActive = true
        }
    }

    private fun processKeyCode(keyCode: Int) {
        val keyName = KeyEvent.keyCodeToString(keyCode)
        Log.d(TAG, "KeyCode recibido: $keyCode ($keyName)")

        val tapsToAdd = when (keyCode) {
            KeyEvent.KEYCODE_HEADSETHOOK,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE -> 1
            KeyEvent.KEYCODE_MEDIA_NEXT -> 2
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> 3
            else -> 0
        }

        if (tapsToAdd > 0) {
            tapCount += tapsToAdd
            val windowMs = ButtonConfig.getTapWindowMs(this)
            handler.removeCallbacks(executeActionRunnable)
            handler.postDelayed(executeActionRunnable, windowMs)
        } else {
            ServiceState.addLog("Tecla ignorada: $keyName ($keyCode)")
        }
    }

    private fun handleDetectedTaps(count: Int) {
        Log.i(TAG, "Total de toques detectados: $count")
        if (ButtonConfig.isVibrateEnabled(this)) {
            vibrateFeedback()
        }

        val action = ButtonConfig.getActionForTaps(this, count)
        ServiceState.addLog("$count toque(s) -> ${action.label}")

        when (action) {
            ButtonAction.NONE -> Unit
            ButtonAction.TOAST -> showToast("$count toque(s) detectado(s)")
            ButtonAction.FLASHLIGHT -> {
                toggleFlashlight()
                showToast("Linterna ${if (isFlashOn) "ENCENDIDA" else "APAGADA"}")
            }
            ButtonAction.CAMERA -> {
                showToast("Abriendo Cámara...")
                openCameraApp()
            }
            ButtonAction.FIND_PHONE -> {
                playAlertTone()
                showToast("Alerta sonora activada")
            }
            ButtonAction.MEDIA_PLAY_PAUSE -> forwardMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            ButtonAction.MEDIA_NEXT -> forwardMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            ButtonAction.VOICE_COMMAND -> startVoiceListening(singleShot = true)
        }
    }

    private fun startVoiceListening(singleShot: Boolean) {
        handler.post {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ServiceState.addLog("Permiso de micrófono no concedido")
                showToast("Falta permiso de micrófono para comandos de voz")
                return@post
            }
            if (!SpeechRecognizer.isRecognitionAvailable(this)) {
                ServiceState.addLog("Reconocimiento de voz no disponible en este dispositivo")
                showToast("Reconocimiento de voz no disponible")
                return@post
            }

            handler.removeCallbacks(restartAlwaysListeningRunnable)
            singleShotVoiceMode = singleShot

            if (singleShot) {
                try {
                    speechRecognizer?.cancel()
                } catch (_: Exception) {
                }
                isListening = false
                playShortBeep()
                ServiceState.addLog("Escuchando comando de voz (sin nombre)...")
            }

            ensureSpeechRecognizer()
            applyPreferredMicrophoneRouting()
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-ES")
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            }

            try {
                isListening = true
                speechRecognizer?.startListening(intent)
            } catch (e: Exception) {
                isListening = false
                Log.e(TAG, "Error iniciando reconocimiento de voz", e)
            }
        }
    }

    private fun ensureSpeechRecognizer() {
        if (speechRecognizer != null) return
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    isListening = false
                }

                override fun onError(error: Int) {
                    isListening = false
                    val wasSingleShot = singleShotVoiceMode
                    singleShotVoiceMode = false
                    if (wasSingleShot) {
                        ServiceState.addLog("Voz sin respuesta (código $error)")
                    }
                    if (error != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS &&
                        VoiceAssistantConfig.isAlwaysListening(this@HeadsetButtonService)
                    ) {
                        handler.postDelayed(restartAlwaysListeningRunnable, 700L)
                    }
                }

                override fun onResults(results: Bundle?) {
                    isListening = false
                    val matches = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.toList()
                        ?: emptyList()
                    val wasSingleShot = singleShotVoiceMode
                    singleShotVoiceMode = false

                    voiceExecutor.processRecognizedTexts(
                        candidates = matches,
                        requireWakeWord = !wasSingleShot
                    )

                    if (VoiceAssistantConfig.isAlwaysListening(this@HeadsetButtonService)) {
                        handler.postDelayed(
                            restartAlwaysListeningRunnable,
                            if (wasSingleShot) 1200L else 450L
                        )
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
    }

    private fun stopVoiceListening() {
        handler.post {
            handler.removeCallbacks(restartAlwaysListeningRunnable)
            singleShotVoiceMode = false
            isListening = false
            try {
                speechRecognizer?.stopListening()
                speechRecognizer?.cancel()
            } catch (_: Exception) {
            }
            clearMicrophoneRouting()
        }
    }

    private fun applyPreferredMicrophoneRouting() {
        val micId = VoiceAssistantConfig.getSelectedMicId(this)
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (micId == -1) {
            clearMicrophoneRouting()
            return
        }
        try {
            val inputDevice = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
                .firstOrNull { it.id == micId }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val commTarget = audioManager.availableCommunicationDevices.firstOrNull {
                    it.id == micId || (inputDevice != null && it.type == inputDevice.type)
                }
                if (commTarget != null) {
                    audioManager.setCommunicationDevice(commTarget)
                }
            } else {
                @Suppress("DEPRECATION")
                if (inputDevice?.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
                    audioManager.isBluetoothScoOn = true
                    audioManager.startBluetoothSco()
                } else {
                    audioManager.stopBluetoothSco()
                    audioManager.isBluetoothScoOn = false
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo enrutar micrófono $micId", e)
        }
    }

    private fun clearMicrophoneRouting() {
        try {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                audioManager.stopBluetoothSco()
                @Suppress("DEPRECATION")
                audioManager.isBluetoothScoOn = false
            }
        } catch (_: Exception) {
        }
    }

    private fun playShortBeep() {
        try {
            val toneGen = ToneGenerator(AudioManager.STREAM_MUSIC, 80)
            toneGen.startTone(ToneGenerator.TONE_PROP_BEEP, 140)
            handler.postDelayed({
                try {
                    toneGen.release()
                } catch (_: Exception) {
                }
            }, 250L)
        } catch (_: Exception) {
        }
    }

    private fun vibrateFeedback() {
        try {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                manager.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            vibrator?.vibrate(VibrationEffect.createOneShot(45L, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo vibrar", e)
        }
    }

    private fun toggleFlashlight() {
        val cameraId = torchCameraId
        if (cameraId == null) {
            showToast("Este dispositivo no tiene linterna disponible")
            return
        }
        try {
            val cameraManager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            isFlashOn = !isFlashOn
            cameraManager.setTorchMode(cameraId, isFlashOn)
        } catch (e: Exception) {
            isFlashOn = !isFlashOn
            Log.e(TAG, "Error con linterna", e)
            showToast("Error al controlar la linterna")
        }
    }

    private fun openCameraApp() {
        try {
            val intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        } catch (e: Exception) {
            Log.e(TAG, "No se pudo abrir la cámara desde segundo plano", e)
            showToast("Android bloqueó abrir la cámara en segundo plano")
        }
    }

    private fun playAlertTone() {
        try {
            val toneGen = ToneGenerator(AudioManager.STREAM_ALARM, 95)
            toneGen.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 1200)
            handler.postDelayed({
                try {
                    toneGen.release()
                } catch (_: Exception) {
                }
            }, 1400L)
        } catch (e: Exception) {
            Log.e(TAG, "Error reproduciendo tono de alerta", e)
        }
    }

    private fun forwardMediaKey(keyCode: Int) {
        try {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            mediaSession.isActive = false
            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            handler.postDelayed({
                if (ServiceState.isRunning) {
                    mediaSession.isActive = true
                }
            }, 200L)
        } catch (e: Exception) {
            Log.e(TAG, "Error reenviando tecla multimedia", e)
            mediaSession.isActive = true
        }
    }

    private fun showToast(msg: String) {
        handler.post {
            Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
        }
    }

    private fun startSilentAudioKeepAlive() {
        if (silentTrack != null) return
        try {
            val sampleRate = 8000
            val minBuffer = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val bufferSize = if (minBuffer > 0) minBuffer else 1024

            silentTrack = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bufferSize)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()

            val silence = ByteArray(bufferSize)
            silentTrack?.write(silence, 0, silence.size)
            silentTrack?.setLoopPoints(0, bufferSize / 2, -1)
            silentTrack?.play()
        } catch (e: Exception) {
            Log.e(TAG, "Error iniciando audio silencioso", e)
        }
    }

    private fun stopSilentAudioKeepAlive() {
        try {
            silentTrack?.stop()
            silentTrack?.release()
        } catch (_: Exception) {
        } finally {
            silentTrack = null
        }
    }

    private fun startForegroundServiceNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Control de Audífonos Tomate",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Mantiene activa la escucha del botón de audífonos"
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, HeadsetButtonService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Tomate Button activo")
            .setContentText("Escuchando pulsaciones de tus audífonos")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Detener", stopIntent)
            .build()

        startForeground(NOTIFICATION_ID, notification)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                ServiceState.addLog("Servicio detenido desde notificación")
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_REFRESH_CONFIG -> {
                if (ButtonConfig.isKeepAliveEnabled(this)) {
                    startSilentAudioKeepAlive()
                } else {
                    stopSilentAudioKeepAlive()
                }
                if (VoiceAssistantConfig.isAlwaysListening(this)) {
                    handler.postDelayed(restartAlwaysListeningRunnable, 300L)
                } else {
                    stopVoiceListening()
                }
            }
            ACTION_START_VOICE_ONCE -> {
                startVoiceListening(singleShot = true)
            }
            else -> {
                MediaButtonReceiver.handleIntent(mediaSession, intent)
            }
        }
        mediaSession.isActive = true
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try {
            speechRecognizer?.destroy()
            speechRecognizer = null
        } catch (_: Exception) {
        }
        clearMicrophoneRouting()
        voiceExecutor.shutdown()
        try {
            val cameraManager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            cameraManager.unregisterTorchCallback(torchCallback)
        } catch (_: Exception) {
        }
        stopSilentAudioKeepAlive()
        mediaSession.isActive = false
        mediaSession.release()
        ServiceState.setRunning(false)
        ServiceState.addLog("Servicio detenido")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
