package com.synohub.core.dsm

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.SecureRandom

/** A bootstrap password is unique to the NAS/installer account, not shipped in the APK. */
class GatewayInstallCredential(context:Context) {
    private val prefs=EncryptedSharedPreferences.create(context.applicationContext,"gateway_install_credentials_v1",
        MasterKey.Builder(context.applicationContext).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    fun read(scope:String):String?=prefs.getString(scope,null)
    fun save(scope:String,password:String){check(prefs.edit().putString(scope,password).commit())}
    fun initial(scope:String):String = read(scope) ?: ByteArray(18).also{SecureRandom().nextBytes(it)}.joinToString(""){"%02x".format(it)}
}
