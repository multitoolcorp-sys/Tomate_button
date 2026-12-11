package com.example.tomatebutton

import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

class AutoStartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return

        val shouldStart = when (action) {
            Intent.ACTION_BOOT_COMPLETED -> ButtonConfig.isAutoStartOnBoot(context)
            BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED -> {
                val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
                state == BluetoothProfile.STATE_CONNECTED && ButtonConfig.isAutoStartOnHeadset(context)
            }
            Intent.ACTION_HEADSET_PLUG -> {
                val state = intent.getIntExtra("state", 0)
                state == 1 && ButtonConfig.isAutoStartOnHeadset(context)
            }
            else -> false
        }

        if (shouldStart) {
            try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, HeadsetButtonService::class.java)
                )
            } catch (_: Exception) {
                // Android 14+ puede restringir ciertos inicios en segundo plano
            }
        }
    }
}
