package com.wearfile.mcl.baidu

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class BaiduUi(
    val signedIn: Boolean = false, val busy: Boolean = true,
    val session: BaiduLoginSession? = null, val loginStatus: String = "idle",
    val path: String = "/", val files: List<BaiduFile> = emptyList(),
    val hasMore: Boolean = false, val nextStart: Int = 0, val failed: Boolean = false,
    val downloading: Boolean = false, val downloadResult: Boolean? = null
)

class BaiduViewModel(app: Application) : AndroidViewModel(app) {
    private val repository = BaiduRepository(app)
    private val mutable = MutableStateFlow(BaiduUi())
    val state = mutable.asStateFlow()
    private var request: Job? = null
    private var login: Job? = null
    private var polling: Job? = null
    private var active = false

    init {
        request = viewModelScope.launch {
            val signedIn = repository.hasSession()
            mutable.value = BaiduUi(signedIn = signedIn, busy = false)
            if (signedIn) load("/")
        }
    }

    fun setActive(value: Boolean) {
        active = value
        if (value) poll() else { polling?.cancel(); polling = null }
    }

    fun startLogin() {
        login?.cancel(); polling?.cancel(); request?.cancel()
        mutable.value = BaiduUi(busy = true)
        login = viewModelScope.launch {
            try {
                val session = repository.startLogin()
                mutable.value = BaiduUi(busy = false, session = session, loginStatus = "pending")
                poll()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { mutable.value = BaiduUi(busy = false, failed = true) }
        }
    }

    private fun poll() {
        if (!active || polling?.isActive == true) return
        val session = mutable.value.session ?: return
        if (mutable.value.loginStatus != "pending") return
        polling = viewModelScope.launch {
            var interval = session.interval
            while (active) {
                if (System.currentTimeMillis() / 1000 >= session.expiresAt) {
                    mutable.value = mutable.value.copy(loginStatus = "expired"); break
                }
                delay(interval * 1000L)
                if (System.currentTimeMillis() / 1000 >= session.expiresAt) {
                    mutable.value = mutable.value.copy(loginStatus = "expired"); break
                }
                try {
                    val result = repository.pollLogin(session)
                    interval = result.interval
                    mutable.value = mutable.value.copy(loginStatus = result.status, failed = false)
                    if (result.status == "approved") {
                        mutable.value = BaiduUi(signedIn = true, busy = false)
                        load("/"); break
                    }
                    if (result.status != "pending") break
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) {
                    mutable.value = mutable.value.copy(failed = true)
                    interval = (interval + 5).coerceAtMost(60)
                }
            }
        }
    }

    fun load(path: String = mutable.value.path, more: Boolean = false) {
        request?.cancel()
        val previous = mutable.value
        val samePath = path == previous.path
        val start = if (more && samePath) previous.nextStart else 0
        mutable.value = previous.copy(path = path, busy = true, failed = false,
            files = if (samePath) previous.files else emptyList(),
            hasMore = samePath && previous.hasMore, nextStart = if (samePath) previous.nextStart else 0)
        request = viewModelScope.launch {
            try {
                val page = repository.listFiles(path, start)
                mutable.value = mutable.value.copy(busy = false, failed = false,
                    files = if (more) (mutable.value.files + page.files).distinctBy { it.id } else page.files,
                    hasMore = page.hasMore, nextStart = page.nextStart)
            } catch (e: CancellationException) { throw e }
            catch (_: BaiduAuthException) {
                repository.logout()
                mutable.value = BaiduUi(busy = false, loginStatus = "expired")
            } catch (_: Exception) { mutable.value = mutable.value.copy(busy = false, failed = true) }
        }
    }

    fun up() { load(BaiduPolicy.parent(mutable.value.path)) }

    fun logout() {
        request?.cancel(); login?.cancel(); polling?.cancel()
        mutable.value = BaiduUi(busy = true)
        request = viewModelScope.launch {
            repository.logout()
            mutable.value = BaiduUi(busy = false)
        }
    }

    fun download(file: BaiduFile) {
        if (mutable.value.downloading) return
        mutable.value = mutable.value.copy(downloading = true, downloadResult = null)
        viewModelScope.launch {
            val ok = try {
                BaiduDownloads.enqueue(getApplication(), file)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: BaiduAuthException) {
                repository.logout()
                mutable.value = BaiduUi(busy = false, loginStatus = "expired")
                return@launch
            } catch (_: Exception) {
                false
            }
            mutable.value = mutable.value.copy(downloading = false, downloadResult = ok)
        }
    }

    fun clearDownloadResult() { mutable.value = mutable.value.copy(downloadResult = null) }
}
