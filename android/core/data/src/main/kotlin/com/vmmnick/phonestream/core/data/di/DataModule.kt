package com.vmmnick.phonestream.core.data.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import com.vmmnick.phonestream.core.data.AndroidDeviceStatusRepository
import com.vmmnick.phonestream.core.data.AndroidNetworkInfoRepository
import com.vmmnick.phonestream.core.data.GitHubUpdateRepository
import com.vmmnick.phonestream.core.data.DataStoreSettingsRepository
import com.vmmnick.phonestream.core.domain.repository.DeviceStatusRepository
import com.vmmnick.phonestream.core.domain.repository.NetworkInfoRepository
import com.vmmnick.phonestream.core.domain.repository.UpdateRepository
import com.vmmnick.phonestream.core.domain.repository.SettingsRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
internal abstract class DataModule {
    @Binds
    abstract fun bindSettingsRepository(impl: DataStoreSettingsRepository): SettingsRepository

    @Binds
    abstract fun bindNetworkInfoRepository(impl: AndroidNetworkInfoRepository): NetworkInfoRepository

    @Binds
    abstract fun bindDeviceStatusRepository(impl: AndroidDeviceStatusRepository): DeviceStatusRepository

    @Binds
    abstract fun bindUpdateRepository(impl: GitHubUpdateRepository): UpdateRepository

    companion object {
        @Provides
        @Singleton
        fun provideDataStore(@ApplicationContext context: Context): DataStore<Preferences> =
            PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("stream_settings") }
    }
}
