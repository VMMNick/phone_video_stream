package com.vmmnick.phonestream.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.vmmnick.phonestream.core.domain.model.CameraFacing
import com.vmmnick.phonestream.core.domain.model.FrameRate
import com.vmmnick.phonestream.core.domain.model.Resolution
import com.vmmnick.phonestream.core.domain.model.StreamSettings
import com.vmmnick.phonestream.core.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
internal class DataStoreSettingsRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) : SettingsRepository {

    override val settings: Flow<StreamSettings> = dataStore.data
        .map { it.toSettings() }
        .distinctUntilChanged()

    override suspend fun update(transform: (StreamSettings) -> StreamSettings) {
        dataStore.edit { prefs ->
            val next = transform(prefs.toSettings())
            prefs[Keys.RESOLUTION] = next.resolution.name
            prefs[Keys.FRAME_RATE] = next.frameRate.name
            prefs[Keys.CAMERA] = next.cameraFacing.name
            prefs[Keys.PORT] = next.port
            prefs[Keys.AUDIO] = next.audioEnabled
            prefs[Keys.BITRATE] = next.bitrateLevel.name
            prefs[Keys.PIN_ENABLED] = next.pinEnabled
            prefs[Keys.PIN] = next.pin
        }
    }

    private fun Preferences.toSettings(): StreamSettings {
        val defaults = StreamSettings()
        return StreamSettings(
            resolution = enumOr(this[Keys.RESOLUTION], defaults.resolution),
            frameRate = enumOr(this[Keys.FRAME_RATE], defaults.frameRate),
            cameraFacing = enumOr(this[Keys.CAMERA], defaults.cameraFacing),
            port = this[Keys.PORT] ?: defaults.port,
            audioEnabled = this[Keys.AUDIO] ?: defaults.audioEnabled,
            bitrateLevel = enumOr(this[Keys.BITRATE], defaults.bitrateLevel),
            pinEnabled = this[Keys.PIN_ENABLED] ?: defaults.pinEnabled,
            pin = this[Keys.PIN] ?: defaults.pin,
        )
    }

    private inline fun <reified T : Enum<T>> enumOr(name: String?, default: T): T =
        enumValues<T>().firstOrNull { it.name == name } ?: default

    private object Keys {
        val RESOLUTION = stringPreferencesKey("resolution")
        val FRAME_RATE = stringPreferencesKey("frame_rate")
        val CAMERA = stringPreferencesKey("camera")
        val PORT = intPreferencesKey("port")
        val AUDIO = booleanPreferencesKey("audio")
        val BITRATE = stringPreferencesKey("bitrate_level")
        val PIN_ENABLED = booleanPreferencesKey("pin_enabled")
        val PIN = stringPreferencesKey("pin")
    }
}
