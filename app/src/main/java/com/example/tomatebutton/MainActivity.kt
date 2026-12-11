package com.example.tomatebutton

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import java.util.UUID

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView
    private lateinit var tvVersion: TextView
    private lateinit var btnToggleService: MaterialButton
    private lateinit var btnTestFlash: MaterialButton
    private lateinit var btnCheckUpdates: MaterialButton
    private lateinit var tvTapWindow: TextView
    private lateinit var sliderTapWindow: Slider
    private lateinit var switchVibrate: MaterialSwitch
    private lateinit var switchKeepAlive: MaterialSwitch
    private lateinit var tvLogs: TextView
    private lateinit var btnClearLogs: MaterialButton
    private lateinit var etAssistantName: TextInputEditText
    private lateinit var etWeatherCity: TextInputEditText
    private lateinit var switchAlwaysListening: MaterialSwitch
    private lateinit var switchSpeakResponses: MaterialSwitch
    private lateinit var btnCreateCommand: MaterialButton
    private lateinit var btnTestVoice: MaterialButton
    private lateinit var layoutCommandList: LinearLayout

    private var testFlashOn = false

    private val stateListener: () -> Unit = {
        refreshServiceUi()
    }

    private val requestPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        startHeadsetService()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        tvVersion = findViewById(R.id.tvVersion)
        btnToggleService = findViewById(R.id.btnToggleService)
        btnTestFlash = findViewById(R.id.btnTestFlash)
        btnCheckUpdates = findViewById(R.id.btnCheckUpdates)
        tvTapWindow = findViewById(R.id.tvTapWindow)
        sliderTapWindow = findViewById(R.id.sliderTapWindow)
        switchVibrate = findViewById(R.id.switchVibrate)
        switchKeepAlive = findViewById(R.id.switchKeepAlive)
        tvLogs = findViewById(R.id.tvLogs)
        btnClearLogs = findViewById(R.id.btnClearLogs)
        etAssistantName = findViewById(R.id.etAssistantName)
        etWeatherCity = findViewById(R.id.etWeatherCity)
        switchAlwaysListening = findViewById(R.id.switchAlwaysListening)
        switchSpeakResponses = findViewById(R.id.switchSpeakResponses)
        btnCreateCommand = findViewById(R.id.btnCreateCommand)
        btnTestVoice = findViewById(R.id.btnTestVoice)
        layoutCommandList = findViewById(R.id.layoutCommandList)

        setupDropdown(findViewById(R.id.dropdownTap1), 1)
        setupDropdown(findViewById(R.id.dropdownTap2), 2)
        setupDropdown(findViewById(R.id.dropdownTap3), 3)
        setupDropdown(findViewById(R.id.dropdownTap4), 4)

        setupControls()
        setupVoiceAssistantUi()
        refreshServiceUi()
        tvVersion.text = "Versión ${AppUpdater.getCurrentVersionName(this)}"
        AppUpdater.checkForUpdates(this, manual = false)
    }

    override fun onStart() {
        super.onStart()
        ServiceState.addListener(stateListener)
        refreshServiceUi()
    }

    override fun onStop() {
        ServiceState.removeListener(stateListener)
        super.onStop()
    }

    private fun setupDropdown(dropdown: AutoCompleteTextView, tapCount: Int) {
        val actions = ButtonAction.entries
        val labels = actions.map { it.label }
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
        dropdown.setAdapter(adapter)

        val current = ButtonConfig.getActionForTaps(this, tapCount)
        dropdown.setText(current.label, false)

        dropdown.setOnItemClickListener { _, _, position, _ ->
            val selected = actions[position]
            ButtonConfig.setActionForTaps(this, tapCount, selected)
            ServiceState.addLog("Configurado $tapCount toque(s) -> ${selected.label}")
        }
    }

    private fun setupControls() {
        btnToggleService.setOnClickListener {
            if (ServiceState.isRunning) {
                stopService(Intent(this, HeadsetButtonService::class.java))
                Toast.makeText(this, "Servicio detenido", Toast.LENGTH_SHORT).show()
            } else {
                checkPermissionsAndStart()
            }
        }

        btnTestFlash.setOnClickListener {
            toggleTestFlashlight()
        }

        btnCheckUpdates.setOnClickListener {
            AppUpdater.checkForUpdates(this, manual = true)
        }

        val currentWindow = ButtonConfig.getTapWindowMs(this)
        sliderTapWindow.value = currentWindow.toFloat()
        tvTapWindow.text = "Ventana entre toques: $currentWindow ms"

        sliderTapWindow.addOnChangeListener { _, value, fromUser ->
            val ms = value.toLong()
            tvTapWindow.text = "Ventana entre toques: $ms ms"
            if (fromUser) {
                ButtonConfig.setTapWindowMs(this, ms)
            }
        }

        switchVibrate.isChecked = ButtonConfig.isVibrateEnabled(this)
        switchVibrate.setOnCheckedChangeListener { _, isChecked ->
            ButtonConfig.setVibrateEnabled(this, isChecked)
        }

        switchKeepAlive.isChecked = ButtonConfig.isKeepAliveEnabled(this)
        switchKeepAlive.setOnCheckedChangeListener { _, isChecked ->
            ButtonConfig.setKeepAliveEnabled(this, isChecked)
            if (ServiceState.isRunning) {
                val intent = Intent(this, HeadsetButtonService::class.java).apply {
                    action = HeadsetButtonService.ACTION_REFRESH_CONFIG
                }
                startService(intent)
            }
        }

        btnClearLogs.setOnClickListener {
            ServiceState.clearLogs()
        }
    }

    private fun setupVoiceAssistantUi() {
        etAssistantName.setText(VoiceAssistantConfig.getAssistantName(this))
        etAssistantName.doAfterTextChanged { text ->
            VoiceAssistantConfig.setAssistantName(this, text?.toString().orEmpty())
        }

        etWeatherCity.setText(VoiceAssistantConfig.getWeatherCity(this))
        etWeatherCity.doAfterTextChanged { text ->
            VoiceAssistantConfig.setWeatherCity(this, text?.toString().orEmpty())
        }

        switchAlwaysListening.isChecked = VoiceAssistantConfig.isAlwaysListening(this)
        switchAlwaysListening.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED
            ) {
                switchAlwaysListening.isChecked = false
                checkPermissionsAndStart()
                return@setOnCheckedChangeListener
            }
            VoiceAssistantConfig.setAlwaysListening(this, isChecked)
            if (ServiceState.isRunning) {
                val intent = Intent(this, HeadsetButtonService::class.java).apply {
                    action = HeadsetButtonService.ACTION_REFRESH_CONFIG
                }
                startService(intent)
            }
        }

        switchSpeakResponses.isChecked = VoiceAssistantConfig.isSpeakResponsesEnabled(this)
        switchSpeakResponses.setOnCheckedChangeListener { _, isChecked ->
            VoiceAssistantConfig.setSpeakResponsesEnabled(this, isChecked)
        }

        btnCreateCommand.setOnClickListener {
            showActionSelectorDialog()
        }

        btnTestVoice.setOnClickListener {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED
            ) {
                checkPermissionsAndStart()
                return@setOnClickListener
            }
            val intent = Intent(this, HeadsetButtonService::class.java).apply {
                action = HeadsetButtonService.ACTION_START_VOICE_ONCE
            }
            ContextCompat.startForegroundService(this, intent)
        }

        refreshCommandList()
    }

    private fun refreshCommandList() {
        layoutCommandList.removeAllViews()
        val commands = VoiceAssistantConfig.getCommands(this)
        if (commands.isEmpty()) {
            val empty = TextView(this).apply {
                text = "No hay comandos configurados. Toca \"+ Crear comando\"."
                setPadding(8, 12, 8, 12)
            }
            layoutCommandList.addView(empty)
            return
        }

        for (cmd in commands) {
            val row = MaterialButton(
                this,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = "\"${cmd.phrase}\"  →  ${cmd.describe()}"
                isAllCaps = false
                textAlignment = TextView.TEXT_ALIGNMENT_VIEW_START
                setOnClickListener {
                    MaterialAlertDialogBuilder(this@MainActivity)
                        .setTitle("Eliminar comando")
                        .setMessage("¿Eliminar el comando \"${cmd.phrase}\" (${cmd.describe()})?")
                        .setPositiveButton("Eliminar") { _, _ ->
                            VoiceAssistantConfig.removeCommand(this@MainActivity, cmd.id)
                            refreshCommandList()
                        }
                        .setNegativeButton("Cancelar", null)
                        .show()
                }
            }
            layoutCommandList.addView(row)
        }
    }

    private fun showActionSelectorDialog() {
        val actions = VoiceCommandAction.entries
        val labels = actions.map { it.label }.toTypedArray()

        MaterialAlertDialogBuilder(this)
            .setTitle("1. Elige qué hará el comando")
            .setItems(labels) { _, which ->
                val selectedAction = actions[which]
                if (selectedAction == VoiceCommandAction.OPEN_APP) {
                    showAppSelectorDialog()
                } else {
                    showPhrasePromptDialog(selectedAction, null, null)
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showAppSelectorDialog() {
        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveInfos = packageManager.queryIntentActivities(launcherIntent, 0)
        val apps = resolveInfos
            .map { info ->
                val label = info.loadLabel(packageManager).toString()
                val pkg = info.activityInfo.packageName
                label to pkg
            }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }

        if (apps.isEmpty()) {
            Toast.makeText(this, "No se encontraron aplicaciones instaladas", Toast.LENGTH_SHORT).show()
            return
        }

        val appLabels = apps.map { it.first }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("Elige la aplicación a abrir")
            .setItems(appLabels) { _, which ->
                val (appName, pkg) = apps[which]
                showPhrasePromptDialog(VoiceCommandAction.OPEN_APP, pkg, appName)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showPhrasePromptDialog(
        action: VoiceCommandAction,
        targetPackage: String?,
        targetAppName: String?
    ) {
        val input = EditText(this).apply {
            hint = if (action == VoiceCommandAction.OPEN_APP && targetAppName != null) {
                "Ej: abre ${targetAppName.lowercase()}"
            } else {
                "Ej: qué hora es"
            }
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(56, 20, 56, 8)
            addView(input)
        }

        val actionSummary = if (action == VoiceCommandAction.OPEN_APP && targetAppName != null) {
            "Abrir $targetAppName"
        } else {
            action.label
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("2. ¿Cómo se debe decir?")
            .setMessage(
                "Acción: $actionSummary\n\n" +
                    "Escribe solo el comando, SIN incluir el nombre del asistente (${VoiceAssistantConfig.getAssistantName(this)})."
            )
            .setView(container)
            .setPositiveButton("Guardar") { _, _ ->
                val phrase = input.text?.toString()?.trim().orEmpty()
                if (phrase.isEmpty()) {
                    Toast.makeText(this, "Debes escribir cómo decir el comando", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val newCmd = VoiceCommand(
                    id = UUID.randomUUID().toString(),
                    phrase = phrase,
                    action = action,
                    targetPackage = targetPackage,
                    targetAppName = targetAppName
                )
                VoiceAssistantConfig.addCommand(this, newCmd)
                refreshCommandList()
                ServiceState.addLog("Nuevo comando: \"${newCmd.phrase}\" -> ${newCmd.describe()}")
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun refreshServiceUi() {
        val running = ServiceState.isRunning
        tvStatus.text = if (running) "Estado: Activo y escuchando" else "Estado: Detenido"
        btnToggleService.text = if (running) "Detener Servicio" else "Activar Escucha"

        val logs = ServiceState.getLogs()
        tvLogs.text = if (logs.isEmpty()) {
            "Sin eventos aún. Activa la escucha y presiona el botón de tus audífonos."
        } else {
            logs.joinToString("\n")
        }
    }

    private fun toggleTestFlashlight() {
        try {
            val cameraManager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = cameraManager.cameraIdList.firstOrNull { id ->
                val chars = cameraManager.getCameraCharacteristics(id)
                chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: cameraManager.cameraIdList.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }

            if (cameraId == null) {
                Toast.makeText(this, "No se encontró linterna disponible", Toast.LENGTH_SHORT).show()
                return
            }
            testFlashOn = !testFlashOn
            cameraManager.setTorchMode(cameraId, testFlashOn)
            btnTestFlash.text = if (testFlashOn) "Apagar Linterna" else "Probar Linterna"
        } catch (e: Exception) {
            testFlashOn = false
            Toast.makeText(this, "Error al probar linterna: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun checkPermissionsAndStart() {
        val permsToRequest = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            permsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            permsToRequest.add(Manifest.permission.CAMERA)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permsToRequest.add(Manifest.permission.RECORD_AUDIO)
        }

        if (permsToRequest.isNotEmpty()) {
            requestPermissionsLauncher.launch(permsToRequest.toTypedArray())
        } else {
            startHeadsetService()
        }
    }

    private fun startHeadsetService() {
        val intent = Intent(this, HeadsetButtonService::class.java)
        ContextCompat.startForegroundService(this, intent)
        Toast.makeText(this, "Escucha activada", Toast.LENGTH_SHORT).show()
    }
}
