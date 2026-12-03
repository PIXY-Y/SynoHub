package com.synohub.core.dsm

import org.junit.Assert.*
import org.junit.Test

class LoginCertificateTest {
    private val draft=ServerProfile(lanHost="nas.example",lanPort=7443,useHttps=true,username="test")
    private val learned=draft.copy(pinnedCertSha256="fixture-pin")
    @Test fun preservePinLearnedDuringThisFirstLoginOnly() {
        assertEquals(learned,draft.withVerifiedLoginPin(learned,"https://nas.example:7443"))
        assertEquals(learned,draft.withVerifiedLoginPin(draft,"https://nas.example:7443","fixture-pin"))
        assertEquals(draft,draft.withVerifiedLoginPin(draft,"http://nas.example:7443","fixture-pin"))
        assertEquals(draft,draft.withVerifiedLoginPin(draft,"https://foreign.example:7443","fixture-pin"))
        assertEquals(learned,draft.withVerifiedLoginPin(learned,"https://nas.example:7443","other-tls-pin"))
        for(other in listOf(learned.copy(lanHost="other.example"),learned.copy(lanPort=5001),
            learned.copy(username="other"),learned.copy(useHttps=false),learned.copy(trustSelfSigned=false))) {
            assertEquals(draft,draft.withVerifiedLoginPin(other,"https://nas.example:7443"))
        }
        for(origin in listOf("http://nas.example:7443","https://other.example:7443","https://nas.example:5443")) {
            assertEquals(draft,draft.withVerifiedLoginPin(learned,origin))
        }
        val pinned=draft.copy(pinnedCertSha256="existing-pin")
        assertEquals(pinned,pinned.withVerifiedLoginPin(learned,"https://nas.example:7443"))
    }
}
