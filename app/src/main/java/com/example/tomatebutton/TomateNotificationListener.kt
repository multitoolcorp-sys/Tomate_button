package com.example.tomatebutton

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

data class StoredNotification(
    val key: String,
    val packageName: String,
    val appName: String,
    val title: String,
    val text: String,
    val postTime: Long
)

object NotificationStore {
    private val items = mutableListOf<StoredNotification>()

    @Synchronized
    fun updateFrom(list: List<StoredNotification>) {
        items.clear()
        items.addAll(list.sortedByDescending { it.postTime })
    }

    @Synchronized
    fun getAll(): List<StoredNotification> = items.toList()

    fun isAccessGranted(context: Context): Boolean {
        val cn = ComponentName(context, TomateNotificationListener::class.java)
        val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            ?: return false
        return flat.split(":").any { it.equals(cn.flattenToString(), ignoreCase = true) }
    }
}

class TomateNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        syncActiveNotifications()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        syncActiveNotifications()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        syncActiveNotifications()
    }

    private fun syncActiveNotifications() {
        try {
            val active = activeNotifications ?: return
            val pm = packageManager
            val parsed = active.mapNotNull { sbn ->
                if (sbn.packageName == packageName) return@mapNotNull null
                val notif = sbn.notification ?: return@mapNotNull null
                if ((notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return@mapNotNull null

                val extras = notif.extras
                val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
                val bigText = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
                val normalText = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
                val body = bigText.ifEmpty { normalText }

                if (title.isEmpty() && body.isEmpty()) return@mapNotNull null

                val appLabel = try {
                    val info = pm.getApplicationInfo(sbn.packageName, 0)
                    pm.getApplicationLabel(info).toString()
                } catch (_: PackageManager.NameNotFoundException) {
                    sbn.packageName
                }

                StoredNotification(
                    key = sbn.key,
                    packageName = sbn.packageName,
                    appName = appLabel,
                    title = title,
                    text = body,
                    postTime = sbn.postTime
                )
            }
            NotificationStore.updateFrom(parsed)
        } catch (_: Exception) {
        }
    }
}
