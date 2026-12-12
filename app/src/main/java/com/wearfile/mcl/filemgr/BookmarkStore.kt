package com.wearfile.mcl.filemgr

import android.content.Context

object BookmarkStore {
    private const val FILE = "wearfile_bookmarks"
    private const val KEY = "paths"

    fun load(context: Context): List<String> =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getStringSet(KEY, emptySet()).orEmpty().sorted()

    fun save(context: Context, list: List<String>) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit().putStringSet(KEY, list.toSet()).apply()
    }
}
