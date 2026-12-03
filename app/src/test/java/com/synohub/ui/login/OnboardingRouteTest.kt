package com.synohub.ui.login

import com.synohub.core.dsm.ServerProfile
import com.synohub.core.network.EasyTierConfig
import com.synohub.core.network.RoutePreference.*
import org.junit.Assert.*
import org.junit.Test

class OnboardingRouteTest {
    @Test fun emptyNasKeepsLanUntilPaired() {
        val lan = ServerProfile(routePreference=LAN_ONLY)
        assertFalse(lan.hasEasyTierSettings())
        assertNull(lan.onboardingRoute(EASYTIER_ONLY))
        assertEquals(LAN_ONLY, lan.onboardingRoute(LAN_ONLY)?.routePreference)
        assertEquals(AUTO, lan.onboardingRoute(AUTO)?.routePreference)
    }

    @Test fun oldPrivateProfileWithNoKeyStaysOnWorkingLan() {
        val partial=ServerProfile(routePreference=LAN_ONLY, easyTier=EasyTierConfig(
            networkName="family", nasVirtualIp="10.77.0.1", enabled=true))
        assertTrue(partial.hasEasyTierSettings())
        assertNull(partial.onboardingRoute(EASYTIER_ONLY))
    }

    @Test fun manualSettingsArePreservedEvenWhileDisabledOrIncomplete() {
        val partial = ServerProfile(easyTier=EasyTierConfig(networkName="manual"))
        assertTrue(partial.hasEasyTierSettings())
        assertNull(partial.onboardingRoute(EASYTIER_ONLY))
        val complete = partial.copy(easyTier=partial.easyTier.copy(nasVirtualIp="10.1.1.1",networkSecret="fixture"))
        val active = checkNotNull(complete.onboardingRoute(EASYTIER_ONLY))
        assertEquals(complete.easyTier.copy(enabled=true), active.easyTier)
        assertEquals(EASYTIER_ONLY, active.routePreference)
        assertEquals(complete.easyTier, active.onboardingRoute(LAN_ONLY)?.easyTier)
    }
}
