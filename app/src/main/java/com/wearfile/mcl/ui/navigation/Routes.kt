package com.wearfile.mcl.ui.navigation

object Routes {
    const val FILES_HOME = "files_home"
    const val REMOTE_HOSTS = "ssh_hosts"
    const val REMOTE_EDIT = "ssh_edit?id={id}"
    const val REMOTE_BROWSER = "ssh_browser?host={host}&path={path}"
    const val QUICK = "quick"
    const val HUB = "hub"
    const val TRANSFER_HUB = "transfer_hub"
    const val LAN = "lan"
    const val LOCALSEND = "localsend"
    const val MTA = "mta"
    const val BAIDU = "baidu"
    const val CLOUD_DRIVES = "cloud_drives"
    const val QUARK = "quark"
    const val DIRECT_LINK = "direct_link"
    const val BROWSER = "browser?path={path}"
    const val SEARCH = "search?path={path}"
    const val SETTINGS = "settings"
    const val TEXT_EDITOR = "text_editor?path={path}&name={name}&editable={editable}"
    const val PLAYER = "player?path={path}&name={name}&audio={audio}"
    const val IMAGE_VIEWER = "image_viewer?path={path}&name={name}"

    fun browser(path: String) = "browser?path=${android.net.Uri.encode(path)}"

    fun search(path: String) = "search?path=${android.net.Uri.encode(path)}"

    fun textEditor(path: String, name: String, editable: Boolean = true) =
        "text_editor?path=${android.net.Uri.encode(path)}&name=${android.net.Uri.encode(name)}&editable=$editable"

    fun imageViewer(path: String, name: String) =
        "image_viewer?path=${android.net.Uri.encode(path)}&name=${android.net.Uri.encode(name)}"

    fun remoteEdit(id: String?) = "ssh_edit?id=${android.net.Uri.encode(id.orEmpty())}"

    fun remoteBrowser(host: String, path: String) =
        "ssh_browser?host=${android.net.Uri.encode(host)}&path=${android.net.Uri.encode(path)}"

    fun player(path: String, name: String, audioOnly: Boolean) =
        "player?path=${android.net.Uri.encode(path)}&name=${android.net.Uri.encode(name)}&audio=$audioOnly"
}
