package app.dexcaster

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class Phase { IDLE, ADVERTISING, UNSUPPORTED, P2P_CONNECTED, NEGOTIATING, STREAMING, ERROR }

data class UiState(
    val phase: Phase = Phase.IDLE,
    val deviceName: String = "",
    val detail: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val fps: Float = 0f
)

/** Servis (ağ) ile Activity (render) arasındaki tek yönlü durum köprüsü. */
object SessionState {
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()
    fun update(block: (UiState) -> UiState) = _state.update(block)
}
