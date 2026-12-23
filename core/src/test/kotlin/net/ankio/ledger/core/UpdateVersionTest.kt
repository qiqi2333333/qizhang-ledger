package net.ankio.ledger.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateVersionTest {
    @Test fun releaseTagsCompareByNumbersBuildAndStability() {
        assertEquals(0, UpdateVersion.compare("0.5.118-v1", "0.5.118-v1"))
        assertEquals(0, UpdateVersion.compare("0.5.118-v1", "v0.5.118-v1"))
        assertTrue(UpdateVersion.compare("v0.5.119-v1", "0.5.118-v1") > 0)
        assertTrue(UpdateVersion.compare("0.5.117-v1", "0.5.118-v1") < 0)
        assertTrue(UpdateVersion.compare("v0.5.118-v2", "0.5.118-v1") > 0)
        assertTrue(UpdateVersion.compare("0.5.118-v1", "0.5.118-beta") > 0)
        assertTrue(UpdateVersion.compare("0.5.118-beta", "0.5.118-v1") < 0)
        assertTrue(UpdateVersion.compare("v0.5.118-v1", "0.5.119-beta") < 0)
        assertTrue(UpdateVersion.compare("0.5.118", "0.5.118-v1") < 0)
    }

    @Test fun malformedOrUnknownLabelsNeverAnnounceAnUpdate() {
        assertEquals(0, UpdateVersion.compare("0.5.118-v1", "not-a-version"))
        assertEquals(0, UpdateVersion.compare("", "v0.5.119-v1"))
        assertEquals(0, UpdateVersion.compare("0.5.118-v1", ""))
        assertTrue(UpdateVersion.parse("99999999999999999999.1.1") == null)
    }
}
