package com.wearfile.mcl.ui.navigation

import android.content.Context
import android.os.Environment
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import com.wearfile.mcl.filemgr.StorageAccess
import com.wearfile.mcl.filemgr.ui.FileBrowserScreen
import com.wearfile.mcl.filemgr.ui.ImageViewerScreen
import com.wearfile.mcl.filemgr.ui.RemoteBrowserScreen
import com.wearfile.mcl.filemgr.ui.SearchScreen
import com.wearfile.mcl.filemgr.ui.TextEditorScreen
import com.wearfile.mcl.filemgr.ui.VideoPlayerScreen
import com.wearfile.mcl.filemgr.ui.rememberEntryOpener
import com.wearfile.mcl.ui.screen.FilesHomeScreen
import com.wearfile.mcl.ui.screen.GlobalSettingsScreen
import com.wearfile.mcl.ui.screen.LanTransferScreen
import com.wearfile.mcl.ui.screen.QuickAccessScreen
import com.wearfile.mcl.ui.screen.RemoteHostEditScreen
import com.wearfile.mcl.ui.screen.RemoteHostsScreen
import com.wearfile.mcl.ui.screen.SearchHubScreen
import java.io.File

private const val PREFS = "wearfile_prefs"
private const val KEY_LAST_PATH = "last_path"

private fun ancestorChain(root: File, path: String): List<String> {
    val chain = ArrayList<String>()
    var dir: File? = File(path).absoluteFile
    while (dir != null && dir.absolutePath != root.absolutePath) {
        if (!dir.absolutePath.startsWith(root.absolutePath)) return emptyList()
        chain.add(0, dir.absolutePath)
        dir = dir.parentFile
    }
    return chain
}

@Composable
fun AppNavGraph(navController: NavHostController) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    val root = remember { StorageAccess.root(context).absoluteFile }

    LaunchedEffect(navController) {
        navController.currentBackStackEntryFlow.collect { entry ->
            if (entry.destination.route == Routes.BROWSER) {
                prefs.edit().putString(KEY_LAST_PATH, entry.arguments?.getString("path").orEmpty()).apply()
            }
        }
    }

    fun openMedia(path: String, name: String, audio: Boolean) {
        if (audio) com.wearfile.mcl.music.MusicPlayerActivity.open(context, path)
        else navController.navigate(Routes.player(path, name, false))
    }

    fun openFolder(path: String) = navController.navigate(Routes.browser(path))

    fun openDeep(path: String) {
        navController.navigate(Routes.browser(""))
        ancestorChain(root, path).forEach { navController.navigate(Routes.browser(it)) }
    }

    Box(Modifier.fillMaxSize()) {
    SwipeDismissableNavHost(navController = navController, startDestination = Routes.FILES_HOME) {

        composable(Routes.FILES_HOME) {
            fun openStd(dir: String, vararg fallbacks: String) {
                val target = (listOf(dir) + fallbacks).map { File(root, it) }.firstOrNull { it.isDirectory }
                if (target != null) openDeep(target.absolutePath) else navController.navigate(Routes.browser(""))
            }
            FilesHomeScreen(
                onDownload = { openStd(Environment.DIRECTORY_DOWNLOADS) },
                onImages = { openStd(Environment.DIRECTORY_PICTURES, Environment.DIRECTORY_DCIM) },
                onAudio = { openStd(Environment.DIRECTORY_MUSIC) },
                onAllFiles = { navController.navigate(Routes.browser("")) },
                onLan = { navController.navigate(Routes.TRANSFER_HUB) },
                onRemote = { navController.navigate(Routes.REMOTE_HOSTS) },
                onSearchAndBookmarks = { navController.navigate(Routes.HUB) },
                onQuickAccess = { navController.navigate(Routes.QUICK) },
                onSettings = { navController.navigate(Routes.SETTINGS) },
                onCloudDrives = { navController.navigate(Routes.CLOUD_DRIVES) }
            )
        }

        composable(Routes.REMOTE_HOSTS) {
            RemoteHostsScreen(
                onAdd = { navController.navigate(Routes.remoteEdit(null)) },
                onEdit = { navController.navigate(Routes.remoteEdit(it)) },
                onConnect = { navController.navigate(Routes.remoteBrowser(it, "")) },
                onBack = { navController.popBackStack() }
            )
        }

        composable(
            route = Routes.REMOTE_EDIT,
            arguments = listOf(navArgument("id") { type = NavType.StringType; defaultValue = "" })
        ) { entry ->
            RemoteHostEditScreen(
                hostId = entry.arguments?.getString("id")?.takeIf { it.isNotBlank() },
                onDone = { navController.popBackStack() }
            )
        }

        composable(
            route = Routes.REMOTE_BROWSER,
            arguments = listOf(
                navArgument("host") { type = NavType.StringType; defaultValue = "" },
                navArgument("path") { type = NavType.StringType; defaultValue = "" }
            )
        ) { entry ->
            val hostId = entry.arguments?.getString("host").orEmpty()
            RemoteBrowserScreen(
                onOpenFolder = { navController.navigate(Routes.remoteBrowser(hostId, it)) },
                onNavigateUp = {
                    val current = entry.arguments?.getString("path").orEmpty()
                    val parent = current.trimEnd('/').substringBeforeLast('/', "").ifEmpty { "/" }
                    val prev = navController.previousBackStackEntry
                    val prevPath = prev?.takeIf { it.destination.route == Routes.REMOTE_BROWSER }
                        ?.arguments?.getString("path")
                    if (current.isNotBlank() && prevPath == parent) navController.popBackStack()
                    else navController.navigate(Routes.remoteBrowser(hostId, parent)) {
                        popUpTo(entry.destination.id) { inclusive = true }
                    }
                },
                onBackToHosts = { navController.popBackStack(Routes.REMOTE_HOSTS, inclusive = false) },
                onOpenText = { path, name -> navController.navigate(Routes.textEditor(path, name, editable = true)) },
                onOpenImage = { path, name -> navController.navigate(Routes.imageViewer(path, name)) },
                onOpenMedia = ::openMedia
            )
        }

        composable(Routes.TRANSFER_HUB) {
            com.wearfile.mcl.ui.screen.TransferHubScreen(
                onWebTransfer = { navController.navigate(Routes.LAN) },
                onLocalSend = { navController.navigate(Routes.LOCALSEND) },
                onMta = { navController.navigate(Routes.MTA) },
                onBack = { navController.popBackStack() }
            )
        }

        composable(Routes.LAN) { LanTransferScreen(onBack = { navController.popBackStack() }) }

        composable(Routes.LOCALSEND) {
            com.wearfile.mcl.localsend.LocalSendScreen(onBack = { navController.popBackStack() })
        }

        composable(Routes.MTA) {
            com.wearfile.mcl.mta.MtaScreen(onBack = { navController.popBackStack() })
        }

        composable(Routes.CLOUD_DRIVES) {
            com.wearfile.mcl.ui.screen.CloudDrivesScreen(
                onBaidu = { navController.navigate(Routes.BAIDU) },
                onQuark = { navController.navigate(Routes.QUARK) },
                onDirectLink = { navController.navigate(Routes.DIRECT_LINK) },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Routes.DIRECT_LINK) {
            com.wearfile.mcl.directlink.DirectLinkScreen(onBack = { navController.popBackStack() })
        }
        composable(Routes.BAIDU) {
            com.wearfile.mcl.baidu.BaiduScreen(onBack = { navController.popBackStack() })
        }
        composable(Routes.QUARK) {
            com.wearfile.mcl.quark.QuarkScreen(onBack = { navController.popBackStack() })
        }

        composable(Routes.QUICK) {
            QuickAccessScreen(onOpenPath = ::openDeep, onBack = { navController.popBackStack() })
        }

        composable(Routes.HUB) {
            SearchHubScreen(
                onSearch = { path -> navController.navigate(Routes.search(path)) },
                onOpenFolder = ::openDeep,
                onBack = { navController.popBackStack() }
            )
        }

        composable(
            route = Routes.BROWSER,
            arguments = listOf(navArgument("path") { type = NavType.StringType; defaultValue = "" })
        ) { entry ->
            FileBrowserScreen(
                onOpenFolder = ::openFolder,
                onNavigateUp = {
                    val current = entry.arguments?.getString("path").orEmpty()
                    val parent = if (current.isBlank() || File(current).absolutePath == root.absolutePath) null
                    else File(current).parentFile?.absolutePath
                    val prev = navController.previousBackStackEntry
                    val prevPath = prev?.takeIf { it.destination.route == Routes.BROWSER }
                        ?.arguments?.getString("path")?.ifBlank { root.absolutePath }
                    when {
                        parent == null -> navController.popBackStack()
                        prevPath == parent -> navController.popBackStack()
                        else -> navController.navigate(Routes.browser(parent)) {
                            popUpTo(entry.destination.id) { inclusive = true }
                        }
                    }
                },
                onOpenSearch = { path -> navController.navigate(Routes.search(path)) },
                onOpenText = { path, name ->
                    navController.navigate(Routes.textEditor(path, name, editable = true))
                },
                onOpenImage = { path, name ->
                    navController.navigate(Routes.imageViewer(path, name))
                },
                onOpenMedia = ::openMedia,
                onSendViaLocalSend = { files ->
                    com.wearfile.mcl.localsend.LocalSendManager.queueSendFiles(files)
                    navController.navigate(Routes.LOCALSEND)
                },
                onSendViaMta = { files ->
                    com.wearfile.mcl.mta.MtaManager.queueSendFiles(files)
                    navController.navigate(Routes.MTA)
                }
            )
        }

        composable(
            route = Routes.SEARCH,
            arguments = listOf(navArgument("path") { type = NavType.StringType; defaultValue = "" })
        ) {
            val open = rememberEntryOpener(
                onOpenFolder = ::openFolder,
                onOpenText = { path, name -> navController.navigate(Routes.textEditor(path, name, editable = true)) },
                onOpenImage = { path, name -> navController.navigate(Routes.imageViewer(path, name)) },
                onOpenMedia = ::openMedia,
                onOpenArchive = { e -> File(e.path).parent?.let(::openFolder) }
            )
            SearchScreen(
                onOpenEntry = open,
                onOpenFolder = ::openFolder,
                onBack = { navController.popBackStack() }
            )
        }

        composable(
            route = Routes.TEXT_EDITOR,
            arguments = listOf(
                navArgument("path") { type = NavType.StringType; defaultValue = "" },
                navArgument("name") { type = NavType.StringType; defaultValue = "" },
                navArgument("editable") { type = NavType.BoolType; defaultValue = true }
            )
        ) { entry ->
            TextEditorScreen(
                path = entry.arguments?.getString("path").orEmpty(),
                name = entry.arguments?.getString("name").orEmpty(),
                editable = entry.arguments?.getBoolean("editable") ?: true,
                onBack = { navController.popBackStack() }
            )
        }

        composable(
            route = Routes.IMAGE_VIEWER,
            arguments = listOf(
                navArgument("path") { type = NavType.StringType; defaultValue = "" },
                navArgument("name") { type = NavType.StringType; defaultValue = "" }
            )
        ) { entry ->
            ImageViewerScreen(path = entry.arguments?.getString("path").orEmpty())
        }

        composable(
            route = Routes.PLAYER,
            arguments = listOf(
                navArgument("path") { type = NavType.StringType; defaultValue = "" },
                navArgument("name") { type = NavType.StringType; defaultValue = "" },
                navArgument("audio") { type = NavType.BoolType; defaultValue = false }
            )
        ) { entry ->
            VideoPlayerScreen(
                path = entry.arguments?.getString("path").orEmpty(),
                name = entry.arguments?.getString("name").orEmpty(),
                audioOnly = entry.arguments?.getBoolean("audio") ?: false,
                onBack = { navController.popBackStack() }
            )
        }

        composable(Routes.SETTINGS) {
            GlobalSettingsScreen(onBack = { navController.popBackStack() })
        }
    }
    com.wearfile.mcl.ui.wear.DownloadOverlay()
    com.wearfile.mcl.localsend.LocalSendOverlay()
    com.wearfile.mcl.mta.MtaOverlay()
    }
}
