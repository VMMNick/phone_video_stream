package com.vmmnick.phonestream.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GitHubUpdateRepositoryTest {
    @Test
    fun `reads the tag of the latest release`() {
        val json = """{"url":"x","tag_name": "v0.4.0","name":"PhoneStream 0.4.0","draft":false}"""
        assertEquals("0.4.0", GitHubUpdateRepository.parseRelease(json)?.version)
        assertNull(GitHubUpdateRepository.parseRelease("""{"message":"Not Found"}"""))
    }
}
