package com.vmmnick.phonestream.core.domain

import com.vmmnick.phonestream.core.domain.model.BitrateLevel
import com.vmmnick.phonestream.core.domain.model.CameraFacing
import com.vmmnick.phonestream.core.domain.model.FrameRate
import com.vmmnick.phonestream.core.domain.model.Resolution
import com.vmmnick.phonestream.core.domain.model.StreamSettings
import com.vmmnick.phonestream.core.domain.model.StreamStatus
import com.vmmnick.phonestream.core.domain.repository.SettingsRepository
import com.vmmnick.phonestream.core.domain.repository.StreamRepository
import com.vmmnick.phonestream.core.domain.usecase.SettingsChange
import com.vmmnick.phonestream.core.domain.usecase.SyncPipelineWithSettingsUseCase
import com.vmmnick.phonestream.core.domain.usecase.UpdateSettingsUseCase
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import com.vmmnick.phonestream.core.domain.usecase.isNewerVersion
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UpdateSettingsUseCaseTest {
    private val settingsRepo = object : SettingsRepository {
        override val settings = MutableStateFlow(StreamSettings())
        override suspend fun update(transform: (StreamSettings) -> StreamSettings) {
            settings.value = transform(settings.value)
        }
    }
    private val streamRepo = object : StreamRepository {
        val applied = mutableListOf<StreamSettings>()
        override val status: StateFlow<StreamStatus> = MutableStateFlow(StreamStatus.Idle)
        override fun start(settings: StreamSettings) = Unit
        override fun stop() = Unit
        override fun applySettings(settings: StreamSettings) {
            applied += settings
        }
    }
    private val useCase = UpdateSettingsUseCase(settingsRepo)

    @Test
    fun `toggle camera switches facing back and forth`() = runTest {
        useCase(SettingsChange.ToggleCamera)
        assertEquals(CameraFacing.FRONT, settingsRepo.settings.value.cameraFacing)
        useCase(SettingsChange.ToggleCamera)
        assertEquals(CameraFacing.BACK, settingsRepo.settings.value.cameraFacing)
    }

    @Test
    fun `audio is on by default and toggles off and on`() = runTest {
        assertEquals(true, settingsRepo.settings.value.audioEnabled)
        useCase(SettingsChange.ToggleAudio)
        assertEquals(false, settingsRepo.settings.value.audioEnabled)
        useCase(SettingsChange.ToggleAudio)
        assertEquals(true, settingsRepo.settings.value.audioEnabled)
    }

    @Test
    fun `sync use case pushes every saved settings change to the pipeline`() = runTest {
        val job = backgroundScope.launch { SyncPipelineWithSettingsUseCase(settingsRepo, streamRepo)() }
        runCurrent()
        useCase(SettingsChange.ToggleCamera)
        runCurrent()
        assertEquals(listOf(CameraFacing.BACK, CameraFacing.FRONT), streamRepo.applied.map { it.cameraFacing })
        job.cancel()
    }

    @Test
    fun `bitrate level scales the bitrate and is persisted`() = runTest {
        assertEquals(BitrateLevel.STANDARD, settingsRepo.settings.value.bitrateLevel)
        assertEquals(4_000_000, settingsRepo.settings.value.bitrateBps)
        useCase(SettingsChange.SetBitrateLevel(BitrateLevel.ECONOMY))
        assertEquals(BitrateLevel.ECONOMY, settingsRepo.settings.value.bitrateLevel)
        assertEquals(2_400_000, settingsRepo.settings.value.bitrateBps)
        useCase(SettingsChange.SetBitrateLevel(BitrateLevel.HIGH))
        useCase(SettingsChange.SetFrameRate(FrameRate.FPS_60))
        assertEquals(9_600_000, settingsRepo.settings.value.bitrateBps)
    }

    @Test
    fun `resolution change is persisted`() = runTest {
        useCase(SettingsChange.SetResolution(Resolution.FHD_1080))
        assertEquals(Resolution.FHD_1080, settingsRepo.settings.value.resolution)
        assertEquals(8_000_000, settingsRepo.settings.value.bitrateBps)
    }

    @Test
    fun `turning on PIN makes a 4-digit PIN that stays when toggled off and on`() = runTest {
        assertEquals(null, settingsRepo.settings.value.activePin)
        useCase(SettingsChange.TogglePin)
        val pin = settingsRepo.settings.value.activePin!!
        assertEquals(true, StreamSettings.isValidPin(pin))
        useCase(SettingsChange.TogglePin)
        assertEquals(null, settingsRepo.settings.value.activePin)
        useCase(SettingsChange.TogglePin)
        assertEquals(pin, settingsRepo.settings.value.activePin)
        useCase(SettingsChange.NewPin)
        assertNotEquals(pin, settingsRepo.settings.value.activePin)
    }

    @Test
    fun `version comparison`() {
        assertEquals(true, isNewerVersion("v0.4.0", "0.3.0"))
        assertEquals(true, isNewerVersion("0.10.0", "0.9.9"))
        assertEquals(false, isNewerVersion("v0.4.0", "0.4.0"))
        assertEquals(false, isNewerVersion("0.3.1", "0.4.0"))
        assertEquals(true, isNewerVersion("1.0", "0.9.9-beta"))
    }
}
