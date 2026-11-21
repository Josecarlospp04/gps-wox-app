package pe.soltelematic.mobile.ui.services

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
import pe.soltelematic.mobile.core.result.ApiError
import pe.soltelematic.mobile.core.result.ApiResult
import pe.soltelematic.mobile.domain.model.DeviceService
import pe.soltelematic.mobile.domain.model.ServiceExpirationBy
import pe.soltelematic.mobile.domain.repository.AssetDetailRepository
import java.time.LocalDate

/**
 * Servicios de mantenimiento de la unidad [assetId] (Informes -> Servicios): lista, alta, edición y baja. La
 * lógica de lista y alta se MOVIÓ aquí desde AssetDetailViewModel (la ficha ya no tiene Servicios); edición y
 * baja son nuevas. Una instancia por unidad: al cambiar de unidad la pantalla crea otra (ver ServicesSection).
 */
class ServicesViewModel(
    private val assetId: Int,
    private val assetDetailRepository: AssetDetailRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(ServicesUiState())
    val uiState: StateFlow<ServicesUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<ServicesEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<ServicesEvent> = _events.asSharedFlow()

    init {
        load()
    }

    /** "Reintentar" tras un error de carga. */
    fun onRetry() = load()

    private fun load() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, loadFailed = false) }
            when (val result = assetDetailRepository.getServices(assetId)) {
                is ApiResult.Success -> _uiState.update { it.copy(isLoading = false, services = result.data) }
                // Con error NO se confunde con "sin servicios": estado propio con reintento.
                is ApiResult.Error -> _uiState.update { it.copy(isLoading = false, loadFailed = true, services = emptyList()) }
            }
        }
    }

    // --- Formulario (alta y edición) ---

    /** Abre el formulario de alta y carga su metadata. */
    fun onCreateClicked() {
        _uiState.update { it.copy(serviceForm = ServiceFormState()) }
        loadFormMetadata()
    }

    /** Abre el formulario de edición prellenado con [service] y carga su metadata. */
    fun onEditClicked(service: DeviceService) {
        _uiState.update { it.copy(serviceForm = service.toFormState()) }
        loadFormMetadata()
    }

    /** También sirve de reintento si GET .../services/create falló: conserva lo que el usuario ya escribió. */
    fun onFormMetadataRetry() {
        _uiState.update { it.copy(serviceForm = it.serviceForm?.copy(isLoadingMetadata = true)) }
        loadFormMetadata()
    }

    private fun loadFormMetadata() {
        viewModelScope.launch {
            when (val result = assetDetailRepository.getServiceCreateForm(assetId)) {
                is ApiResult.Success -> _uiState.update { state ->
                    val form = state.serviceForm ?: return@update state
                    // ODOMETER es la opción por defecto en el alta: recién ahora se conoce odometer_value para
                    // prellenar "Último servicio" -- solo si el usuario aún no escribió nada. Al editar ya viene
                    // prellenado con el valor del servicio y no se pisa.
                    val prefill = if (!form.isEditing && form.lastServiceInput.isBlank() && form.expirationBy == ServiceExpirationBy.ODOMETER) {
                        result.data.odometerValue
                    } else {
                        form.lastServiceInput
                    }
                    state.copy(serviceForm = form.copy(isLoadingMetadata = false, metadata = result.data, lastServiceInput = prefill))
                }
                is ApiResult.Error -> _uiState.update { it.copy(serviceForm = it.serviceForm?.copy(isLoadingMetadata = false)) }
            }
        }
    }

    fun onFormDismissed() {
        _uiState.update { it.copy(serviceForm = null) }
    }

    fun onNameChanged(value: String) = updateForm { copy(name = value) }

    /**
     * Cambiar de rama re-prellena "Último servicio" con el valor correspondiente de la unidad (odometer_value /
     * engine_hours_value); para "days" no hace falta tocar nada, lastServiceDate tiene su propio campo.
     */
    fun onExpirationBySelected(key: String) = updateForm {
        val prefill = when (key) {
            ServiceExpirationBy.ODOMETER -> metadata?.odometerValue.orEmpty()
            ServiceExpirationBy.ENGINE_HOURS -> metadata?.engineHoursValue.orEmpty()
            else -> lastServiceInput
        }
        copy(expirationBy = key, lastServiceInput = prefill)
    }

    fun onIntervalChanged(value: String) = updateForm { copy(intervalInput = value) }

    /** Rama odometer/engine_hours -- el usuario puede editar el valor prellenado. */
    fun onLastServiceInputChanged(value: String) = updateForm { copy(lastServiceInput = value) }

    /** Rama days -- ver ServiceFormState.toRequest para cómo se formatea al enviar. */
    fun onLastServiceDateChanged(date: LocalDate) = updateForm { copy(lastServiceDate = date) }

    fun onTriggerEventLeftChanged(value: String) = updateForm { copy(triggerEventLeftInput = value) }

    fun onDescriptionChanged(value: String) = updateForm { copy(description = value) }

    private fun updateForm(transform: ServiceFormState.() -> ServiceFormState) {
        _uiState.update { state -> state.copy(serviceForm = state.serviceForm?.transform()) }
    }

    /**
     * Guarda: alta (POST) o, si el formulario edita un servicio, edición (PUT). ServiceFormSheet ya validó
     * localmente antes de habilitar el botón. El 422 del servidor viene con la clave "id": se muestra tal cual como
     * mensaje general del formulario, sin cerrarlo ni perder lo escrito.
     */
    fun onSubmitForm() {
        val form = _uiState.value.serviceForm ?: return
        val request = form.toRequest() ?: return
        val editingId = form.editingServiceId
        viewModelScope.launch {
            _uiState.update { it.copy(serviceForm = it.serviceForm?.copy(isSaving = true, error = null)) }
            val result = if (editingId == null) {
                assetDetailRepository.createService(assetId, request)
            } else {
                assetDetailRepository.updateService(editingId, request)
            }
            when (result) {
                is ApiResult.Success -> {
                    _uiState.update { it.copy(serviceForm = null) }
                    load()
                }
                is ApiResult.Error -> {
                    val serverMessage = (result.error as? ApiError.ValidationError)
                        ?.fieldErrors?.values?.flatten()?.firstOrNull()
                    val formError = serverMessage?.let { ServiceFormError.Server(it) } ?: ServiceFormError.Generic
                    _uiState.update { it.copy(serviceForm = it.serviceForm?.copy(isSaving = false, error = formError)) }
                }
            }
        }
    }

    // --- Baja ---

    /** Abre el diálogo de confirmación; no borra nada hasta [onDeleteConfirmed]. */
    fun onDeleteRequested(service: DeviceService) {
        _uiState.update { it.copy(pendingDelete = service) }
    }

    fun onDeleteCancelled() {
        _uiState.update { if (it.isDeleting) it else it.copy(pendingDelete = null) }
    }

    fun onDeleteConfirmed() {
        val service = _uiState.value.pendingDelete ?: return
        if (_uiState.value.isDeleting) return
        viewModelScope.launch {
            _uiState.update { it.copy(isDeleting = true) }
            when (assetDetailRepository.deleteService(service.id)) {
                is ApiResult.Success -> {
                    _uiState.update { it.copy(isDeleting = false, pendingDelete = null) }
                    load()
                }
                is ApiResult.Error -> {
                    _uiState.update { it.copy(isDeleting = false, pendingDelete = null) }
                    _events.tryEmit(ServicesEvent.DeleteFailed)
                }
            }
        }
    }
}
