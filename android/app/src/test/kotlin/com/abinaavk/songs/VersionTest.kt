package com.abinaavk.songs

import org.junit.Assert.assertTrue
import org.junit.Test

class VersionTest {
    @Test fun versionCodesAreSane() {
        assertTrue(BuildConfig.VERSION_CODE >= 1)
        assertTrue(BuildConfig.MIN_SUPPORTED_VERSION_CODE in 1..BuildConfig.VERSION_CODE)
    }
}
