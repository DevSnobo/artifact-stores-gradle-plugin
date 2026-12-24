package net.snobo.artifactstores.publish

import kotlin.test.Test
import kotlin.test.assertEquals

class ArtifactStoreNamesTest {
    @Test
    fun `generates the Gradle publish task suffix`() {
        assertEquals(
            "PublicationToArtifactStoreOssRepository",
            ArtifactStoreNames.publishTaskSuffix("ArtifactStoreOss"),
        )
    }

    @Test
    fun `generates the environment field suffix`() {
        assertEquals("PUBLISH_USERNAME", ArtifactStoreNames.environmentSuffix("publishUsername"))
        assertEquals("ALLOW_INSECURE", ArtifactStoreNames.environmentSuffix("allowInsecure"))
    }
}
