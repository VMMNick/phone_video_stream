package com.vmmnick.phonestream.feature.stream

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vmmnick.phonestream.core.domain.model.AppUpdate
import com.vmmnick.phonestream.core.domain.usecase.CheckForUpdateUseCase
import com.vmmnick.phonestream.core.domain.usecase.ObserveDeviceStatusUseCase
import com.vmmnick.phonestream.core.domain.usecase.ObserveEndpointsUseCase
import com.vmmnick.phonestream.core.domain.usecase.ObserveSettingsUseCase
import com.vmmnick.phonestream.core.domain.usecase.ObserveStreamStatusUseCase
import com.vmmnick.phonestream.core.domain.usecase.StartStreamUseCase
import com.vmmnick.phonestream.core.domain.usecase.StopStreamUseCase
import com.vmmnick.phonestream.core.domain.usecase.SyncPipelineWithSettingsUseCase
import com.vmmnick.phonestream.core.domain.usecase.UpdateSettingsUseCase
import com.vmmnick.phonestream.core.media.engine.CameraControls
import com.vmmnick.phonestream.core.media.engine.CameraPreviewController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class StreamViewModel @Inject constructor(
    observeStatus: ObserveStreamStatusUseCase,
    observeSettings: ObserveSettingsUseCase,
    observeEndpoints: ObserveEndpointsUseCase,
    observeDeviceStatus: ObserveDeviceStatusUseCase,
    checkForUpdate: CheckForUpdateUseCase,
    syncPipelineWithSettings: SyncPipelineWithSettingsUseCase,
    private val startStream: StartStreamUseCase,
    private val stopStream: StopStreamUseCase,
    private val updateSettings: UpdateSettingsUseCase,
    val previewController: CameraPreviewController,
    val cameraControls: CameraControls,
) : ViewModel() {

    private val update = MutableStateFlow<AppUpdate?>(null)

    val uiState: StateFlow<StreamUiState> = combine(
        observeStatus(),
        observeSettings(),
        observeEndpoints(),
        observeDeviceStatus(),
        update,
    ) { status, settings, endpoints, device, update ->
        StreamUiState(status, settings, endpoints, device, update)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StreamUiState())

    init {
        viewModelScope.launch { syncPipelineWithSettings() }
        viewModelScope.launch { update.value = checkForUpdate() } // once per app start
    }

    fun onAction(action: StreamAction) {
        when (action) {
            StreamAction.Start -> viewModelScope.launch { startStream() }
            StreamAction.Stop -> stopStream()
            is StreamAction.ChangeSettings -> viewModelScope.launch { updateSettings(action.change) }
        }
    }
}
