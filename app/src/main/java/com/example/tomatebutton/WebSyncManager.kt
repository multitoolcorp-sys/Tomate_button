package com.example.tomatebutton

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

object WebSyncManager {
    private const val TAG = "TomateWebSync"
    private const val RAW_BASE_URL =
        "https://raw.githubusercontent.com/multitoolcorp-sys/Tomate_button/main/web"

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val bundledFiles = listOf("manifest.json", "index.html", "styles.css", "app.js")

    fun getWebDir(context: Context): File {
        return File(context.filesDir, "web").apply { mkdirs() }
    }

    fun getIndexFile(context: Context): File {
        return File(getWebDir(context), "index.html")
    }

    fun ensureLocalWebFiles(context: Context) {
        val webDir = getWebDir(context)
        val indexFile = File(webDir, "index.html")
        val manifestFile = File(webDir, "manifest.json")
        if (indexFile.exists() && manifestFile.exists()) return

        for (name in bundledFiles) {
            try {
                context.assets.open(name).use { input ->
                    File(webDir, name).outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error copiando asset $name", e)
            }
        }
    }

    fun getLocalWebVersion(context: Context): Int {
        return try {
            val manifestFile = File(getWebDir(context), "manifest.json")
            if (!manifestFile.exists()) return 1
            val json = JSONObject(manifestFile.readText())
            json.optInt("version", 1)
        } catch (_: Exception) {
            1
        }
    }

    fun syncFromGitHub(
        context: Context,
        manual: Boolean,
        onComplete: (updated: Boolean, message: String) -> Unit
    ) {
        executor.execute {
            try {
                val manifestText = downloadText("$RAW_BASE_URL/manifest.json?t=${System.currentTimeMillis()}")
                val remoteManifest = JSONObject(manifestText)
                val remoteVersion = remoteManifest.optInt("version", 1)
                val localVersion = getLocalWebVersion(context)

                if (remoteVersion <= localVersion) {
                    mainHandler.post {
                        onComplete(false, "Interfaz web al día (v$localVersion)")
                    }
                    return@execute
                }

                val filesArray = remoteManifest.optJSONArray("files")
                val fileNames = mutableListOf<String>()
                if (filesArray != null) {
                    for (i in 0 until filesArray.length()) {
                        fileNames.add(filesArray.getString(i))
                    }
                }
                if (fileNames.isEmpty()) {
                    fileNames.addAll(listOf("index.html", "styles.css", "app.js"))
                }

                val tmpDir = File(context.filesDir, "web_tmp").apply {
                    deleteRecursively()
                    mkdirs()
                }
                File(tmpDir, "manifest.json").writeText(manifestText)

                for (fileName in fileNames) {
                    val content = downloadText("$RAW_BASE_URL/$fileName?t=${System.currentTimeMillis()}")
                    val target = File(tmpDir, fileName)
                    target.parentFile?.mkdirs()
                    target.writeText(content)
                }

                val webDir = getWebDir(context)
                tmpDir.listFiles()?.forEach { src ->
                    src.copyTo(File(webDir, src.name), overwrite = true)
                }
                tmpDir.deleteRecursively()

                mainHandler.post {
                    onComplete(true, "Interfaz actualizada a v$remoteVersion")
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error sincronizando web: ${e.message}")
                mainHandler.post {
                    val msg = if (manual) "No se pudo sincronizar: ${e.message}" else ""
                    onComplete(false, msg)
                }
            }
        }
    }

    private fun downloadText(urlString: String): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            useCaches = false
            setRequestProperty("Cache-Control", "no-cache")
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
