package com.vmmnick.phonestream.core.domain.repository

import com.vmmnick.phonestream.core.domain.model.StreamSettings
import com.vmmnick.phonestream.core.domain.model.StreamStatus
import kotlinx.coroutines.flow.StateFlow

/** Controls the camera → encoder → network pipeline. */
interface StreamRepository {
    val status: StateFlow<StreamStatus>

    fun start(settings: StreamSettings)

    fun stop()

    /** Applies new settings; restarts the pipeline only if it is running. */
    fun applySettings(settings: StreamSettings)
}
