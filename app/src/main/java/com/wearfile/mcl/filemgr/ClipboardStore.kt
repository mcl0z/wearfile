package com.wearfile.mcl.filemgr

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object ClipboardStore {
    private val _state = MutableStateFlow<Clipboard?>(null)
    val state: StateFlow<Clipboard?> = _state.asStateFlow()

    fun set(clip: Clipboard?) { _state.value = clip }
}
