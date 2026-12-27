package com.vibe.stashdrop.core.shizuku

import com.vibe.stashdrop.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Test

/** Shizuku must act on this variant rather than an independently installed stable app. */
class InstallIdentityTest {
    @Test fun shellPackageMatchesInstalledVariant() {
        assertEquals(BuildConfig.APPLICATION_ID, ShellUserService.OWN_PACKAGE)
    }

    @Test fun assistantComponentKeepsTheRealActivityClassWithAnyApplicationId() {
        assertEquals(
            "${BuildConfig.APPLICATION_ID}/com.vibe.stashdrop.features.circletosearch.AssistActivity",
            ShellUserService.ASSIST_ACTIVITY,
        )
    }
}
