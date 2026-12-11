package com.example.tomatebutton

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.ProgressBar
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

data class RemoteVersionInfo(
    val versionCode: Long,
    val versionName: String,
    val apkUrl: String
)

object AppUpdater {
    private const val VERSION_JSON_URL =
        "https://github.com/multitoolcorp-sys/Tomate_button/releases/download/latest/version.json"

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun getCurrentVersionCode(activity: Activity): Long {
        val info = activity.packageManager.getPackageInfo(activity.packageName, 0)
        return PackageInfoCompat.getLongVersionCode(info)
    }

    fun getCurrentVersionName(activity: Activity): String {
        val info = activity.packageManager.getPackageInfo(activity.packageName, 0)
        return info.versionName ?: "1.0"
    }

    fun checkForUpdates(activity: Activity, manual: Boolean) {
        if (manual) {
            Toast.makeText(activity, "Buscando actualizaciones en GitHub...", Toast.LENGTH_SHORT).show()
        }

        executor.execute {
            try {
                val remote = fetchRemoteVersion()
                val localCode = getCurrentVersionCode(activity)

                mainHandler.post {
                    if (activity.isFinishing || activity.isDestroyed) return@post

                    if (remote.versionCode > localCode) {
                        showUpdateDialog(activity, remote)
                    } else if (manual) {
                        Toast.makeText(
                            activity,
                            "Ya tienes la última versión (${getCurrentVersionName(activity)})",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            } catch (e: Exception) {
                mainHandler.post {
                    if (manual && !activity.isFinishing && !activity.isDestroyed) {
                        Toast.makeText(
                            activity,
                            "No se pudo comprobar actualizaciones: ${e.message}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
    }

    private fun fetchRemoteVersion(): RemoteVersionInfo {
        val connection = (URL(VERSION_JSON_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/json")
        }

        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            return RemoteVersionInfo(
                versionCode = json.getLong("versionCode"),
                versionName = json.optString("versionName", "Nueva versión"),
                apkUrl = json.getString("apkUrl")
            )
        } finally {
            connection.disconnect()
        }
    }

    private fun showUpdateDialog(activity: Activity, remote: RemoteVersionInfo) {
        val currentName = getCurrentVersionName(activity)
        MaterialAlertDialogBuilder(activity)
            .setTitle("Actualización disponible")
            .setMessage(
                "Hay una nueva versión en GitHub:\n\n" +
                    "• Actual: $currentName\n" +
                    "• Nueva: ${remote.versionName}\n\n" +
                    "¿Deseas descargar e instalar la actualización?"
            )
            .setPositiveButton("Actualizar") { _, _ ->
                startDownloadAndInstall(activity, remote.apkUrl)
            }
            .setNegativeButton("Más tarde", null)
            .show()
    }

    private fun startDownloadAndInstall(activity: Activity, apkUrl: String) {
        if (!activity.packageManager.canRequestPackageInstalls()) {
            MaterialAlertDialogBuilder(activity)
                .setTitle("Permiso requerido")
                .setMessage(
                    "Para instalar actualizaciones, permite que Tomate Button Control instale aplicaciones desconocidas en la siguiente pantalla."
                )
                .setPositiveButton("Ir a Ajustes") { _, _ ->
                    val intent = Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${activity.packageName}")
                    )
                    activity.startActivity(intent)
                }
                .setNegativeButton("Cancelar", null)
                .show()
            return
        }

        val progressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
            setPadding(48, 32, 48, 16)
        }

        val progressDialog = MaterialAlertDialogBuilder(activity)
            .setTitle("Descargando actualización...")
            .setView(progressBar)
            .setCancelable(false)
            .show()

        executor.execute {
            try {
                val updatesDir = File(activity.cacheDir, "updates").apply { mkdirs() }
                val apkFile = File(updatesDir, "TomateButtonControl-update.apk")

                val connection = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 30000
                    instanceFollowRedirects = true
                }

                try {
                    val code = connection.responseCode
                    if (code !in 200..299) {
                        throw IllegalStateException("HTTP $code")
                    }

                    val totalBytes = connection.contentLengthLong
                    connection.inputStream.use { input ->
                        FileOutputStream(apkFile).use { output ->
                            val buffer = ByteArray(8192)
                            var downloaded = 0L
                            var read: Int
                            while (input.read(buffer).also { read = it } != -1) {
                                output.write(buffer, 0, read)
                                downloaded += read
                                if (totalBytes > 0) {
                                    val percent = ((downloaded * 100) / totalBytes).toInt()
                                    mainHandler.post { progressBar.progress = percent }
                                }
                            }
                        }
                    }
                } finally {
                    connection.disconnect()
                }

                mainHandler.post {
                    progressDialog.dismiss()
                    installApk(activity, apkFile)
                }
            } catch (e: Exception) {
                mainHandler.post {
                    progressDialog.dismiss()
                    Toast.makeText(
                        activity,
                        "Error al descargar actualización: ${e.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun installApk(activity: Activity, apkFile: File) {
        val uri = FileProvider.getUriForFile(
            activity,
            "${activity.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activity.startActivity(intent)
    }
}
