package pe.soltelematic.mobile.ui.commands

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import pe.soltelematic.mobile.core.result.ApiResult
import pe.soltelematic.mobile.domain.model.DeviceCommand
import pe.soltelematic.mobile.domain.model.SendCommandOutcome
import pe.soltelematic.mobile.domain.repository.AssetDetailRepository

data class CommandsUiState(
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    /** Solo plantillas de la plataforma (ver templatesOnly). */
    val commands: List<DeviceCommand> = emptyList(),
    /** type del comando en vuelo; null = ninguno. Solo se permite un envío a la vez. */
    val sendingType: String? = null
)

sealed class CommandSendResult {
    /** La PLATAFORMA aceptó el comando; no significa que el equipo ya lo ejecutó. */
    data object Accepted : CommandSendResult()
    data class Rejected(val errors: List<String>) : CommandSendResult()
    data object NetworkError : CommandSendResult()
}

/**
 * Comandos de UNA unidad. Lo comparten el atajo del mapa y la ficha: una sola lógica de carga, filtro y
 * envío. Una instancia por unidad (koinViewModel con key).
 */
class CommandsViewModel(
    private val assetId: Int,
    private val assetDetailRepository: AssetDetailRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(CommandsUiState())
    val uiState: StateFlow<CommandsUiState> = _uiState.asStateFlow()

    private val _result = MutableSharedFlow<CommandSendResult>(extraBufferCapacity = 1)
    val result: SharedFlow<CommandSendResult> = _result.asSharedFlow()

    init {
        load()
    }

    fun onRetry() = load()

    private fun load() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, loadFailed = false) }
            when (val result = assetDetailRepository.getCommands(assetId)) {
                is ApiResult.Success -> _uiState.update {
                    it.copy(isLoading = false, commands = result.data.templatesOnly())
                }
                is ApiResult.Error -> _uiState.update { it.copy(isLoading = false, loadFailed = true, commands = emptyList()) }
            }
        }
    }

    /**
     * Envía la plantilla tal como está en la plataforma. [target] es el estado ACTUAL de la unidad: la
     * regla de bloqueo en movimiento se vuelve a comprobar aquí, no solo en el botón, para que ningún
     * camino de la UI pueda saltársela.
     */
    fun onSend(command: DeviceCommand, target: CommandTarget) {
        if (_uiState.value.sendingType != null) return
        if (isCommandBlocked(classifyCommand(command), target)) return
        viewModelScope.launch {
            _uiState.update { it.copy(sendingType = command.type) }
            val event = when (val result = assetDetailRepository.sendCommand(assetId, command.type, command.templateAttributes())) {
                is ApiResult.Success -> when (val outcome = result.data) {
                    is SendCommandOutcome.Success -> CommandSendResult.Accepted
                    is SendCommandOutcome.Rejected -> CommandSendResult.Rejected(outcome.errors)
                }
                is ApiResult.Error -> CommandSendResult.NetworkError
            }
            _uiState.update { it.copy(sendingType = null) }
            _result.emit(event)
        }
    }
}
