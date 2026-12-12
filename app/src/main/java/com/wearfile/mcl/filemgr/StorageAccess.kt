package com.wearfile.mcl.filemgr

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat

object StorageAccess {

    val runtimePermissions = arrayOf(
        Manifest.permission.READ_EXTERNAL_STORAGE,
        Manifest.permission.WRITE_EXTERNAL_STORAGE
    )

    fun hasAccess(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context, Manifest.permission.READ_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED

    fun hasAllFiles(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()

    fun adbGrantCommand(context: Context): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            "adb shell appops set ${context.packageName} MANAGE_EXTERNAL_STORAGE allow"
        else
            "adb shell pm grant ${context.packageName} android.permission.READ_EXTERNAL_STORAGE && " +
                "adb shell pm grant ${context.packageName} android.permission.WRITE_EXTERNAL_STORAGE"

    fun root(@Suppress("unused_parameter") context: Context): java.io.File =
        Environment.getExternalStorageDirectory()
}
