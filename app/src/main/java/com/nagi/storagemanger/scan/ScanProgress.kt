package com.nagi.storagemanger.scan

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ScanProgress(
    val isScanning: Boolean = false,
    val currentFolder: String = "",
    val scannedFiles: Int = 0,
    val totalFilesEstimate: Int = 0,
    val bytesScanned: Long = 0L,
    val isFinished: Boolean = false,
    val isCancelled: Boolean = false
)

object ScanProgressBus {
    private val _progress = MutableStateFlow(ScanProgress())
    val progress: StateFlow<ScanProgress> = _progress.asStateFlow()

    fun update(state: ScanProgress) {
        _progress.value = state
    }

    fun reset() {
        _progress.value = ScanProgress()
    }
}