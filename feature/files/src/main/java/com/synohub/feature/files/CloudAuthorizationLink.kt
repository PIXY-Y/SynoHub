package com.synohub.feature.files

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.content.pm.PackageManager
import java.net.URI

internal fun cloudAuthorizationUrl(provider:String, raw:String):Boolean=runCatching {
    val u=URI(raw)
    if(u.scheme!="https" || u.rawUserInfo!=null || u.port !in setOf(-1,443))return false
    when(provider) {
        "baidu" -> u.host=="openapi.baidu.com" && u.rawPath.trimEnd('/')=="/device"
        "quark" -> u.host=="pan.quark.cn" && u.rawPath.trimEnd('/')=="/open/v1/oauth/agent"
        else -> false
    }
}.getOrDefault(false)

internal fun routeCloudAuthorization(provider:String, url:String, appLinks:Boolean, launch:(String,Boolean)->Boolean):Boolean {
    if(!cloudAuthorizationUrl(provider,url))return false
    return (appLinks && launch(url,true)) || launch(url,false)
}

internal fun cloudAndroidPackage(provider:String):String?=when(provider) {
    "quark"->"com.quark.clouddrive"
    else->null
}

internal const val CLOUD_TAB_SERVICE="android.support.customtabs.action.CustomTabsService"
internal const val CLOUD_TAB_SESSION="android.support.customtabs.extra.SESSION"
internal fun Context.baiduVerificationTabPackage(url:String):String? {
    val tabBrowsers=packageManager.queryIntentServices(Intent(CLOUD_TAB_SERVICE),0).mapNotNull{it.serviceInfo?.packageName}.distinct()
    val default=packageManager.resolveActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)),PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
    return default?.takeIf{it in tabBrowsers} ?: tabBrowsers.firstOrNull()
}
/** Public browser Custom Tabs protocol: a null session Binder requests a tab without a warm-up connection. */
internal fun baiduVerificationTab(url:String,browser:String)=Intent(Intent.ACTION_VIEW,Uri.parse(url)).setPackage(browser)
    .putExtras(Bundle().apply{putBinder(CLOUD_TAB_SESSION,null)})
    .putExtra("android.support.customtabs.extra.TITLE_VISIBILITY",1)

internal fun Context.openCloudAuthorization(provider:String, url:String):Boolean {
    if(!cloudAuthorizationUrl(provider,url))return false
    if(provider=="baidu") {
        val tab=baiduVerificationTabPackage(url)
        if(tab!=null) try {startActivity(baiduVerificationTab(url,tab));return true} catch(_:ActivityNotFoundException){ }
        return try {startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE));true}
            catch(_:ActivityNotFoundException){false}
    }
    val providerPackage=cloudAndroidPackage(provider)
    return routeCloudAuthorization(provider,url,providerPackage!=null || Build.VERSION.SDK_INT>=Build.VERSION_CODES.S) { link,preferApp ->
        val intent=Intent(Intent.ACTION_VIEW,Uri.parse(link)).addCategory(Intent.CATEGORY_BROWSABLE)
        // Never launch the app's home: the official client must accept this exact public verification URL.
        // Target Quark Drive first; otherwise dispatch the same verification URL.
        if(preferApp && providerPackage!=null) intent.setPackage(providerPackage)
        else if(preferApp && Build.VERSION.SDK_INT>=Build.VERSION_CODES.S)
            intent.addFlags(Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER or Intent.FLAG_ACTIVITY_REQUIRE_DEFAULT)
        try { startActivity(intent);true } catch(_:ActivityNotFoundException){false}
    }
}
