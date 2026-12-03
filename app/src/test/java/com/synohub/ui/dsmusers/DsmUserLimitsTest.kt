package com.synohub.ui.dsmusers

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class DsmUserLimitsTest {
    private fun obj(s:String)=Json.parseToJsonElement(s).jsonObject
    private val data=obj("""{"user_quota":[
        {"volume":"/volume1","support_share_quota":true,"quota_status":"v1","deduped":true,"shares":[
          {"name":"photo","quota":1024,"used":12345,"group_limit":40000},{"name":"homes","quota":0,"group_limit":4096}]},
        {"volume":"/volume2","support_share_quota":false,"quota":3},
        {"volume":"/volumeR","support_share_quota":false,"quota":0},
        {"volume":"/volumeX","support_share_quota":false,"quota_status":"incompatible"}]}""")
    private val vols=obj("""{"volumes":[{"volume_path":"/volume1","display_name":"Volume 1","size_total_byte":10737418240,"readonly":false},
        {"volume_path":"/volume2","size_total_byte":8796093022208},{"volume_path":"/volumeR","size_total_byte":4096,"readonly":true},
        {"volume_path":"/volumeX","size_total_byte":10737418240}]}""")
    @Test fun quotasRespectVolumeShareReadonlyAndAdminStatusAndWriteOnlyChangedTarget() {
        val rows=decodeUserQuota(data,vols,false)
        assertEquals(listOf("share","share","volume","volume","volume"),rows.map{it.target})
        assertEquals(1024L,rows[0].mb);assertEquals(4096L,rows[1].inheritedBytes);assertTrue(rows[0].recalculate)
        assertEquals("""[{"share":"photo","quota":0}]""",userQuotaPatch(rows[0],"example",0)["user_quota"])
        assertEquals("""[{"volume":"/volume2","quota":42}]""",userQuotaPatch(rows[2],"example",42)["user_quota"])
        assertThrows(IllegalArgumentException::class.java){userQuotaPatch(rows[0],"example",10240)}
        assertThrows(IllegalArgumentException::class.java){userQuotaPatch(rows[2],"example",4194304)}
        assertFalse(rows[3].editable);assertFalse(rows[4].editable)
        for(admin in listOf(true,null))assertTrue(decodeUserQuota(data,vols,admin).none{it.editable})
    }
    @Test fun bandwidthKeepsTheOtherTierAndNeverWritesAnUnrelatedProtocolOrGlobalPolicy(){
        val r=decodeUserSpeed(obj("""{"bandwidths":[{"owner_type":"local_user","protocol":"FileStation","policy":"notexist",
           "upload_result":555,"download_result":0,"upload_limit_2":44,"download_limit_2":55,"schedule_plan":"fixtureOldPlan"},
           {"protocol":"FTP","policy":"unknown-future-mode"}]}"""))
        assertEquals("disabled",speedPolicy(r[0].policy));assertEquals(555L,r[0].resultUp);assertFalse(r[1].editable)
        val changed=Json.parseToJsonElement(userSpeedPatch(r[0],"fixture","enabled",10,0).getValue("bandwidths")).jsonArray.single().jsonObject
        assertEquals("fixture",changed["name"]!!.jsonPrimitive.content)
        assertEquals("FileStation",changed["protocol"]!!.jsonPrimitive.content)
        assertEquals("fixtureOldPlan",changed["schedule_plan"]!!.jsonPrimitive.content)
        assertEquals(55,changed["download_limit_2"]!!.jsonPrimitive.int)
        assertFalse(changed.containsKey("upload_result"))
        assertThrows(IllegalArgumentException::class.java){userSpeedPatch(r[0],"fixture","enabled",9,200)}
        assertThrows(IllegalArgumentException::class.java){userSpeedPatch(r[0],"fixture","enabled",10,-1)}
    }
}
