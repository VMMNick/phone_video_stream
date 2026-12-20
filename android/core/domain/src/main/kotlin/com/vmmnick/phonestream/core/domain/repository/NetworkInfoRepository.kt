package com.vmmnick.phonestream.core.domain.repository

import com.vmmnick.phonestream.core.domain.model.NetworkEndpoint
import kotlinx.coroutines.flow.Flow

interface NetworkInfoRepository {
    /** Addresses OBS can use to reach the phone on [port]; updates when the network changes. */
    fun endpoints(port: Int): Flow<List<NetworkEndpoint>>
}
