package com.wearfile.mcl.filemgr

object EditorDrafts {
    private val drafts = HashMap<String, String>()

    @Synchronized fun put(path: String, text: String) { drafts[path] = text }
    @Synchronized fun take(path: String): String? = drafts.remove(path)
    @Synchronized fun clear(path: String) { drafts.remove(path) }
}
