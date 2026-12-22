package com.vmmnick.phonestream.core.domain.repository

import com.vmmnick.phonestream.core.domain.model.AppUpdate
import com.vmmnick.phonestream.core.domain.model.DeviceStatus
import kotlinx.coroutines.flow.Flow

interface DeviceStatusRepository {
    /** Updates when battery, temperature or Wi-Fi signal change. */
    val status: Flow<DeviceStatus>
}

interface UpdateRepository {
    /** Version of the installed app, e.g. "0.4.0". */
    val currentVersion: String

    /** The latest published release, or null if it can't be checked now (offline, rate limit). */
    suspend fun latestRelease(): AppUpdate?
}
