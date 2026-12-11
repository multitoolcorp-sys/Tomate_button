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
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider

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

        setupDropdown(findViewById(R.id.dropdownTap1), 1)
        setupDropdown(findViewById(R.id.dropdownTap2), 2)
        setupDropdown(findViewById(R.id.dropdownTap3), 3)
        setupDropdown(findViewById(R.id.dropdownTap4), 4)

        setupControls()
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
