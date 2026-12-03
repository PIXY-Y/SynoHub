package com.synohub.feature.files

import com.synohub.core.dsm.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class QuarkBindingTest {
    private val t=QuarkTicket("075f20b3-53a2-4acb-874f-08651ecf7845","quark")
    private val official="https://pan.quark.cn/open/v1/oauth/agent?request=fixture"
    private fun receipt(state:String, phase:String="",link:String="",id:String=t.id,code:String="")=buildJsonObject{
        put("version",1);put("id",id);put("state",state);put("authState",phase)
        put("authorizationUrl",link);put("expiresAt",1234);put("errorCode",code)
    }
    @Test fun commandNeedsNoTokenAndCanNeverCarryReturnedInput(){
        assertEquals(setOf("version","id","direction","remote"),quarkLoginCommand(t).keys)
        assertEquals("quark_official_login",quarkLoginCommand(t).str("direction"))
        assertTrue(runCatching{quarkLoginCommand(t.copy(alias="folders"))}.isFailure)
    }
    @Test fun permitsOnlyThisRequestsOfficialConsentAndConfirmedBinding(){
        assertEquals(QuarkReply.Consent(official),quarkReply(t,receipt("running","pending",official),1000))
        assertEquals(QuarkReply.Wait,quarkReply(t,receipt("running","pending",official),1234))
        assertEquals(QuarkReply.Bound,quarkReply(t,receipt("succeeded","connected")))
        assertEquals(QuarkReply.Failed("quark_runtime_unsupported"),quarkReply(t,receipt("failed",code="quark_runtime_unsupported")))
        assertTrue(runCatching{quarkReply(t,receipt("succeeded","pending",official))}.isFailure)
        assertTrue(runCatching{quarkReply(t,receipt("succeeded","connected",id="another"))}.isFailure)
        for(link in listOf("https://else.test/?code=ok","https://pan.quark.cn/open/v1/oauth/agent","http://localhost:2123/callback?code=other")){
            assertTrue(runCatching{quarkReply(t,receipt("running","pending",link),1000)}.isFailure)
        }
    }
}
