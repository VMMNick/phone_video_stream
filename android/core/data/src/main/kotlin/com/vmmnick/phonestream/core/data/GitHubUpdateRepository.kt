package com.vmmnick.phonestream.core.data

import android.content.Context
import com.vmmnick.phonestream.core.domain.model.AppUpdate
import com.vmmnick.phonestream.core.domain.repository.UpdateRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

/** Asks GitHub for the project's latest release; nothing is sent about the phone or the user. */
@Singleton
internal class GitHubUpdateRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) : UpdateRepository {

    override val currentVersion: String
        get() = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
            .getOrNull().orEmpty()

    override suspend fun latestRelease(): AppUpdate? = withContext(Dispatchers.IO) {
        runCatching {
            val conn = URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 5_000
                conn.readTimeout = 5_000
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                if (conn.responseCode != HttpURLConnection.HTTP_OK) return@runCatching null
                parseRelease(conn.inputStream.bufferedReader().use { it.readText() })
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    companion object {
        private const val LATEST_RELEASE_API = "https://api.github.com/repos/VMMNick/phone_video_stream/releases/latest"
        const val RELEASES_PAGE = "https://github.com/VMMNick/phone_video_stream/releases/latest"

        private val TAG = Regex("\"tag_name\"\\s*:\\s*\"([^\"]+)\"")

        /** Reads the tag of a GitHub release JSON without a JSON library (only one field is needed). */
        internal fun parseRelease(json: String): AppUpdate? {
            val tag = TAG.find(json)?.groupValues?.get(1) ?: return null
            return AppUpdate(version = tag.removePrefix("v"), pageUrl = RELEASES_PAGE)
        }
    }
}
