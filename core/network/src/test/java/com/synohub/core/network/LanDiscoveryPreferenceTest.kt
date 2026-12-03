package com.synohub.core.network

import org.junit.Assert.*
import org.junit.Test

class LanDiscoveryPreferenceTest {
    @Test fun advertisedHttpAndSubnetScanPreferVerifiedHttpsOnTheSameHost() {
        val checks=mutableListOf<Int>()
        val discovered=preferredDsmEndpoint("nas.test",5000,false,"NAS"){host,port,secure->
            assertEquals("nas.test",host);assertTrue(secure);checks+=port;true
        }
        assertEquals(DiscoveredNas("nas.test",5001,true,"NAS"),discovered)
        assertEquals(listOf(5001),checks)
    }
    @Test fun keepWorkingHttpWhenSecureDsmIsMissingAndRespectCustomHttpsPort(){
        val ports=mutableListOf<Int>()
        val plain=preferredDsmEndpoint("nas.test",5440,false,"NAS"){_,port,secure->ports+=port;!secure}
        assertEquals(listOf(5001,5440),ports);assertEquals(DiscoveredNas("nas.test",5440,false,"NAS"),plain)
        assertEquals(7443,preferredDsmEndpoint("nas.test",7443,true,"NAS"){_,p,s->s && p==7443}!!.port)
        assertNull(preferredDsmEndpoint("nas.test",7443,true,"NAS"){_,_,_->false})
    }
    @Test fun onlyValidDsmResponsesCountRegardlessOfJsonSpacing() {
        assertTrue(verifiedDsmDiscoveryResponse("""{"success": true, "data": {"SYNO.API.Auth":{"path":"auth.cgi"}}}"""))
        assertFalse(verifiedDsmDiscoveryResponse("""{"success":true,"message":"SYNO.API.Auth"}"""))
        assertFalse(verifiedDsmDiscoveryResponse("<html>DSM Login</html>"))
    }
}
