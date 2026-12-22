package com.vmmnick.phonestream.feature.stream

import com.vmmnick.phonestream.core.domain.model.AppUpdate
import com.vmmnick.phonestream.core.domain.model.DeviceStatus
import com.vmmnick.phonestream.core.domain.model.NetworkEndpoint
import com.vmmnick.phonestream.core.domain.model.StreamSettings
import com.vmmnick.phonestream.core.domain.model.StreamStatus

data class StreamUiState(
    val status: StreamStatus = StreamStatus.Idle,
    val settings: StreamSettings = StreamSettings(),
    val endpoints: List<NetworkEndpoint> = emptyList(),
    val device: DeviceStatus = DeviceStatus(),
    /** A newer release on GitHub, or null. */
    val update: AppUpdate? = null,
) {
    val isActive: Boolean get() = status is StreamStatus.Live || status == StreamStatus.Starting
}

sealed interface StreamAction {
    data object Start : StreamAction
    data object Stop : StreamAction
    data class ChangeSettings(val change: com.vmmnick.phonestream.core.domain.usecase.SettingsChange) : StreamAction
}
