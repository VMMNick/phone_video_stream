package com.vmmnick.phonestream.core.domain.repository

import com.vmmnick.phonestream.core.domain.model.StreamSettings
import kotlinx.coroutines.flow.Flow

interface SettingsRepository {
    val settings: Flow<StreamSettings>

    suspend fun update(transform: (StreamSettings) -> StreamSettings)
}
