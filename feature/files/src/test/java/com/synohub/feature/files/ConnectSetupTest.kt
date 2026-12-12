package com.synohub.feature.files

import com.synohub.core.dsm.ServerProfile
import com.synohub.core.network.EasyTierConfig
import org.junit.Assert.*
import org.junit.Test

class ConnectSetupTest {
    private val local=ServerProfile(lanHost="fixture.test",useHttps=true,lanPort=5443,username="fixture")
    private val exported="""dhcp = true
        |routes = ["10.180.20.1/32"]
        |nas_port = 5443
        |listeners = []
        |[[peer]]
        |uri = "tcp://bootstrap.invalid:11993"
        |[network_identity]
        |network_name = "fixture-net"
        |network_secret = "unit-test-only"
        |""".trimMargin()
    @Test fun authenticatedPairUpdatesOnlyTheBoundAccountsTunnel(){
        val paired=connectProfile(exported,local)
        assertEquals(local,paired.copy(easyTier=local.easyTier))
        assertTrue(paired.easyTier.isConfigured())
        assertEquals("10.180.20.1",paired.easyTier.nasVirtualIp);assertEquals(5443,paired.easyTier.nasPort)
        assertEquals("unit-test-only",paired.easyTier.networkSecret)
    }
    @Test fun manualOrPartialConfigRemainsUntouched(){
        assertTrue(runCatching{connectProfile(exported,local.copy(easyTier=EasyTierConfig(networkName="family")))}.isFailure)
        assertTrue(runCatching{connectProfile("invalid input",local)}.isFailure)
    }

    @Test fun oldNodeMigratesOnlyFromRunningUpgradedNasWithSameIdentity() {
        val old=listOf("tcp://public.easytier.top:11010")
        val oldV4=listOf("tcp://dreamlife.indevs.in:11010", "wss://easytier-us.slarker.me:11011")
        val defaults=com.synohub.core.network.CONNECT_BOOTSTRAP_PEERS
        val modern=exported.replace("uri = \"tcp://bootstrap.invalid:11993\"",defaults.joinToString("\n[[peer]]\n"){"uri = \"$it\""})
        val paired=connectProfile(exported,local)
        val mine=paired.copy(easyTier=paired.easyTier.copy(peers=old,ipv4="10.180.20.9"))
        val mineV4=mine.copy(easyTier=mine.easyTier.copy(peers=oldV4))
        val running=CloudPkgStatus("0.1.0-5","running")
        assertEquals(mine.copy(easyTier=mine.easyTier.copy(peers=defaults)),migratedConnectProfile(mine,running,modern))
        assertEquals(mineV4.copy(easyTier=mineV4.easyTier.copy(peers=defaults)),migratedConnectProfile(mineV4,running,modern))
        assertNull(migratedConnectProfile(mine,CloudPkgStatus("0.1.0-4","running"),modern))
        assertNull(migratedConnectProfile(mine,CloudPkgStatus("0.1.0-5","stopped"),modern))
        assertNull(migratedConnectProfile(mine,running,modern.replace("unit-test-only","different secret")))
        assertNull(migratedConnectProfile(mine,running,modern.replace("10.180.20.1","10.190.20.1")))
        assertNull(migratedConnectProfile(mine,running,exported))
        assertNull(migratedConnectProfile(mine.copy(easyTier=mine.easyTier.copy(peers=old+"tcp://my.seed:11010")),running,modern))
    }
}
