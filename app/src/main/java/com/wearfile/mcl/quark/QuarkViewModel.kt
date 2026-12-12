package com.wearfile.mcl.quark

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class QuarkUi(
    val signedIn: Boolean = false, val busy: Boolean = true,
    val login: QuarkLogin? = null, val loginStatus: String = "idle", val failed: Boolean = false,
    val folders: List<QuarkFolder> = listOf(QuarkFolder("0", "/")),
    val files: List<QuarkFile> = emptyList(), val more: Boolean = false, val page: Int = 0
)

class QuarkViewModel(app: Application) : AndroidViewModel(app) {
    private val repository = QuarkRepository(app)
    private val mutable = MutableStateFlow(QuarkUi())
    val state = mutable.asStateFlow()
    private var request: Job? = null
    private var loginJob: Job? = null
    private var polling: Job? = null
    private var active = false
    private var sequence = 0L

    init {
        request = viewModelScope.launch {
            mutable.value = QuarkUi(signedIn = repository.hasSession(), busy = false)
            if (mutable.value.signedIn) load(mutable.value.folders)
        }
    }
    fun setActive(value: Boolean) {
        active = value
        if (value) poll() else { polling?.cancel(); polling = null }
    }
    fun startLogin() {
        request?.cancel(); loginJob?.cancel(); polling?.cancel(); polling = null
        mutable.value = QuarkUi(busy = true)
        loginJob = viewModelScope.launch {
            try {
                val login = repository.startLogin()
                mutable.value = QuarkUi(busy = false, login = login, loginStatus = "pending")
                poll()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { mutable.value = QuarkUi(busy = false, failed = true) }
        }
    }
    private fun poll() {
        if (!active || polling?.isActive == true) return
        val login = mutable.value.login ?: return
        if (mutable.value.loginStatus != "pending") return
        polling = viewModelScope.launch {
            while (active) {
                delay(3000)
                if (System.currentTimeMillis() >= login.expiresAt) {
                    mutable.value = mutable.value.copy(loginStatus = "expired"); break
                }
                try {
                    val status = repository.pollLogin(login)
                    if (status == "approved") {
                        mutable.value = QuarkUi(signedIn = true, busy = false)
                        load(mutable.value.folders); break
                    }
                    mutable.value = mutable.value.copy(loginStatus = status, failed = false)
                    if (status != "pending") break
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { mutable.value = mutable.value.copy(failed = true); delay(7000) }
            }
        }
    }
    fun refresh() { load(mutable.value.folders) }
    fun more() { if (!mutable.value.busy && mutable.value.more) load(mutable.value.folders, true) }
    fun open(file: QuarkFile) { if (file.directory) load(mutable.value.folders + QuarkFolder(file.id, file.name)) }
    fun up() { if (mutable.value.folders.size > 1) load(mutable.value.folders.dropLast(1)) }
    private fun load(folders: List<QuarkFolder>, more: Boolean = false) {
        request?.cancel()
        val serial = ++sequence
        val sameFolder = folders.last().id == mutable.value.folders.last().id
        val page = if (more && sameFolder) mutable.value.page + 1 else 1
        mutable.value = mutable.value.copy(folders = folders, busy = true, failed = false,
            files = if (sameFolder) mutable.value.files else emptyList(),
            more = sameFolder && mutable.value.more, page = if (sameFolder) mutable.value.page else 0)
        request = viewModelScope.launch {
            try {
                val result = repository.listFiles(folders.last().id, page)
                if (serial != sequence) return@launch
                mutable.value = mutable.value.copy(busy = false, failed = false,
                    files = if (more) (mutable.value.files + result.files).distinctBy { it.id } else result.files,
                    more = result.more, page = result.page)
            } catch (e: CancellationException) { throw e }
            catch (_: QuarkAuthException) {
                repository.logout()
                mutable.value = QuarkUi(busy = false, loginStatus = "expired")
            } catch (_: Exception) { if (serial == sequence) mutable.value = mutable.value.copy(busy = false, failed = true) }
        }
    }
    fun logout() {
        sequence++; request?.cancel(); loginJob?.cancel(); polling?.cancel(); polling = null
        QuarkDownloadService.stop(getApplication())
        mutable.value = QuarkUi(busy = true)
        request = viewModelScope.launch { repository.logout(); mutable.value = QuarkUi(busy = false) }
    }
}
