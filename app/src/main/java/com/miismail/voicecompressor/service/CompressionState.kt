package com.miismail.voicecompressor.service

import com.miismail.voicecompressor.encoder.SourceFile
import com.miismail.voicecompressor.storage.SavedFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface CompressionState {
    data object Idle : CompressionState
    data class Inspecting(val name: String?) : CompressionState
    data class Ready(val source: SourceFile) : CompressionState
    /** [progress] is 0..1, or null when the source duration is unknown. */
    data class Running(val source: SourceFile, val progress: Float?) : CompressionState
    data class Done(val source: SourceFile, val saved: SavedFile, val outputBytes: Long) : CompressionState
    /** The MP3 would not be smaller than the original, so nothing was saved. */
    data class Skipped(val source: SourceFile, val wouldBeBytes: Long) : CompressionState
    data class Failed(val source: SourceFile?, val message: String) : CompressionState
    data class Cancelled(val source: SourceFile) : CompressionState
}

/** Process-wide single source of truth shared by the service and the UI. */
object CompressionRepository {
    private val _state = MutableStateFlow<CompressionState>(CompressionState.Idle)
    val state: StateFlow<CompressionState> = _state.asStateFlow()

    /** Whether the activity is visible; decides if a completion notification is worth posting. */
    @Volatile var uiVisible: Boolean = false

    fun set(newState: CompressionState) {
        _state.value = newState
    }

    val isBusy: Boolean get() = _state.value is CompressionState.Running
}
