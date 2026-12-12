package com.wearfile.mcl.ui.wear

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings

object RadioPrereqs {

    fun isBluetoothEnabled(context: Context): Boolean {
        val bm = context.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val st = bm?.adapter?.state ?: return false
        return st == BluetoothAdapter.STATE_ON || st == BluetoothAdapter.STATE_TURNING_ON
    }

    fun isWifiEnabled(context: Context): Boolean {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return false
        val st = wm.wifiState
        return st == WifiManager.WIFI_STATE_ENABLED || st == WifiManager.WIFI_STATE_ENABLING
    }

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    fun tryEnableWifiDirectly(context: Context): Boolean {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return false
        if (wm.isWifiEnabled) return true
        return runCatching {
            if (Build.VERSION.SDK_INT < 29) {
                wm.setWifiEnabled(true)
            } else {
                false
            }
        }.getOrDefault(false)
    }

    fun bluetoothEnableIntent(context: Context): Intent {
        val req = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
        return if (req.resolveActivity(context.packageManager) != null) req
        else Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
    }

    fun wifiEnableIntent(context: Context): Intent {
        if (Build.VERSION.SDK_INT >= 29) {
            val panel = Intent(Settings.Panel.ACTION_WIFI)
            if (panel.resolveActivity(context.packageManager) != null) return panel
        }
        return Intent(Settings.ACTION_WIFI_SETTINGS)
    }
}
