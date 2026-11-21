package pe.soltelematic.mobile.ui.map

import androidx.lifecycle.DefaultLifecycleObserver
import android.os.SystemClock
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import pe.soltelematic.mobile.core.navigation.MapFocusRequestBus
import pe.soltelematic.mobile.core.network.RealtimePoller
import pe.soltelematic.mobile.core.network.SocketRealtimeClient
import pe.soltelematic.mobile.core.network.UnseenEventsPoller
import pe.soltelematic.mobile.core.result.ApiError
import pe.soltelematic.mobile.core.format.speedToKph
import pe.soltelematic.mobile.core.result.ApiResult
import pe.soltelematic.mobile.core.storage.UserPreferencesDataStore
import pe.soltelematic.mobile.data.repository.LastRouteResult
import pe.soltelematic.mobile.data.repository.findLastRoute
import pe.soltelematic.mobile.data.repository.hasDrive
import pe.soltelematic.mobile.domain.model.Asset
import pe.soltelematic.mobile.domain.model.AssetFilter
import pe.soltelematic.mobile.domain.model.AssetStatusType
import pe.soltelematic.mobile.domain.model.GeoPoint
import pe.soltelematic.mobile.domain.model.GeofenceCreateRequest
import pe.soltelematic.mobile.domain.model.GeofenceShape
import pe.soltelematic.mobile.domain.model.HistoryStopLeg
import pe.soltelematic.mobile.domain.model.MapType
import pe.soltelematic.mobile.domain.repository.AssetDetailRepository
import pe.soltelematic.mobile.domain.repository.AssetRepository
import pe.soltelematic.mobile.domain.repository.GeofencesRepository
import pe.soltelematic.mobile.ui.history.AddressResolution
import pe.soltelematic.mobile.ui.history.InfoCardData
import pe.soltelematic.mobile.ui.history.InfoCardKey
import pe.soltelematic.mobile.ui.history.RouteMapData
import pe.soltelematic.mobile.ui.history.toInfoCardData
import pe.soltelematic.mobile.ui.history.InfoCardState
import pe.soltelematic.mobile.ui.history.infoCardFor
import pe.soltelematic.mobile.ui.map.engine.RouteMarkerKey
import pe.soltelematic.mobile.ui.history.toRouteMapData
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// Refresco completo del recorrido de hoy mientras dura el modo (los puntos entre refrescos llegan
// por el sondeo de 7 s, ver withLivePoint).
private const val TODAY_REFRESH_INTERVAL_MS = 60_000L

class MapViewModel(
    private val assetRepository: AssetRepository,
    private val realtimePoller: RealtimePoller,
    private val socketRealtimeClient: SocketRealtimeClient,
    private val unseenEventsPoller: UnseenEventsPoller,
    private val geofencesRepository: GeofencesRepository,
    private val userPreferences: UserPreferencesDataStore,
    // Mismo repositorio que ya usa AssetDetailViewModel para "HOY" -- la hoja inferior del mapa
    // reutiliza device/{id}+history y la geocodificación en vez de duplicar ese camino de red.
    private val assetDetailRepository: AssetDetailRepository,
    private val mapFocusRequestBus: MapFocusRequestBus
) : ViewModel() {

    // history de hoy compartido: estadísticas de la hoja y cola del día salen de UNA sola petición (ver SharedTodayRoute).
    private val sharedTodayRoute = SharedTodayRoute(
        now = { SystemClock.elapsedRealtime() },
        fetch = { id -> assetDetailRepository.getTodayRoute(id) }
    )

    // Caché de direcciones por coordenada exacta, mismo patrón que HistoryViewModel/EventsViewModel:
    // vive mientras viva este ViewModel (una entrada al mapa), no persiste entre reaperturas.
    private val addressCache = mutableMapOf<GeoPoint, String?>()

    private var statsJob: Job? = null
    private var addressJob: Job? = null
    private var sensorsJob: Job? = null

    // Última lectura de sensores de la hoja (ver shouldRefreshSensors): para qué lastSeenAt y cuándo.
    private var sensorsFetchedForLastSeen: Instant? = null
    private var sensorsFetchedAtMs = 0L
    private var trackJob: Job? = null
    private var switchToTodayJob: Job? = null

    private val _uiState = MutableStateFlow(MapUiState())
    val uiState: StateFlow<MapUiState> = _uiState.asStateFlow()

    // Se piden una sola vez por apertura de mapa (no en cada ciclo de polling): geocercas cambian
    // rara vez. El flag evita repetir la llamada cada vez que el interruptor pasa a "on".
    private var geofencesRequested = false

    // Encuadre automático UNA SOLA VEZ, cuando lleguen las primeras posiciones -- nunca en cada
    // ciclo de polling (cada 7s), o la cámara se movería sola mientras el usuario mira el mapa.
    // Vive como var de instancia (no en MapUiState): este ViewModel está scoped a la entrada del
    // NavHost para Destination.Map, y el logout hace popUpTo(...){inclusive=true} sobre todo el
    // grafo (ver SoltelematicNavHost), así que un nuevo login siempre trae una instancia nueva de
    // MapViewModel con este flag en false -- VERIFICADO en dispositivo (logout -> login -> el
    // mapa vuelve a encuadrar solo), no solo razonado sobre el papel.
    private var hasAutoFitted = false

    private val _autoFitCamera = MutableSharedFlow<List<GeoPoint>>(extraBufferCapacity = 1)
    val autoFitCamera: SharedFlow<List<GeoPoint>> = _autoFitCamera.asSharedFlow()

    // Foco pedido desde la ficha de la unidad (ver MapFocusRequestBus/focusOnAsset). Si todavía no
    // hay posiciones cargadas cuando se pide el foco (instancia de mapa recién creada, ver
    // SoltelematicNavHost -- onNavigateToMap empuja una entrada nueva de Destination.Map), queda acá
    // hasta que la primera carga de assets resuelva esa unidad.
    private var pendingFocusAssetId: Int? = null
    private var pendingFocusOpenSheet = false

    private val _geofenceCreateEvent = MutableSharedFlow<GeofenceCreateEvent>(extraBufferCapacity = 1)
    val geofenceCreateEvent: SharedFlow<GeofenceCreateEvent> = _geofenceCreateEvent.asSharedFlow()

    // Actualización en vivo del recorrido de hoy (etapa 3). El bucle solo corre con el modo activo, la
    // app en primer plano y la pestaña Mapa visible (ver init). Mismo patrón de ProcessLifecycleOwner
    // que RealtimePoller / HistoryViewModel.
    private val isForeground = MutableStateFlow(true)
    private val mapVisible = MutableStateFlow(false)
    private val refreshNow = Channel<Unit>(Channel.CONFLATED)
    private var liveLoopAssetId: Int? = null
    private var lastRefreshFailed = false
    private var lastTrackedId: Int? = null
    // Cola del día (ver DayTrail.kt): aviso de resincronización inmediata y último estado de movimiento visto.
    private val dayTrailRefreshNow = Channel<Unit>(Channel.CONFLATED)
    private var lastDayTrailId: Int? = null
    private var lastDayTrailMoving: Boolean? = null
    private var lastTrackedMoving: Boolean? = null

    private val lifecycleObserver = object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) { isForeground.value = true }
        override fun onStop(owner: LifecycleOwner) { isForeground.value = false }
    }

    private val _todayRefreshFailed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Un refresco falló (una sola vez hasta que otro tenga éxito): aviso discreto, sin tocar el panel. */
    val todayRefreshFailed: SharedFlow<Unit> = _todayRefreshFailed.asSharedFlow()

    private val _geofenceDeleteEvent = MutableSharedFlow<GeofenceDeleteEvent>(extraBufferCapacity = 1)
    val geofenceDeleteEvent: SharedFlow<GeofenceDeleteEvent> = _geofenceDeleteEvent.asSharedFlow()

    init {
        // El foco de "Ver en mapa" NO se consume acá: puede haber dos instancias de este ViewModel
        // vivas a la vez y la vieja se lo llevaría -- ver consumeFocusRequests y MapFocusRequestBus.
        viewModelScope.launch {
            assetRepository.observeAssets().collect { assets ->
                _uiState.update {
                    it.copy(
                        assets = assets,
                        hasBlockedAssets = assets.any { asset -> asset.status.type == AssetStatusType.BLOCKED }
                    )
                }
                triggerAutoFitIfNeeded()
                resolvePendingFocusIfNeeded(assets)
                onAssetsUpdatedForTrack(assets)
                refreshSensorsIfNeeded(assets)
                onAssetsUpdatedForDayTrail(assets)
            }
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(lifecycleObserver)
        viewModelScope.launch {
            combine(
                _uiState.map { it.todayTrack?.assetId }.distinctUntilChanged(),
                isForeground,
                mapVisible
            ) { id, foreground, visible -> if (id != null && foreground && visible) id else null }
                .distinctUntilChanged()
                .collectLatest { id ->
                    if (id == null) return@collectLatest
                    // Mismo id que el bucle anterior = se reanudó (primer plano / pestaña): refresco
                    // inmediato. Id nuevo = la carga inicial ya está en camino, no se duplica.
                    val resumed = id == liveLoopAssetId
                    liveLoopAssetId = id
                    liveLoop(id, refreshFirst = resumed)
                }
        }
        // Cola del día: el bucle solo corre con una unidad resaltada, la app en primer plano y la pestaña Mapa
        // visible. Sin unidad (o con la Última ruta activa) la limpia; en segundo plano se pausa conservándola.
        viewModelScope.launch {
            combine(
                _uiState.map { it.dayTrailSubjectId() }.distinctUntilChanged(),
                isForeground,
                mapVisible
            ) { id, foreground, visible -> id to (foreground && visible) }
                .distinctUntilChanged()
                .collectLatest { (id, active) -> runDayTrail(id, active) }
        }
        viewModelScope.launch {
            unseenEventsPoller.unseenCount.collect { count ->
                _uiState.update { it.copy(unseenEventsCount = count) }
            }
        }
        viewModelScope.launch {
            // Colecciona el Flow en vez de leerlo una vez con .first(): si el día de mañana el
            // interruptor también vive en un panel de ajustes, este ViewModel se mantiene
            // sincronizado sin código adicional -- no depende de ser la única fuente de escritura.
            userPreferences.showGeofences.collect { enabled ->
                _uiState.update { it.copy(showGeofences = enabled) }
                if (enabled) loadGeofencesIfNeeded()
            }
        }
        viewModelScope.launch {
            userPreferences.volumeUnit.collect { unit ->
                _uiState.update { it.copy(volumeUnit = unit) }
            }
        }
        viewModelScope.launch {
            userPreferences.mapType.collect { type ->
                _uiState.update { it.copy(mapType = type) }
            }
        }
        viewModelScope.launch {
            userPreferences.showTail.collect { enabled ->
                _uiState.update { it.copy(showTail = enabled) }
            }
        }
        viewModelScope.launch {
            userPreferences.speedRanges.collect { ranges ->
                _uiState.update { it.copy(speedRanges = ranges) }
            }
        }
        refresh()
        // Bloque C: devices/map (arriba) para la carga inicial, polling para lo que sigue. El
        // socket queda registrado pero SOCKET_REALTIME_ENABLED lo apaga -- start() no hace nada
        // hasta que se active esa bandera.
        realtimePoller.start(viewModelScope)
        socketRealtimeClient.start(viewModelScope)
        unseenEventsPoller.start(viewModelScope)
    }

    override fun onCleared() {
        ProcessLifecycleOwner.get().lifecycle.removeObserver(lifecycleObserver)
        socketRealtimeClient.stop()
    }

    fun onToggleGeofencesVisibility() {
        viewModelScope.launch {
            userPreferences.setShowGeofences(!_uiState.value.showGeofences)
        }
    }

    fun onMapTypeSelected(type: MapType) {
        viewModelScope.launch {
            userPreferences.setMapType(type)
        }
    }

    // Toda la flota (state.assets) salvo que el usuario ya haya tocado un filtro o buscado algo
    // antes de que llegue el primer refresco (arranque lento): ahí se respeta esa intención y se
    // encuadra solo lo visible (state.visibleAssets), en vez de saltar a toda la flota e ignorar
    // lo que el usuario acaba de filtrar.
    private suspend fun triggerAutoFitIfNeeded() {
        if (hasAutoFitted) return
        // Hay un foco pendiente (ver focusOnAsset): encuadrar toda la flota acá competiría por la
        // cámara con el centrado que pide ese foco -- esa carrera es justo lo que antes hacía que
        // "Ver en mapa" recentrara sin cambiar el zoom (el fitAll de la flota ganaba). Se marca
        // igual hasAutoFitted para que un ciclo de polling posterior no reintente el encuadre y
        // deshaga el foco ya resuelto.
        if (pendingFocusAssetId != null) {
            hasAutoFitted = true
            return
        }
        val state = _uiState.value
        val hasActiveFilterOrSearch = state.activeFilter != AssetFilter.ALL || state.searchQuery.isNotBlank()
        val candidateAssets = if (hasActiveFilterOrSearch) state.visibleAssets else state.assets
        val positions = candidateAssets.mapNotNull { it.position }
        if (positions.isEmpty()) return
        hasAutoFitted = true
        _autoFitCamera.emit(positions)
    }

    private fun loadGeofencesIfNeeded() {
        if (geofencesRequested) return
        geofencesRequested = true
        viewModelScope.launch {
            when (val result = geofencesRepository.getGeofences()) {
                is ApiResult.Success -> _uiState.update { it.copy(geofences = result.data) }
                // Contexto, no información crítica: un fallo acá no degrada el mapa (ver plan).
                is ApiResult.Error -> Unit
            }
        }
    }

    fun onSearchQueryChange(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun onFilterSelected(filter: AssetFilter) {
        _uiState.update { it.copy(activeFilter = filter) }
    }

    /**
     * La hoja se abre YA con esto (lo que ya trae Asset, de devices/map) -- distancia/conducción/
     * detenido/dirección llegan después y solo rellenan sus propios placeholders (ver
     * loadSelectedAssetStats/loadSelectedAssetAddress), nunca bloquean ni retrasan la apertura.
     */
    fun onAssetSelected(id: Int) {
        if (_uiState.value.selectedAssetId == id) {
            // Segundo toque sobre la unidad cuya hoja ya está abierta: no recarga la hoja, solo
            // vuelve a seguirla y a encuadrarla.
            // Si la hoja estaba minimizada, tocar de nuevo la unidad la restaura.
            _uiState.update { it.copy(isFollowing = true, focusRequestId = it.focusRequestId + 1, isSheetMinimized = false) }
            return
        }
        _uiState.update {
            it.copy(
                selectedAssetId = id,
                // Un toque directo sobre un marcador reemplaza cualquier foco pendiente de "Ver en
                // mapa" -- solo debe quedar resaltada la unidad que el usuario acaba de tocar.
                focusedAssetId = null,
                isFollowing = true,
                focusRequestId = it.focusRequestId + 1,
                isSelectedAssetStatsLoading = true,
                selectedAssetStats = emptyList(),
                isSelectedAssetAddressLoading = true,
                selectedAssetAddress = null,
                isSheetMinimized = false,
                sensorsStatus = SheetSensorsStatus.LOADING,
                selectedAssetSensors = emptyList()
            )
        }
        loadSelectedAssetStats(id)
        loadSelectedAssetAddress(id)
        loadSelectedAssetSensors(id, silent = false)
    }

    /** Minimizar / restaurar la hoja (botón, arrastre o toque en la barra). No toca selección, cola ni cámara. */
    fun onSheetMinimizedChange(minimized: Boolean) = _uiState.update { it.withSheetMinimized(minimized) }

    /** "Reintentar" tras un error al leer los sensores de la hoja. */
    fun onSheetSensorsRetry() {
        val id = _uiState.value.selectedAssetId ?: return
        _uiState.update { it.copy(sensorsStatus = SheetSensorsStatus.LOADING) }
        loadSelectedAssetSensors(id, silent = false)
    }

    /**
     * Sensores de la hoja (device/{id}, el único endpoint que los trae). [silent] = relectura del
     * sondeo: no vuelve a mostrar "cargando" y un fallo conserva la lista anterior sin avisar.
     */
    private fun loadSelectedAssetSensors(id: Int, silent: Boolean) {
        sensorsJob?.cancel()
        sensorsFetchedAtMs = SystemClock.elapsedRealtime()
        sensorsFetchedForLastSeen = _uiState.value.assets.firstOrNull { it.id == id }?.lastSeenAt
        sensorsJob = viewModelScope.launch {
            when (val result = assetDetailRepository.getDetail(id)) {
                is ApiResult.Success -> _uiState.update { state ->
                    // Puede llegar tarde, con otra unidad ya seleccionada o la hoja cerrada.
                    if (state.selectedAssetId == id) {
                        state.copy(sensorsStatus = SheetSensorsStatus.READY, selectedAssetSensors = result.data.sensors)
                    } else {
                        state
                    }
                }
                is ApiResult.Error -> if (!silent) _uiState.update { state ->
                    if (state.selectedAssetId == id) state.copy(sensorsStatus = SheetSensorsStatus.ERROR) else state
                }
            }
        }
    }

    /** En cada sondeo: si la unidad de la hoja reportó algo nuevo, relee sus sensores (máx. 1 vez/30 s). */
    private fun refreshSensorsIfNeeded(assets: List<Asset>) {
        val state = _uiState.value
        val id = state.selectedAssetId ?: return
        if (state.sensorsStatus != SheetSensorsStatus.READY) return
        val lastSeen = assets.firstOrNull { it.id == id }?.lastSeenAt
        if (shouldRefreshSensors(sensorsFetchedForLastSeen, lastSeen, sensorsFetchedAtMs, SystemClock.elapsedRealtime())) {
            loadSelectedAssetSensors(id, silent = true)
        }
    }

    /**
     * Se llama desde un LaunchedEffect de MapScreen, NO desde init/viewModelScope: la pestaña Mapa y
     * el Mapa apilado por "Ver en mapa" tienen cada uno su MapViewModel vivo al mismo tiempo, y un
     * colector en viewModelScope de la instancia tapada se llevaba el foco. El efecto de la pantalla
     * tapada sí se cancela al salir de composición, así que solo la visible consume. Ver
     * MapFocusRequestBus (las dos trampas).
     */
    suspend fun consumeFocusRequests() {
        mapFocusRequestBus.request.collect { request ->
            if (request != null) {
                // Se limpia apenas se consume: volver después a la pestaña Mapa (o que esta misma
                // pantalla reinicie su efecto) no debe volver a centrar sobre esta unidad.
                mapFocusRequestBus.clear()
                focusOnAsset(request.assetId, request.openSheet)
            }
        }
    }

    /**
     * Entrada desde MapFocusRequestBus (ver consumeFocusRequests): a diferencia de tocar un
     * marcador, esto NO abre la hoja inferior -- el usuario ya viene de la ficha de la unidad, así
     * que solo hace falta centrar la cámara (con zoom cercano, ver MapCameraController.centerOn) y
     * resaltar el marcador (focusedAssetId, ver MapUiState.highlightedAssetId). También puede
     * llegar con el mapa recién creado (sin assets todavía, ver SoltelematicNavHost) o mirando otra
     * zona, así que sí hace falta mover la cámara explícitamente en vez de confiar en el encuadre
     * automático.
     */
    private fun focusOnAsset(id: Int, openSheet: Boolean) {
        // "Ver en mapa" / Unidades mandan sobre el modo "Recorrido de hoy": se sale de él primero.
        if (_uiState.value.todayTrack != null) onExitTodayTrack()
        pendingFocusOpenSheet = openSheet
        revealAssetIfHidden(id)
        val position = _uiState.value.assets.firstOrNull { it.id == id }?.position
        if (openSheet) {
            // Desde Unidades: misma selección que tocar el marcador (hoja + cola + encuadre, ver
            // MapScreen).
            if (position != null) {
                pendingFocusAssetId = null
                onAssetSelected(id)
            } else {
                pendingFocusAssetId = id
            }
            return
        }
        if (position != null) {
            pendingFocusAssetId = null
            focusWithoutSheet(id)
        } else {
            pendingFocusAssetId = id
        }
    }

    /**
     * Enfoque sin hoja: cola + seguimiento de la unidad. Cierra la hoja que hubiera abierta -- la
     * ficha se abre desde "Ver detalle" con la hoja puesta y al volver (popBackStack) ese estado
     * seguía vivo en este ViewModel, así que "Ver en mapa" terminaba con la hoja encima.
     */
    private fun focusWithoutSheet(id: Int) {
        statsJob?.cancel()
        addressJob?.cancel()
        sensorsJob?.cancel()
        _uiState.update {
            it.copy(
                selectedAssetId = null,
                focusedAssetId = id,
                isFollowing = true,
                focusRequestId = it.focusRequestId + 1,
                isSelectedAssetStatsLoading = false,
                selectedAssetStats = emptyList(),
                isSelectedAssetAddressLoading = false,
                selectedAssetAddress = null,
                isSheetMinimized = false,
                sensorsStatus = SheetSensorsStatus.LOADING,
                selectedAssetSensors = emptyList()
            )
        }
    }

    /** Deja de seguir sin tocar selección, hoja ni cola. */
    fun onStopFollowing() {
        if (_uiState.value.isFollowing) _uiState.update { it.copy(isFollowing = false) }
    }

    /** Gesto del usuario sobre el mapa (arrastrar, pellizcar, rotar). */
    fun onCameraGesture() = onStopFollowing()

    /**
     * Cerrar la hoja (fondo, deslizar o Atrás) conserva la unidad enfocada: queda como tras "Ver en
     * mapa" (cola + seguimiento, sin hoja). Quitar el enfoque es tocar el mapa vacío
     * (onBottomSheetDismissed).
     */
    fun onBottomSheetClosed() {
        val id = _uiState.value.selectedAssetId ?: return
        statsJob?.cancel()
        addressJob?.cancel()
        sensorsJob?.cancel()
        _uiState.update {
            it.copy(
                selectedAssetId = null,
                focusedAssetId = id,
                isSelectedAssetStatsLoading = false,
                selectedAssetStats = emptyList(),
                isSelectedAssetAddressLoading = false,
                selectedAssetAddress = null,
                isSheetMinimized = false,
                sensorsStatus = SheetSensorsStatus.LOADING,
                selectedAssetSensors = emptyList()
            )
        }
    }

    /**
     * Hay una sola instancia de mapa (la pestaña), así que su chip de filtro o su búsqueda pueden
     * estar activos al llegar un foco: si ocultarían la unidad se vuelve a "Todas" y se limpia la
     * búsqueda; si no la ocultan, no se tocan. Sin la unidad cargada todavía no hay nada que
     * evaluar (se reintenta al resolver el foco pendiente).
     */
    private fun revealAssetIfHidden(id: Int) {
        val state = _uiState.value
        val asset = state.assets.firstOrNull { it.id == id } ?: return
        if (asset !in state.visibleAssets) {
            _uiState.update { it.copy(activeFilter = AssetFilter.ALL, searchQuery = "") }
        }
    }

    private fun resolvePendingFocusIfNeeded(assets: List<Asset>) {
        val id = pendingFocusAssetId ?: return
        if (assets.firstOrNull { it.id == id }?.position == null) return
        pendingFocusAssetId = null
        revealAssetIfHidden(id)
        if (pendingFocusOpenSheet) {
            onAssetSelected(id)
        } else {
            focusWithoutSheet(id)
        }
    }

    fun onBottomSheetDismissed() {
        statsJob?.cancel()
        addressJob?.cancel()
        sensorsJob?.cancel()
        _uiState.update {
            it.copy(
                selectedAssetId = null,
                // Mismo botón que "cerrar hoja" para el caso sin hoja: tocar el mapa vacío tras un
                // foco de "Ver en mapa" también debe apagar su resaltado (ver onMapClick).
                focusedAssetId = null,
                isFollowing = false,
                isSelectedAssetStatsLoading = false,
                selectedAssetStats = emptyList(),
                isSelectedAssetAddressLoading = false,
                selectedAssetAddress = null,
                isSheetMinimized = false,
                sensorsStatus = SheetSensorsStatus.LOADING,
                selectedAssetSensors = emptyList()
            )
        }
    }

    // --- Recorrido de hoy ---

    /**
     * Entrar al modo (o cambiar de unidad estando en él) desde una sugerencia del buscador. Cierra
     * hoja/foco/seguimiento -- en el modo no hay ninguno -- y limpia la búsqueda: ya cumplió su
     * trabajo y, al salir, no debe dejar el mapa filtrado por el nombre de esta unidad.
     */
    fun onTrackTodaySelected(id: Int) {
        if (_uiState.value.assets.none { it.id == id }) return
        statsJob?.cancel()
        addressJob?.cancel()
        sensorsJob?.cancel()
        _uiState.update {
            it.copy(
                selectedAssetId = null,
                focusedAssetId = null,
                isFollowing = false,
                isSelectedAssetStatsLoading = false,
                selectedAssetStats = emptyList(),
                isSelectedAssetAddressLoading = false,
                selectedAssetAddress = null,
                isSheetMinimized = false,
                sensorsStatus = SheetSensorsStatus.LOADING,
                selectedAssetSensors = emptyList(),
                searchQuery = "",
                todayTrack = TodayTrackState(assetId = id)
            )
        }
        loadLastRoute(id)
    }

    /** Enter en el buscador: solo selecciona si hay una única sugerencia. */
    fun onSearchSubmit() {
        val only = _uiState.value.searchSuggestions.singleOrNull() ?: return
        onTrackTodaySelected(only.id)
    }

    fun onTodayTrackRetry() {
        val track = _uiState.value.todayTrack ?: return
        _uiState.update { it.copy(todayTrack = track.copy(status = TodayTrackStatus.LOADING)) }
        loadLastRoute(track.assetId)
    }

    /** Tocar la unidad seguida (único marcador visible en el modo): centra la cámara en ella. */
    fun onTrackedAssetTapped() {
        _uiState.update { state ->
            val track = state.todayTrack ?: return@update state
            state.copy(todayTrack = track.copy(centerRequestId = track.centerRequestId + 1))
        }
    }

    /**
     * Toque en un icono de la ruta (parada, partida/llegada o evento): abre su tarjeta de información.
     * No selecciona ningún tramo (en el mapa principal tocar una parada no lo hacía; la cámara la centra
     * el propio SDK, ver GoogleMapEngine).
     */
    fun onRouteMarkerTapped(key: RouteMarkerKey) {
        val track = _uiState.value.todayTrack ?: return
        val data = track.route?.infoCardFor(key) ?: return
        showInfoCard(InfoCardKey.Marker(key), data)
    }

    /**
     * Toque en una flecha de transmisión (índice de la capa dibujada): abre su tarjeta con fecha, hora,
     * dirección y coordenadas. Vale para la Última ruta y para la cola del día; no mueve la cámara ni toca
     * la selección, el seguimiento o la hoja.
     */
    fun onArrowTapped(index: Int) {
        val state = _uiState.value
        val arrow = when {
            state.todayTrack != null -> state.todayTrack.arrowAt(index)
            state.dayTrail?.status == DayTrailStatus.READY -> state.dayTrail.arrowAt(index)
            else -> null
        } ?: return
        showInfoCard(InfoCardKey.Arrow(index), arrow.toInfoCardData())
    }

    /** Abre la tarjeta en la Última ruta o, si no está activa, en la cola del día; resuelve la dirección con addressCache. */
    private fun showInfoCard(key: InfoCardKey, data: InfoCardData) {
        val point = data.point
        val address = when {
            point == null -> AddressResolution.Resolved(null)
            addressCache.containsKey(point) -> AddressResolution.Resolved(addressCache.getValue(point))
            else -> AddressResolution.Loading
        }
        updateActiveInfoCard { InfoCardState(key, data, address) }
        if (address !is AddressResolution.Loading || point == null) return
        viewModelScope.launch {
            val resolved = when (val result = assetDetailRepository.getAddress(point.lat, point.lng)) {
                is ApiResult.Success -> result.data
                is ApiResult.Error -> null
            }
            addressCache[point] = resolved
            // Descarta la respuesta si la tarjeta ya es otra o se cerró.
            updateActiveInfoCard { card ->
                if (card != null && card.key == key && card.data.point == point) {
                    card.copy(address = AddressResolution.Resolved(resolved))
                } else {
                    card
                }
            }
        }
    }

    // La tarjeta vive en la Última ruta si el modo está activo y, si no, en la cola del día.
    private fun updateActiveInfoCard(transform: (InfoCardState?) -> InfoCardState?) {
        _uiState.update { state ->
            val track = state.todayTrack
            val trail = state.dayTrail
            when {
                track != null -> state.copy(todayTrack = track.copy(infoCard = transform(track.infoCard)))
                trail != null -> state.copy(dayTrail = trail.copy(infoCard = transform(trail.infoCard)))
                else -> state
            }
        }
    }

    /** Botón de cerrar de la tarjeta, o toque en el mapa vacío (no sale del modo). */
    fun onInfoCardDismissed() = updateActiveInfoCard { null }


    /** "Ajustar zoom" dentro del modo: vuelve a encuadrar el recorrido completo. */
    fun onTrackReframe() {
        _uiState.update { state ->
            val track = state.todayTrack ?: return@update state
            // El resaltado de un tramo no sobrevive a "ver todo el recorrido".
            state.copy(todayTrack = track.copy(frameRequestId = track.frameRequestId + 1, selectedLegIndex = null))
        }
    }

    fun onTodayPanelExpandedChange(expanded: Boolean) = updateTrack { it.withPanelExpanded(expanded) }

    /** Fila de tramo tocada en el panel: resalta, pliega el panel y pide encuadrar (ver withLegSelected). */
    fun onTodayLegSelected(legIndex: Int) = updateTrack { it.withLegSelected(legIndex) }

    /** Atrás en el modo: pliega el panel si está desplegado; si no, sale. */
    fun onTodayTrackBack() {
        val track = _uiState.value.todayTrack ?: return
        val next = track.afterBack()
        if (next == null) onExitTodayTrack() else updateTrack { next }
    }

    /** Misma mecánica que HistoryViewModel.onStopRowVisible: solo se pide al entrar la fila en pantalla. */
    fun onTodayStopRowVisible(legIndex: Int, point: GeoPoint) {
        val track = _uiState.value.todayTrack ?: return
        if (track.addresses.containsKey(legIndex)) return
        if (addressCache.containsKey(point)) {
            setTodayAddress(track.assetId, legIndex, point, AddressResolution.Resolved(addressCache.getValue(point)))
            return
        }
        setTodayAddress(track.assetId, legIndex, point, AddressResolution.Loading)
        viewModelScope.launch {
            val resolved = when (val result = assetDetailRepository.getAddress(point.lat, point.lng)) {
                is ApiResult.Success -> result.data
                is ApiResult.Error -> null
            }
            addressCache[point] = resolved
            setTodayAddress(track.assetId, legIndex, point, AddressResolution.Resolved(resolved))
        }
    }

    private fun updateTrack(transform: (TodayTrackState) -> TodayTrackState) {
        _uiState.update { state ->
            val track = state.todayTrack ?: return@update state
            state.copy(todayTrack = transform(track))
        }
    }

    // Descarta la respuesta si llegó tarde: otra unidad, otro recorrido o la fila ya no es esa parada.
    private fun setTodayAddress(assetId: Int, legIndex: Int, point: GeoPoint, resolution: AddressResolution) {
        updateTrack { track ->
            val leg = track.route?.legs?.getOrNull(legIndex)
            if (track.assetId != assetId || (leg as? HistoryStopLeg)?.start?.point != point) {
                track
            } else {
                track.copy(addresses = track.addresses + (legIndex to resolution))
            }
        }
    }

    /** MapScreen entra/sale de composición: fuera de la pestaña Mapa no hay refrescos. */
    fun onMapVisibilityChanged(visible: Boolean) {
        mapVisible.value = visible
    }

    // Puntos en vivo y cambio movimiento <-> detenida de la unidad seguida, desde lo que ya observa
    // este ViewModel (Room, alimentado por el sondeo de 7 s): no hay ninguna llamada de red propia.
    private fun onAssetsUpdatedForTrack(assets: List<Asset>) {
        val track = _uiState.value.todayTrack
        if (track == null) {
            lastTrackedId = null
            lastTrackedMoving = null
            return
        }
        val asset = assets.firstOrNull { it.id == track.assetId } ?: return
        val moving = asset.status.type == AssetStatusType.ONLINE
        if (lastTrackedId != track.assetId) {
            lastTrackedId = track.assetId
            lastTrackedMoving = moving
        } else if (lastTrackedMoving != moving) {
            lastTrackedMoving = moving
            refreshNow.trySend(Unit)
            if (moving) switchToTodayIfShowingPastDay(track)
        }
        // Puntos en vivo solo si el día mostrado es hoy: sobre un día pasado no tienen sentido.
        if (track.dayDate != LocalDate.now()) return
        val position = asset.position ?: return
        val speedKph = speedToKph(asset.speedKph, asset.speedUnit)
        updateTrack { it.withLivePoint(position, asset.lastSeenAt ?: Instant.now(), speedKph, asset.icon.courseDegrees) }
    }

    private suspend fun liveLoop(id: Int, refreshFirst: Boolean) {
        refreshNow.tryReceive() // descarta avisos acumulados mientras estaba en pausa
        var refresh = refreshFirst
        while (true) {
            if (refresh) refreshTodayTrack(id)
            refresh = true
            // Espera el intervalo, o menos si la unidad cambió de movimiento a detenida (o al revés).
            withTimeoutOrNull(TODAY_REFRESH_INTERVAL_MS) { refreshNow.receive() }
        }
    }

    /**
     * Refresco completo: NO reencuadra, no toca el panel ni la selección que siga existiendo (ver
     * withRefreshedRoute). Un fallo conserva lo dibujado y avisa una vez. Si se cruzó la medianoche
     * se recarga el nuevo día como una carga inicial.
     */
    private suspend fun refreshTodayTrack(id: Int) {
        val track = _uiState.value.todayTrack ?: return
        if (track.assetId != id) return
        val today = LocalDate.now()
        if (track.isStaleDay(today)) {
            lastRefreshFailed = false
            updateTrack { it.forNewDay(today) }
            loadLastRoute(id)
            return
        }
        // Mostrando un día pasado no hay actualización en vivo; solo se vigila si la unidad ya se
        // mueve (cubre el caso en que se abrió el modo con la unidad en marcha y hoy aún sin viaje).
        if (track.dayDate != today) {
            val moving = _uiState.value.assets.firstOrNull { it.id == id }?.status?.type == AssetStatusType.ONLINE
            if (moving) switchToTodayIfShowingPastDay(track)
            return
        }
        if (track.status != TodayTrackStatus.READY && track.status != TodayTrackStatus.EMPTY) return
        when (val result = assetDetailRepository.getTodayRoute(id)) {
            is ApiResult.Success -> {
                val mapData = withContext(Dispatchers.Default) { result.data.toRouteMapData() }
                lastRefreshFailed = false
                updateTrack { if (it.assetId == id) it.withRefreshedRoute(result.data, mapData) else it }
            }
            is ApiResult.Error -> {
                if (!lastRefreshFailed) {
                    lastRefreshFailed = true
                    _todayRefreshFailed.tryEmit(Unit)
                }
            }
        }
    }

    // --- Cola del día ---

    /** Se llama en cada sondeo: puntos en vivo y vigilancia de movimiento de la unidad de la cola del día. */
    private fun onAssetsUpdatedForDayTrail(assets: List<Asset>) {
        val trail = _uiState.value.dayTrail
        if (trail == null) {
            lastDayTrailId = null
            lastDayTrailMoving = null
            return
        }
        val asset = assets.firstOrNull { it.id == trail.assetId } ?: return
        val moving = asset.status.type == AssetStatusType.ONLINE
        if (lastDayTrailId != trail.assetId) {
            lastDayTrailId = trail.assetId
            lastDayTrailMoving = moving
        } else if (lastDayTrailMoving != moving) {
            // Empezó o dejó de moverse: resincroniza ya (la ruta de hoy puede haber pasado de vacía a tener viaje).
            lastDayTrailMoving = moving
            dayTrailRefreshNow.trySend(Unit)
        }
        if (trail.dayDate != LocalDate.now()) return
        val position = asset.position ?: return
        val speedKph = speedToKph(asset.speedKph, asset.speedUnit)
        updateDayTrail(trail.assetId) {
            it.withLivePoint(position, asset.lastSeenAt ?: Instant.now(), speedKph, asset.icon.courseDegrees)
        }
    }

    /**
     * Cola del día de [id]: carga inicial (o inmediata al reanudar) y, mientras corra el bucle, una
     * resincronización completa cada DAY_TRAIL_REFRESH_INTERVAL_MS solo si la unidad se mueve (o a pedido,
     * o si la carga falló). [active] = app en primer plano con la pestaña Mapa visible; sin ella se pausa
     * conservando lo cargado. Sin unidad ([id] null) limpia el estado.
     */
    private suspend fun runDayTrail(id: Int?, active: Boolean) {
        if (id == null) {
            lastDayTrailId = null
            _uiState.update { if (it.dayTrail == null) it else it.copy(dayTrail = null) }
            return
        }
        if (!active) return
        dayTrailRefreshNow.tryReceive() // descarta avisos acumulados mientras estaba en pausa
        startOrResumeDayTrail(id)
        while (true) {
            val forced = withTimeoutOrNull(DAY_TRAIL_REFRESH_INTERVAL_MS) { dayTrailRefreshNow.receive(); true } ?: false
            val trail = _uiState.value.dayTrail
            if (trail == null || trail.assetId != id || trail.isStaleDay(LocalDate.now())) {
                startOrResumeDayTrail(id)
                continue
            }
            val moving = _uiState.value.assets.firstOrNull { it.id == id }?.status?.type == AssetStatusType.ONLINE
            if (forced || moving || trail.status != DayTrailStatus.READY && trail.status != DayTrailStatus.EMPTY) {
                fetchDayTrail(id)
            }
        }
    }

    private suspend fun startOrResumeDayTrail(id: Int) {
        val existing = _uiState.value.dayTrail
        if (existing == null || existing.assetId != id || existing.isStaleDay(LocalDate.now())) {
            _uiState.update { it.copy(dayTrail = DayTrail(assetId = id)) }
        }
        fetchDayTrail(id)
    }

    /** history de hoy (00:00 a ahora, compartido con las estadísticas de la hoja) y mapeo a línea + flechas fuera del hilo principal. */
    private suspend fun fetchDayTrail(id: Int) {
        when (val result = sharedTodayRoute.get(id)) {
            is ApiResult.Success -> {
                val route = result.data
                // Sin viaje hoy: no hay nada que mapear, la cola de siempre se queda.
                val mapData = if (route.hasDrive()) {
                    withContext(Dispatchers.Default) { route.toRouteMapData() }
                } else {
                    RouteMapData(emptyList(), emptyList())
                }
                updateDayTrail(id) { it.withRefreshedRoute(route, mapData) }
            }
            is ApiResult.Error -> updateDayTrail(id) { it.withFailure() }
        }
    }

    // Descarta el resultado si llegó tarde: ya es otra unidad (o ninguna).
    private fun updateDayTrail(assetId: Int, transform: (DayTrail) -> DayTrail) {
        _uiState.update { state ->
            val trail = state.dayTrail
            if (trail == null || trail.assetId != assetId) state else state.copy(dayTrail = transform(trail))
        }
    }

    fun onExitTodayTrack() {
        if (_uiState.value.todayTrack == null) return
        liveLoopAssetId = null
        lastRefreshFailed = false
        trackJob?.cancel()
        switchToTodayJob?.cancel()
        _uiState.update { it.copy(todayTrack = null, fleetFitRequestId = it.fleetFitRequestId + 1) }
    }

    /**
     * Pasa de un dÃ­a pasado a hoy en cuanto hoy tiene algÃºn tramo "drive". Si hoy aÃºn no lo tiene
     * (el servidor tarda en armar el viaje) o la peticiÃ³n falla, se queda en el dÃ­a mostrado: nunca
     * cambia a un hoy vacÃ­o. Una sola comprobaciÃ³n a la vez.
     */
    private fun switchToTodayIfShowingPastDay(track: TodayTrackState) {
        if (track.status != TodayTrackStatus.READY || track.dayDate == LocalDate.now()) return
        if (switchToTodayJob?.isActive == true) return
        val id = track.assetId
        switchToTodayJob = viewModelScope.launch {
            val result = assetDetailRepository.getTodayRoute(id) as? ApiResult.Success ?: return@launch
            val route = result.data
            if (!route.hasDrive()) return@launch
            val mapData = withContext(Dispatchers.Default) { route.toRouteMapData() }
            updateTrack { current ->
                if (current.assetId != id) current else current.switchedToToday(route, mapData, LocalDate.now()) ?: current
            }
        }
    }

    /**
     * Carga la "Ãšltima ruta": hoy y, si hoy no tiene ningÃºn viaje, hacia atrÃ¡s dÃ­a por dÃ­a hasta 7
     * dÃ­as en total (ver findLastRoute). La hora del Ãºltimo reporte de la unidad permite saltar
     * directo al dÃ­a en que dejÃ³ de reportar.
     */
    private fun loadLastRoute(id: Int) {
        trackJob?.cancel()
        switchToTodayJob?.cancel()
        trackJob = viewModelScope.launch {
            val today = LocalDate.now()
            val lastSeenDay = _uiState.value.assets.firstOrNull { it.id == id }?.lastSeenAt
                ?.atZone(ZoneId.systemDefault())?.toLocalDate()
            val result = findLastRoute(today, lastSeenDay) { day -> assetDetailRepository.getDayRoute(id, day) }
            when (result) {
                is LastRouteResult.Found -> {
                    // Mapeo fuera del hilo principal: un dÃ­a largo trae miles de posiciones.
                    val mapData = withContext(Dispatchers.Default) { result.route.toRouteMapData() }
                    _uiState.update { state ->
                        val track = state.todayTrack ?: return@update state
                        // LlegÃ³ tarde: el usuario ya cambiÃ³ de unidad o saliÃ³ del modo.
                        if (track.assetId != id) return@update state
                        state.copy(
                            todayTrack = track.copy(
                                status = TodayTrackStatus.READY,
                                route = result.route,
                                mapData = mapData,
                                selectedLegIndex = null,
                                addresses = emptyMap(),
                                provisional = emptyList(),
                                infoCard = null,
                                dayDate = result.day,
                                dayComplete = result.day.isBefore(today),
                                frameRequestId = track.frameRequestId + 1
                            )
                        )
                    }
                }
                LastRouteResult.NoRoute -> _uiState.update { state ->
                    val track = state.todayTrack ?: return@update state
                    if (track.assetId != id) return@update state
                    // dayDate = hoy: el modo sigue vigilando hoy por si la unidad empieza a moverse.
                    state.copy(
                        todayTrack = track.copy(
                            status = TodayTrackStatus.EMPTY,
                            route = null,
                            mapData = null,
                            selectedLegIndex = null,
                            addresses = emptyMap(),
                            provisional = emptyList(),
                            infoCard = null,
                            dayDate = today,
                            dayComplete = false,
                            frameRequestId = track.frameRequestId + 1
                        )
                    )
                }
                is LastRouteResult.Failed -> _uiState.update { state ->
                    val track = state.todayTrack ?: return@update state
                    if (track.assetId != id) return@update state
                    state.copy(todayTrack = track.copy(status = TodayTrackStatus.ERROR, frameRequestId = track.frameRequestId + 1))
                }
            }
        }
    }

    private fun loadSelectedAssetStats(id: Int) {
        statsJob?.cancel()
        statsJob = viewModelScope.launch {
            // Las mismas estadísticas que devolvía getTodayStats (HistoryRoute.periodStats), de la misma
            // respuesta de history que usa la cola del día: una sola petición para las dos.
            when (val result = sharedTodayRoute.get(id)) {
                is ApiResult.Success -> _uiState.update { state ->
                    // Puede llegar tarde, después de que el usuario ya tocó otro marcador o
                    // cerró la hoja -- no pisar un estado que ya no corresponde a esta unidad.
                    if (state.selectedAssetId == id) {
                        state.copy(isSelectedAssetStatsLoading = false, selectedAssetStats = result.data.periodStats)
                    } else {
                        state
                    }
                }
                // Sin error explícito: los stats se quedan en "-" (ver AssetBottomSheet), nunca
                // un bloqueo -- mismo criterio que AssetDetailViewModel.loadTodayStats.
                is ApiResult.Error -> _uiState.update { state ->
                    if (state.selectedAssetId == id) state.copy(isSelectedAssetStatsLoading = false) else state
                }
            }
        }
    }

    private fun loadSelectedAssetAddress(id: Int) {
        addressJob?.cancel()
        val position = _uiState.value.assets.firstOrNull { it.id == id }?.position
        if (position == null) {
            _uiState.update { it.copy(isSelectedAssetAddressLoading = false) }
            return
        }
        if (addressCache.containsKey(position)) {
            val cached = addressCache.getValue(position)
            _uiState.update { state ->
                if (state.selectedAssetId == id) {
                    state.copy(isSelectedAssetAddressLoading = false, selectedAssetAddress = cached)
                } else {
                    state
                }
            }
            return
        }
        addressJob = viewModelScope.launch {
            val resolved = when (val result = assetDetailRepository.getAddress(position.lat, position.lng)) {
                is ApiResult.Success -> result.data
                is ApiResult.Error -> null
            }
            addressCache[position] = resolved
            _uiState.update { state ->
                if (state.selectedAssetId == id) {
                    state.copy(isSelectedAssetAddressLoading = false, selectedAssetAddress = resolved)
                } else {
                    state
                }
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true) }
            assetRepository.refresh()
            _uiState.update { it.copy(isRefreshing = false) }
        }
    }

    private val _refreshFailed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** El botón Actualizar falló (sin red, servidor): MapScreen lo muestra en un snackbar. */
    val refreshFailed: SharedFlow<Unit> = _refreshFailed.asSharedFlow()

    /**
     * Botón Actualizar de la barra de atajos: pide ya las posiciones de la flota (devices/map) sin
     * esperar al sondeo de 7 s. Un toque con otro refresco en curso se ignora (canStartRefresh); el
     * indicador queda visible al menos MIN_REFRESH_SPINNER_MS. Si la Última ruta está activa también
     * se resincroniza (o se reintenta, si estaba en error) -- solo si el refresco de la flota salió
     * bien; la cola del día se sumará a esto en su etapa.
     */
    fun onRefreshRequested() {
        if (!_uiState.value.canStartRefresh()) return
        viewModelScope.launch {
            val startedAt = SystemClock.elapsedRealtime()
            _uiState.update { it.copy(isRefreshing = true) }
            val result = assetRepository.refresh()
            if (result is ApiResult.Error) {
                _refreshFailed.tryEmit(Unit)
            } else {
                val track = _uiState.value.todayTrack
                when {
                    track == null -> Unit
                    track.status == TodayTrackStatus.ERROR -> onTodayTrackRetry()
                    else -> refreshNow.trySend(Unit)
                }
                // La cola del día (unidad resaltada) también se resincroniza ya.
                if (_uiState.value.dayTrail != null) dayTrailRefreshNow.trySend(Unit)
            }
            delay(refreshSpinnerRemainingMs(startedAt, SystemClock.elapsedRealtime()))
            _uiState.update { it.copy(isRefreshing = false) }
        }
    }

    // --- Creación de geocercas ---

    fun onStartGeofenceCreation() {
        if (_uiState.value.todayTrack != null) onExitTodayTrack()
        onBottomSheetDismissed()
        _uiState.update { it.copy(geofenceCreation = GeofenceCreationState()) }
    }

    fun onCancelGeofenceCreation() {
        _uiState.update { it.copy(geofenceCreation = null) }
    }

    fun onGeofenceTypeSelected(type: GeofenceDrawType) {
        _uiState.update { it.copy(geofenceCreation = it.geofenceCreation?.copy(type = type)) }
    }

    /** Ignorado si el formulario ya está abierto (creation.showForm) -- la forma queda fija en
     * cuanto el usuario pasa al formulario, un toque detrás del sheet no debe seguir editándola. */
    fun onGeofenceMapTapped(point: GeoPoint) {
        _uiState.update { state ->
            val creation = state.geofenceCreation ?: return@update state
            if (creation.showForm) return@update state
            val updated = when (creation.type) {
                GeofenceDrawType.POLYGON -> creation.copy(polygonVertices = creation.polygonVertices + point)
                // Siempre reemplaza (no solo si era null): permite recorregir el centro con otro
                // toque antes de confirmar la forma.
                GeofenceDrawType.CIRCLE -> creation.copy(circleCenter = point)
                null -> creation
            }
            state.copy(geofenceCreation = updated)
        }
    }

    fun onUndoLastGeofenceVertex() {
        _uiState.update { state ->
            val creation = state.geofenceCreation ?: return@update state
            state.copy(geofenceCreation = creation.copy(polygonVertices = creation.polygonVertices.dropLast(1)))
        }
    }

    fun onClearGeofenceDraft() {
        _uiState.update { state ->
            val creation = state.geofenceCreation ?: return@update state
            state.copy(geofenceCreation = creation.copy(polygonVertices = emptyList()))
        }
    }

    fun onGeofenceCircleRadiusChanged(meters: Double) {
        _uiState.update { it.copy(geofenceCreation = it.geofenceCreation?.copy(circleRadiusMeters = meters)) }
    }

    fun onConfirmGeofenceShape() {
        _uiState.update { state ->
            val creation = state.geofenceCreation ?: return@update state
            if (!creation.canConfirmShape) return@update state
            state.copy(geofenceCreation = creation.copy(showForm = true))
        }
    }

    /** Vuelve al modo dibujo con la forma intacta -- no descarta nada. Para eso está
     * onCancelGeofenceCreation, en el toolbar de dibujo. */
    fun onGeofenceFormDismissed() {
        _uiState.update { it.copy(geofenceCreation = it.geofenceCreation?.copy(showForm = false)) }
    }

    fun onGeofenceNameChanged(name: String) {
        _uiState.update { it.copy(geofenceCreation = it.geofenceCreation?.copy(name = name)) }
    }

    fun onGeofenceColorSelected(colorHex: String) {
        _uiState.update { it.copy(geofenceCreation = it.geofenceCreation?.copy(colorHex = colorHex)) }
    }

    fun onGeofenceSpeedLimitInputChanged(input: String) {
        if (input.isNotEmpty() && !input.all(Char::isDigit)) return
        _uiState.update { it.copy(geofenceCreation = it.geofenceCreation?.copy(speedLimitInput = input)) }
    }

    private fun GeofenceCreationState.toShapeOrNull(): GeofenceShape? = when (type) {
        GeofenceDrawType.POLYGON ->
            if (polygonVertices.size >= 3) GeofenceShape.Polygon(polygonVertices) else null
        GeofenceDrawType.CIRCLE -> circleCenter?.let { center ->
            if (circleRadiusMeters > 0) GeofenceShape.Circle(center, circleRadiusMeters) else null
        }
        null -> null
    }

    fun onSaveGeofence() {
        val creation = _uiState.value.geofenceCreation ?: return
        val shape = creation.toShapeOrNull() ?: return
        if (creation.name.isBlank() || creation.isSaving) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(geofenceCreation = it.geofenceCreation?.copy(isSaving = true, fieldErrors = emptyMap(), hasGeneralError = false))
            }
            val request = GeofenceCreateRequest(
                name = creation.name,
                shape = shape,
                colorHex = creation.colorHex,
                speedLimit = creation.speedLimitInput.toIntOrNull()
            )
            when (val result = geofencesRepository.createGeofence(request)) {
                is ApiResult.Success -> {
                    _uiState.update { it.copy(geofences = it.geofences + result.data, geofenceCreation = null) }
                    // Se enciende sola tras crear una geocerca, aunque el usuario la haya apagado
                    // antes: si no, el usuario crea algo y no ve nada. Nunca se toca al ENTRAR en
                    // modo dibujo (ver onStartGeofenceCreation) -- solo tras un guardado exitoso,
                    // no hay que confundir "activar la capa" con "el usuario pidió verla".
                    userPreferences.setShowGeofences(true)
                    _geofenceCreateEvent.emit(GeofenceCreateEvent.Success)
                }
                is ApiResult.Error -> when (val error = result.error) {
                    is ApiError.ValidationError -> _uiState.update {
                        it.copy(geofenceCreation = it.geofenceCreation?.copy(isSaving = false, fieldErrors = error.fieldErrors))
                    }
                    else -> {
                        _uiState.update {
                            it.copy(geofenceCreation = it.geofenceCreation?.copy(isSaving = false, hasGeneralError = true))
                        }
                        _geofenceCreateEvent.emit(GeofenceCreateEvent.GeneralError)
                    }
                }
            }
        }
    }

    // --- Borrado de geocercas ---

    fun onStartGeofenceDeletion() {
        onBottomSheetDismissed()
        // Mismo fetch (una sola vez, guardado por geofencesRequested) que dispara el interruptor
        // de visibilidad -- si el usuario nunca lo encendió, MapUiState.geofences seguiría vacío
        // y la hoja mostraría "sin geocercas" aunque sí existan en el servidor.
        loadGeofencesIfNeeded()
        _uiState.update { it.copy(geofenceDeletion = GeofenceDeletionState()) }
    }

    fun onGeofenceDeletionDismissed() {
        _uiState.update { it.copy(geofenceDeletion = null) }
    }

    fun onGeofenceDeleteRequested(id: Int) {
        _uiState.update { it.copy(geofenceDeletion = it.geofenceDeletion?.copy(pendingDeleteId = id)) }
    }

    fun onGeofenceDeleteCancelled() {
        _uiState.update { it.copy(geofenceDeletion = it.geofenceDeletion?.copy(pendingDeleteId = null)) }
    }

    fun onGeofenceDeleteConfirmed() {
        val deletion = _uiState.value.geofenceDeletion ?: return
        val id = deletion.pendingDeleteId ?: return
        if (deletion.deletingId != null) return // ya hay un borrado en curso

        _uiState.update {
            it.copy(geofenceDeletion = it.geofenceDeletion?.copy(pendingDeleteId = null, deletingId = id))
        }
        viewModelScope.launch {
            when (val result = geofencesRepository.deleteGeofence(id)) {
                is ApiResult.Success -> {
                    _uiState.update { state ->
                        val remaining = state.geofences.filterNot { it.id == id }
                        state.copy(
                            geofences = remaining,
                            // Sin nada más que borrar, la hoja se cierra sola; si queda algo, se
                            // mantiene abierta para poder seguir borrando sin reabrir el menú.
                            geofenceDeletion = if (remaining.isEmpty()) null else state.geofenceDeletion?.copy(deletingId = null)
                        )
                    }
                    _geofenceDeleteEvent.emit(GeofenceDeleteEvent.Success)
                }
                is ApiResult.Error -> {
                    _uiState.update { it.copy(geofenceDeletion = it.geofenceDeletion?.copy(deletingId = null)) }
                    _geofenceDeleteEvent.emit(GeofenceDeleteEvent.Error)
                }
            }
        }
    }
}
