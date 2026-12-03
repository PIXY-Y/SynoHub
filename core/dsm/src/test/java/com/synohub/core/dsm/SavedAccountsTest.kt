package com.synohub.core.dsm

import com.synohub.core.network.EasyTierConfig
import org.junit.Assert.*
import org.junit.Test

class SavedAccountsTest {
    private fun user(name: String, host: String="nas.test") = ServerProfile(lanHost=host,username=name,password="fixture")
    @Test fun sameNasAllowsDifferentUsersAndKeepsTheirCredentialsSeparate() {
        val a=user("owner"); val b=user("reader"); val other=user("owner","second.test")
        val saved=emptyList<ServerProfile>().rememberLogin(a).rememberLogin(b).rememberLogin(other)
        assertEquals(3,saved.size); assertNotEquals(a.loginKey(),b.loginKey())
        val rotated=a.copy(password="new local fixture",deviceId="updated",easyTier=EasyTierConfig(networkName="managed"))
        val updated=saved.rememberLogin(rotated)
        assertEquals(3,updated.size);assertEquals(rotated,updated.first());assertTrue(updated.containsAll(listOf(b,other)))
        assertEquals(listOf(other,b),updated.filterNot{it.loginKey()==a.loginKey()})
    }
    @Test fun portsAndTunnelOnlyNasesRemainDistinctAndEmptyPasswordsAreNotRemembered() {
        val a=user("user")
        assertNotEquals(a.loginKey(),a.copy(lanPort=5001).loginKey())
        val via=a.copy(lanHost="",easyTier=EasyTierConfig(networkName="one",nasVirtualIp="100.64.0.1"))
        assertNotEquals(via.loginKey(),via.copy(easyTier=via.easyTier.copy(networkName="two")).loginKey())
        assertEquals(listOf(a),listOf(a).rememberLogin(a.copy(password="")))
    }
}
