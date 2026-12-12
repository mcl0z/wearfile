package com.wearfile.mcl.remote

import android.content.Context
import java.io.File

object RemoteEdits {
    private val map = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun cacheDir(context: Context) = File(context.cacheDir, "remote")

    fun clearCache(context: Context) {
        map.clear()
        cacheDir(context).deleteRecursively()
    }

    fun register(localPath: String, remotePath: String) { map[localPath] = remotePath }
    fun isRemote(localPath: String) = map.containsKey(localPath)

    fun push(context: Context, localPath: String): Boolean {
        val remote = map[localPath] ?: return true
        var session = RemoteSessions.active ?: return false
        var r = session.sftp.uploadReplace(File(localPath), remote)
        if (r.isFailure) {
            session = RemoteSessions.reconnect(context).getOrNull() ?: return false
            r = session.sftp.uploadReplace(File(localPath), remote)
        }
        return r.isSuccess
    }
}
