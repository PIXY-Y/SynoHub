package com.synohub.ui.dsmusers

import org.junit.Assert.*
import org.junit.Test

class DsmUserInfoTest {
    private val row=DsmInfo("member","old","recipient@example.invalid","normal",false,false,false,20000)
    @Test fun sendsOnlyTheChangedFieldAndUsesTheDsmExpiryWireFormat(){
        assertEquals(emptyMap<String,String>(),userInfoPatch(row,row,"operator"))
        assertEquals(mapOf("description" to "new"),userInfoPatch(row,row.copy(description="new"),"operator"))
        assertEquals(mapOf("expired" to "2030/6/2"),userInfoPatch(row,row.copy(expires="2030-06-02"),"operator"))
        assertEquals(mapOf("expired" to "now"),userInfoPatch(row,row.copy(expires="now"),"operator"))
        assertEquals(mapOf("cannot_chg_passwd" to "true","passwd_never_expire" to "true"),
            userInfoPatch(row,row.copy(lockPassword=true,neverExpires=true),"operator"))
        assertThrows(IllegalArgumentException::class.java){userInfoPatch(row,row.copy(expires="2030-02-29"),"operator")}
    }
    @Test fun protectedAccountsAndMissingPasswordControlsAreNotEdited(){
        for((name,actor) in listOf("member" to "Member","admin" to "operator","guest" to "operator")){
            val special=row.copy(name=name)
            assertThrows(IllegalArgumentException::class.java){userInfoPatch(special,special.copy(expires="now"),actor)}
            assertThrows(IllegalArgumentException::class.java){userInfoPatch(special,special.copy(lockPassword=true),actor)}
            assertEquals(mapOf("description" to "yes"),userInfoPatch(special,special.copy(description="yes"),actor))
        }
        assertThrows(IllegalArgumentException::class.java){
            userInfoPatch(row.copy(lockPassword=null),row.copy(lockPassword=true),"operator")
        }
    }
}
