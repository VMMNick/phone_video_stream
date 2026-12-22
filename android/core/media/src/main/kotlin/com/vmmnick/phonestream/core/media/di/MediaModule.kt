package com.vmmnick.phonestream.core.media.di

import com.vmmnick.phonestream.core.domain.repository.StreamRepository
import com.vmmnick.phonestream.core.media.engine.CameraControls
import com.vmmnick.phonestream.core.media.engine.CameraPreviewController
import com.vmmnick.phonestream.core.media.engine.EngineStreamRepository
import com.vmmnick.phonestream.core.media.engine.StreamEngine
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
internal abstract class MediaModule {
    @Binds
    abstract fun bindStreamRepository(impl: EngineStreamRepository): StreamRepository

    @Binds
    abstract fun bindPreviewController(impl: StreamEngine): CameraPreviewController

    @Binds
    abstract fun bindCameraControls(impl: StreamEngine): CameraControls
}
