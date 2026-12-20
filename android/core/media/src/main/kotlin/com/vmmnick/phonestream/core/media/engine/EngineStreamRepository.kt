package com.vmmnick.phonestream.core.media.engine

import android.content.Context
import androidx.core.content.ContextCompat
import com.vmmnick.phonestream.core.domain.model.StreamSettings
import com.vmmnick.phonestream.core.domain.model.StreamStatus
import com.vmmnick.phonestream.core.domain.repository.StreamRepository
import com.vmmnick.phonestream.core.media.service.StreamingService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
internal class EngineStreamRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val engine: StreamEngine,
) : StreamRepository {

    override val status: StateFlow<StreamStatus> = engine.status

    override fun start(settings: StreamSettings) {
        engine.start(settings)
        ContextCompat.startForegroundService(context, StreamingService.intent(context))
    }

    override fun stop() = engine.stop()

    override fun applySettings(settings: StreamSettings) = engine.applySettings(settings)
}
