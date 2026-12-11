package com.example.tomatebutton

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Bundle
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var testFlashOn = false

    private val stateListener: () -> Unit = {
        if (::webView.isInitialized) {
            webView.evaluateJavascript(
                "window.onNativeStateChanged && window.onNativeStateChanged();",
                null
            )
        }
    }

    private val servicePermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        startHeadsetService()
    }

    private val genericPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        stateListener()
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        WebSyncManager.ensureLocalWebFiles(this)

        webView = findViewById(R.id.webView)
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            cacheMode = WebSettings.LOAD_NO_CACHE
        }
        webView.webChromeClient = WebChromeClient()
        webView.addJavascriptInterface(TomateJsBridge(this), "TomateBridge")
        webView.loadUrl("file://${WebSyncManager.getIndexFile(this).absolutePath}")

        syncWeb(manual = false)
    }

    override fun onStart() {
        super.onStart()
        ServiceState.addListener(stateListener)
        stateListener()
    }

    override fun onStop() {
        ServiceState.removeListener(stateListener)
        super.onStop()
    }

    fun syncWeb(manual: Boolean) {
        if (manual) {
            Toast.makeText(this, "Sincronizando interfaz web...", Toast.LENGTH_SHORT).show()
        }
        WebSyncManager.syncFromGitHub(this, manual) { updated, message ->
            if (isFinishing || isDestroyed) return@syncFromGitHub
            if (updated) {
                webView.loadUrl("file://${WebSyncManager.getIndexFile(this).absolutePath}")
            }
            if (message.isNotEmpty()) {
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun toggleServiceFromBridge() {
        if (ServiceState.isRunning) {
            stopService(Intent(this, HeadsetButtonService::class.java))
            Toast.makeText(this, "Servicio detenido", Toast.LENGTH_SHORT).show()
        } else {
            checkPermissionsAndStart()
        }
    }

    fun setAlwaysListeningFromBridge(enabled: Boolean) {
        if (enabled && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            genericPermissionsLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
            Toast.makeText(this, "Concede permiso de micrófono primero", Toast.LENGTH_SHORT).show()
            return
        }
        VoiceAssistantConfig.setAlwaysListening(this, enabled)
        if (ServiceState.isRunning) {
            val intent = Intent(this, HeadsetButtonService::class.java).apply {
                action = HeadsetButtonService.ACTION_REFRESH_CONFIG
            }
            startService(intent)
        }
    }

    fun testVoiceFromBridge() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            genericPermissionsLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
            return
        }
        val intent = Intent(this, HeadsetButtonService::class.java).apply {
            action = HeadsetButtonService.ACTION_START_VOICE_ONCE
        }
        ContextCompat.startForegroundService(this, intent)
    }

    fun toggleTestFlashFromBridge() {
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
        } catch (e: Exception) {
            testFlashOn = false
            Toast.makeText(this, "Error al probar linterna: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    fun requestCallAndContactsPermissions() {
        val missing = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            missing.add(Manifest.permission.READ_CONTACTS)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            missing.add(Manifest.permission.CALL_PHONE)
        }
        if (missing.isNotEmpty()) {
            genericPermissionsLauncher.launch(missing.toTypedArray())
        }
    }

    private fun checkPermissionsAndStart() {
        val permsToRequest = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            permsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            permsToRequest.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            permsToRequest.add(Manifest.permission.CAMERA)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permsToRequest.add(Manifest.permission.RECORD_AUDIO)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            permsToRequest.add(Manifest.permission.CALL_PHONE)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            permsToRequest.add(Manifest.permission.READ_CONTACTS)
        }

        if (permsToRequest.isNotEmpty()) {
            servicePermissionsLauncher.launch(permsToRequest.toTypedArray())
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
