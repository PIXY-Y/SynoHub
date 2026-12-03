package com.synohub.feature.files

import android.text.Html
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import coil.compose.SubcomposeAsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.bi
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrl

internal class MarketIconLoaders(val nas:ImageLoader,val cdn:ImageLoader,val client:DsmClient)

@Composable internal fun rememberMarketIcons(client:DsmClient,base:String):MarketIconLoaders {
    val context=LocalContext.current.applicationContext
    val loaders=remember(client,base) {
        MarketIconLoaders(ImageLoader.Builder(context).callFactory(client.packageControlCalls()).build(),
            ImageLoader.Builder(context).okHttpClient(OkHttpClient.Builder().followRedirects(false).build()).build(), client)
    }
    DisposableEffect(loaders){onDispose{loaders.nas.shutdown();loaders.cdn.shutdown()}}
    return loaders
}

internal fun installedMarketIcon(base:String,name:String,version:String,sid:String,size:Int):String =
    base.toHttpUrl().newBuilder().addPathSegments("webapi/entry.cgi")
        .addQueryParameter("api","SYNO.Core.Package.Thumb").addQueryParameter("method","get").addQueryParameter("version","1")
        .addQueryParameter("name",JsonPrimitive(name).toString()).addQueryParameter("ver",JsonPrimitive(version).toString())
        .addQueryParameter("size",size.toString()).addQueryParameter("_sid",sid).build().toString()

@Composable internal fun MarketIcon(p:DsmMarketPackage,base:String,loaders:MarketIconLoaders,size:Dp) {
    val modifier=Modifier.size(size).testTag("market-icon-"+p.id)
    val fallback:@Composable ()->Unit = { if(isSynoHubPackage(p.id)) Image(painterResource(R.drawable.pkg_synohub),null,modifier)
        else Box(Modifier.size(size),contentAlignment=Alignment.Center) {Text(p.name.take(1),style=MaterialTheme.typography.titleMedium)} }
    val cdn:@Composable ()->Unit = {
        if(p.catalogIcon!=null) SubcomposeAsyncImage(model=p.catalogIcon,imageLoader=loaders.cdn,contentDescription=null,modifier=modifier,error={fallback()})
        else fallback()
    }
    val context=LocalContext.current
    val sid by loaders.client.sessionManager.sid.collectAsState()
    val local=remember(context,loaders,p.id,p.installedVersion,base,sid,size){
        val token=sid
        if(token.isNullOrBlank()||p.installedVersion==null||!loaders.client.isApiAvailable("SYNO.Core.Package.Thumb"))null
        else ImageRequest.Builder(context).data(installedMarketIcon(base,p.id,p.installedVersion,token,if(size.value>40)128 else 64))
            .diskCachePolicy(CachePolicy.DISABLED).build()
    }
    if(local==null) cdn() else SubcomposeAsyncImage(model=local,imageLoader=loaders.nas,contentDescription=null,modifier=modifier,error={cdn()})
}

@Composable internal fun PackageDetails(p:DsmMarketPackage,base:String,loaders:MarketIconLoaders,english:Boolean,
    mayUninstall:Boolean,onRemove:()->Unit,onClose:()->Unit){
    val own=isSynoHubPackage(p.id)
    val raw=bundledDescription(p.id,english)?:p.description
    val text=remember(raw){if('<' in raw || '&' in raw)Html.fromHtml(raw,Html.FROM_HTML_MODE_COMPACT).toString().trim() else raw}
    AlertDialog(onDismissRequest=onClose,modifier=Modifier.testTag("market-details"),title={
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
            MarketIcon(p,base,loaders,48.dp);Text(p.name)
        }
    },text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text(if(own)bi("SynoHub 第三方套件","SynoHub package") else if(p.isOfficial)bi("群晖官方套件","Synology package") else bi("NAS 已安装套件","Installed NAS package"))
        Text(bi("套件 ID：","Package ID: ")+p.id)
        Text(bi("已安装版本：","Installed version: ")+(p.installedVersion?:bi("未安装","Not installed")))
        if(own||p.isOfficial)Text((if(own)bi("App 内置版本：","Bundled version: ") else bi("套件目录版本：","Catalog version: "))+p.version)
        if(p.platform.isNotBlank()) Text(bi("平台：","Platform: ")+p.platform)
        HorizontalDivider()
        Text(bi("功能说明","What it does"),style=MaterialTheme.typography.titleSmall)
        Text(text.ifBlank{bi("此套件未提供功能说明。","No description was supplied by this package.")})
    }},confirmButton={TextButton(onClose){Text(bi("关闭","Close"))}},dismissButton={
        if(mayUninstall)TextButton(onClick=onRemove,modifier=Modifier.testTag("market-uninstall-"+p.id)){
            Text(bi("卸载套件","Uninstall package"),color=MaterialTheme.colorScheme.error)
        }
    })
}
