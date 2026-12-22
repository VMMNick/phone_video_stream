package com.vmmnick.phonestream.core.domain.usecase

import com.vmmnick.phonestream.core.domain.model.AppUpdate
import com.vmmnick.phonestream.core.domain.model.BitrateLevel
import com.vmmnick.phonestream.core.domain.model.DeviceStatus
import com.vmmnick.phonestream.core.domain.model.CameraFacing
import com.vmmnick.phonestream.core.domain.model.NetworkEndpoint
import com.vmmnick.phonestream.core.domain.model.FrameRate
import com.vmmnick.phonestream.core.domain.model.Resolution
import com.vmmnick.phonestream.core.domain.model.StreamSettings
import com.vmmnick.phonestream.core.domain.model.StreamStatus
import com.vmmnick.phonestream.core.domain.repository.DeviceStatusRepository
import com.vmmnick.phonestream.core.domain.repository.NetworkInfoRepository
import com.vmmnick.phonestream.core.domain.repository.UpdateRepository
import com.vmmnick.phonestream.core.domain.repository.SettingsRepository
import com.vmmnick.phonestream.core.domain.repository.StreamRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import javax.inject.Inject

class ObserveStreamStatusUseCase @Inject constructor(
    private val streamRepository: StreamRepository,
) {
    operator fun invoke(): StateFlow<StreamStatus> = streamRepository.status
}

class ObserveSettingsUseCase @Inject constructor(
    private val settingsRepository: SettingsRepository,
) {
    operator fun invoke(): Flow<StreamSettings> = settingsRepository.settings
}

class StartStreamUseCase @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val streamRepository: StreamRepository,
) {
    suspend operator fun invoke() {
        streamRepository.start(settingsRepository.settings.first())
    }
}

class StopStreamUseCase @Inject constructor(
    private val streamRepository: StreamRepository,
) {
    operator fun invoke() = streamRepository.stop()
}

/** A single settings change coming from the UI. */
sealed interface SettingsChange {
    data class SetResolution(val value: Resolution) : SettingsChange
    data class SetFrameRate(val value: FrameRate) : SettingsChange
    data class SetBitrateLevel(val value: BitrateLevel) : SettingsChange
    data object ToggleCamera : SettingsChange
    data object ToggleAudio : SettingsChange
    /** Turns PIN protection on (making a PIN if there is none yet) or off. */
    data object TogglePin : SettingsChange
    /** Replaces the PIN with a new random one; connected viewers must enter it again. */
    data object NewPin : SettingsChange
}

/** Persists a settings change. The pipeline picks it up through [SyncPipelineWithSettingsUseCase]. */
class UpdateSettingsUseCase @Inject constructor(
    private val settingsRepository: SettingsRepository,
) {
    suspend operator fun invoke(change: SettingsChange) {
        settingsRepository.update { it.apply(change) }
    }
}

/** Keeps the camera pipeline in step with the saved settings for as long as the caller collects. */
class SyncPipelineWithSettingsUseCase @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val streamRepository: StreamRepository,
) {
    suspend operator fun invoke() {
        settingsRepository.settings.collect { streamRepository.applySettings(it) }
    }
}

/** Addresses to type into OBS, following the configured port and network changes. */
class ObserveEndpointsUseCase @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val networkInfoRepository: NetworkInfoRepository,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    operator fun invoke(): Flow<List<NetworkEndpoint>> = settingsRepository.settings
        .map { it.port }
        .distinctUntilChanged()
        .flatMapLatest { networkInfoRepository.endpoints(it) }
}

internal fun StreamSettings.apply(change: SettingsChange): StreamSettings = when (change) {
    is SettingsChange.SetResolution -> copy(resolution = change.value)
    is SettingsChange.SetFrameRate -> copy(frameRate = change.value)
    is SettingsChange.SetBitrateLevel -> copy(bitrateLevel = change.value)
    SettingsChange.ToggleCamera -> copy(
        cameraFacing = if (cameraFacing == CameraFacing.BACK) CameraFacing.FRONT else CameraFacing.BACK,
    )
    SettingsChange.ToggleAudio -> copy(audioEnabled = !audioEnabled)
    SettingsChange.TogglePin -> copy(
        pinEnabled = !pinEnabled,
        pin = if (StreamSettings.isValidPin(pin)) pin else StreamSettings.newPin(),
    )
    SettingsChange.NewPin -> copy(pin = generateSequence { StreamSettings.newPin() }.first { it != pin })
}

class ObserveDeviceStatusUseCase @Inject constructor(
    private val deviceStatusRepository: DeviceStatusRepository,
) {
    operator fun invoke(): Flow<DeviceStatus> = deviceStatusRepository.status
}

/** Returns the newer release if GitHub has one, otherwise null. */
class CheckForUpdateUseCase @Inject constructor(
    private val updateRepository: UpdateRepository,
) {
    suspend operator fun invoke(): AppUpdate? {
        val latest = updateRepository.latestRelease() ?: return null
        return latest.takeIf { isNewerVersion(it.version, updateRepository.currentVersion) }
    }
}

/** Compares dotted versions like "0.10.1" > "0.9.3"; a leading "v" and suffixes like "-beta" are ignored. */
fun isNewerVersion(candidate: String, current: String): Boolean {
    fun parts(v: String) = v.trim().removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
    val a = parts(candidate)
    val b = parts(current)
    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrElse(i) { 0 }
        val y = b.getOrElse(i) { 0 }
        if (x != y) return x > y
    }
    return false
}
