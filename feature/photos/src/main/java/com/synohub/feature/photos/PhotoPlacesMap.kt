package com.synohub.feature.photos

import com.synohub.core.dsm.bi
import com.synohub.core.player.videoCoverPlaceholder

import android.content.Context
import android.graphics.RectF
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.ImageLoader
import coil.compose.AsyncImage
import com.synohub.core.dsm.AppVisualState
import com.synohub.core.dsm.VisualStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.module.http.HttpRequestUtil
import java.io.IOException
import kotlin.math.floor
import kotlin.math.roundToInt

// Deliberately independent of the DSM HTTP client, cookies, session IDs and self-signed TLS policy.
private object PhotoMapHttp {
    val failedHost = MutableStateFlow<String?>(null)
    val client = OkHttpClient.Builder().addInterceptor { chain ->
        val req=chain.request().newBuilder()
            .header("User-Agent","SynoHub-Android/1 (+https://github.com/PIXY-Y/SynoHub)").build()
        try {
            chain.proceed(req).also {
                if (it.isSuccessful || it.code==304) failedHost.compareAndSet(req.url.host,null)
                else if (it.code!=404) failedHost.value=req.url.host
            }
        } catch (e: IOException) {
            if(!chain.call().isCanceled()) failedHost.value=req.url.host
            throw e
        }
    }.build()
}

private val streetStyle = """{"version":8,"sources":{"osm":{"type":"raster","tiles":["https://tile.openstreetmap.org/{z}/{x}/{y}.png"],"tileSize":256,"maxzoom":19}},
"layers":[{"id":"paper","type":"background","paint":{"background-color":"#e8ecef"}},{"id":"streets","type":"raster","source":"osm"}]}"""

/** The map only sees public basemap resources. Photos are rendered separately by the NAS image loader. */
@Composable
internal fun PhotoPlacesMap(
    vm: PhotosViewModel,
    space: PhotoSpace,
    baseUrl: String,
    loader: ImageLoader,
    open: (List<PhotoItem>, Int) -> Unit,
    onBack: (() -> Unit)? = null,
    selection: PhotoResultSelection? = null
) {
    var rawPoints by remember(space,baseUrl) { mutableStateOf(emptyList<GeoPhoto>()) }
    val removed = LocalRemovedPhotoPaths.current
    val points = remember(rawPoints, removed) { rawPoints.filterNot { removed.hides(it.item) } }
    var scanned by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var request by remember { mutableIntStateOf(0) }
    LaunchedEffect(space,baseUrl,request) {
        busy=true;error=null;rawPoints=emptyList();scanned=0
        try { vm.repository.loadMapPhotos(space) { page,count ->
            if(page.isNotEmpty()) rawPoints=rawPoints+page
            scanned=count
        } }
        catch(e:CancellationException){throw e}
        catch(e:Exception){error=discoveryError(e,space,DiscoveryCategory.MAP)}
        finally {busy=false}
    }
    val headerLabel = error ?: when {
        busy -> bi("扫描位置 $scanned · 找到 ${points.size} 项", "Scanned $scanned items · ${points.size} with locations")
        points.isEmpty() -> bi("暂无拍摄位置", "No photo locations")
        else -> bi("地点地图 · ${points.size} 项", "Places map · ${points.size} items")
    }
    Column(Modifier.fillMaxSize()) {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        PhotoMapContent(
            points = points,
            loader = loader,
            thumbnail = { vm.thumbnailModel(it, false, baseUrl) },
            open = open,
            headerLabel = headerLabel,
            onBack = onBack?.let { back -> { if (selection?.active == true) selection.clear() else back() } },
            onRetry = if (error != null) ({ request++ }) else null,
            selection = selection,
            selectionViewModel = vm,
            selectionBaseUrl = baseUrl,
            onPhotosMoved = { request++ }
        )
    }
}

@Composable
private fun rememberPhotoMapView(context:Context, transport:okhttp3.Call.Factory):MapView {
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    val view=remember(context,lifecycle,transport) {
        MapLibre.getInstance(context.applicationContext)
        HttpRequestUtil.setOkHttpClient(transport)
        MapView(context,MapLibreMapOptions().textureMode(true).attributionEnabled(false).logoEnabled(false)
            .rotateGesturesEnabled(false).tiltGesturesEnabled(false)).also { it.onCreate(null) }
    }
    DisposableEffect(view,lifecycle) {
        var started=false;var resumed=false
        fun update(start:Boolean,resume:Boolean) {
            if(!resume&&resumed){view.onPause();resumed=false}
            if(!start&&started){view.onStop();started=false}
            if(start&&!started){view.onStart();started=true}
            if(resume&&!resumed){view.onResume();resumed=true}
        }
        val observer=LifecycleEventObserver { _,_ ->
            update(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED),lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer);update(false,false);view.onDestroy() }
    }
    return view
}

@Composable
internal fun PhotoMapContent(
    points: List<GeoPhoto>,
    loader: ImageLoader,
    thumbnail: (PhotoItem) -> Any?,
    open: (List<PhotoItem>, Int) -> Unit,
    basemapTransport: okhttp3.Call.Factory = PhotoMapHttp.client,
    headerLabel: String? = null,
    onBack: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    selection: PhotoResultSelection? = null,
    selectionViewModel: PhotosViewModel? = null,
    selectionBaseUrl: String = "",
    onPhotosMoved: () -> Unit = {}
) {
    val context=LocalContext.current
    val view=rememberPhotoMapView(context,basemapTransport)
    val density=LocalDensity.current
    var map by remember(view) { mutableStateOf<MapLibreMap?>(null) }
    var frame by remember {mutableIntStateOf(0)}
    var viewport by remember {mutableStateOf(IntSize.Zero)}
    var manual by remember {mutableStateOf(false)}
    var fit by remember {mutableIntStateOf(0)}
    // Vector streets work without Google Play Services or a vendor key, including on CN devices.
    var layer by rememberSaveable {mutableIntStateOf(1)}
    var retry by remember {mutableIntStateOf(0)}
    var attemptedFallback by rememberSaveable {mutableStateOf(false)}
    var menu by remember {mutableStateOf(false)}
    var selected by remember {mutableStateOf<List<GeoPhoto>>(emptyList())}
    var styleError by remember {mutableStateOf(false)}
    var roadsRendered by remember(view,layer,retry) {mutableStateOf(false)}
    val failedHost by PhotoMapHttp.failedHost.collectAsState()
    val uri=LocalUriHandler.current
    BackHandler(selected.isNotEmpty()) {
        if (selection?.active == true) selection.clear() else selected = emptyList()
    }
    DisposableEffect(view){
        var alive=true
        val failed=MapView.OnDidFailLoadingMapListener { styleError=true }
        view.addOnDidFailLoadingMapListener(failed)
        view.getMapAsync { if(alive) map=it }
        onDispose { alive=false;view.removeOnDidFailLoadingMapListener(failed) }
    }
    val m=map
    val sourceFailed=styleError || failedHost==(if(layer==0) "tile.openstreetmap.org" else "tiles.openfreemap.org")
    LaunchedEffect(layer,retry,sourceFailed) {
        if(sourceFailed&&!attemptedFallback&&!roadsRendered) {
            // Brief tile cancellations while auto-fitting are not evidence that the provider is down.
            delay(1400)
            attemptedFallback=true
            layer=1-layer
        }
    }
    DisposableEffect(m){
        val moved=MapLibreMap.OnCameraMoveListener { frame++ }
        val idle=MapLibreMap.OnCameraIdleListener { frame++ }
        val start=MapLibreMap.OnCameraMoveStartedListener { if(it==MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) manual=true }
        m?.addOnCameraMoveListener(moved);m?.addOnCameraIdleListener(idle);m?.addOnCameraMoveStartedListener(start)
        onDispose {m?.removeOnCameraMoveListener(moved);m?.removeOnCameraIdleListener(idle);m?.removeOnCameraMoveStartedListener(start)}
    }
    LaunchedEffect(m,layer,retry){
        if(m!=null) {
            styleError=false;PhotoMapHttp.failedHost.value=null
            val style=if(layer==0) Style.Builder().fromJson(streetStyle)
                else Style.Builder().fromUri("https://tiles.openfreemap.org/styles/liberty")
            m.setStyle(style){frame++}
        }
    }
    DisposableEffect(view,m,layer,retry) {
        // HTTP success alone does not mean a street is visible. Check the vector renderer once
        // a road actually appears; keep only a boolean, not road names, shapes or coordinates.
        var done=false
        var scheduled=false
        val check=Runnable {
            scheduled=false
            if(!done && layer==1 && m!=null && view.width>0 && view.height>0) {
                val layers=m.style?.layers.orEmpty().filterIsInstance<LineLayer>()
                    .filter { it.sourceLayer=="transportation" && !it.id.contains("rail") && !it.id.contains("ferry") }
                    .map { it.id }.toTypedArray()
                if(layers.isNotEmpty() && m.queryRenderedFeatures(RectF(0f,0f,view.width.toFloat(),view.height.toFloat()),*layers).isNotEmpty()){
                    roadsRendered=true;done=true
                }
            }
        }
        val rendered=MapView.OnDidFinishRenderingFrameListener { _,_,_ ->
            if(layer==1&&!done&&!scheduled) { scheduled=true;view.postDelayed(check,350) }
        }
        view.addOnDidFinishRenderingFrameListener(rendered)
        onDispose {done=true;view.removeCallbacks(check);view.removeOnDidFinishRenderingFrameListener(rendered)}
    }
    LaunchedEffect(m,points,viewport,manual,fit){
        if(m!=null&&!manual&&viewport.width>0&&viewport.height>0){
            val camera=withContext(Dispatchers.Default){fitPhotoMap(points,(viewport.width/density.density).toInt(),(viewport.height/density.density).toInt())}
            if(camera!=null) withContext(Dispatchers.Main.immediate) {
                m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(camera.lat,camera.lon),camera.zoom));frame++
            }
        }
    }
    val zoom=remember(m,frame){floor(m?.cameraPosition?.zoom ?: 0.0).toInt()}
    val grid=remember(zoom,points){PhotoMapGrid(points,zoom)}
    val pins=remember(m,frame,grid,viewport){
        if(m==null||viewport.width==0||viewport.height==0) emptyList() else {
            val projection=m.projection
            val v=projection.visibleRegion
            val nw=v.farLeft ?: return@remember emptyList()
            val se=v.nearRight ?: return@remember emptyList()
            grid.visible(nw.latitude,se.latitude,nw.longitude,se.longitude).mapNotNull { group ->
                val p=group.first()
                val position=projection.toScreenLocation(LatLng(p.latitude,p.longitude))
                if(position.x !in -30f..(viewport.width+30f)||position.y !in -30f..(viewport.height+30f)) null
                else group to position
            }
        }
    }
    val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
    val mapBottomLift = if (visualStyle.usesFloatingDock && selected.isEmpty()) 94.dp else 6.dp
    val stripBottomLift = if (visualStyle.usesFloatingDock && selection?.active != true) 96.dp else 8.dp
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().weight(1f).clipToBounds().onSizeChanged{viewport=it}) {
            AndroidView(factory={view},modifier=Modifier.fillMaxSize().semantics { contentDescription=bi("在线拍摄地点地图", "Online photo locations map") })
            for((group,position) in pins) key(group.first().item.id) {
                val photo=group.first()
                Surface(modifier=Modifier.offset {IntOffset(position.x.roundToInt()-24.dp.roundToPx(),position.y.roundToInt()-24.dp.roundToPx())}
                    .size(48.dp).semantics(mergeDescendants=true){contentDescription=bi("地图照片：${photo.label}，${group.size} 项", "Map photos: ${photo.label}, ${group.size} items")}
                    .clickable { selection?.clear(); manual=true; selected=group },
                    shape=RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.surface,shadowElevation=3.dp) {
                    Box(Modifier.fillMaxSize().padding(2.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.primaryContainer)) {
                        Icon(Icons.Outlined.Place,null,Modifier.align(Alignment.Center))
                        AsyncImage(thumbnail(photo.item),null, error=videoCoverPlaceholder(photo.item.isVideo), fallback=videoCoverPlaceholder(photo.item.isVideo),imageLoader=loader,contentScale=ContentScale.Crop,modifier=Modifier.fillMaxSize())
                        if(group.size>1) Text(group.size.toString(),Modifier.align(Alignment.BottomEnd)
                            .background(Color.Black.copy(alpha=.78f)).padding(horizontal=4.dp),color=Color.White,style=MaterialTheme.typography.labelSmall)
                    }
                }
            }
            if (onBack != null || headerLabel != null || onRetry != null) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
                    shadowElevation = 4.dp,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 10.dp, top = 10.dp, end = 64.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(
                            start = if (onBack != null) 2.dp else 12.dp,
                            end = 12.dp,
                            top = 2.dp,
                            bottom = 2.dp
                        ),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (onBack != null) {
                            IconButton(onClick = onBack, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = bi("返回上一级", "Go up one level"), modifier = Modifier.size(18.dp))
                            }
                        }
                        if (headerLabel != null) {
                            Text(
                                headerLabel,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (onRetry != null) {
                            Spacer(Modifier.width(4.dp))
                            TextButton(onClick = onRetry, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
                                Text(bi("重试", "Retry"))
                            }
                        }
                    }
                }
            }
            Column(Modifier.align(Alignment.TopEnd).padding(6.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                Box {
                    FilledTonalIconButton(onClick={menu=true}) {Icon(Icons.Outlined.Layers,bi("切换地图图层", "Switch map layer"))}
                    DropdownMenu(menu,{menu=false}){
                        listOf(bi("标准街道 · OpenStreetMap", "Street map · OpenStreetMap"),bi("矢量街道 · OpenFreeMap", "Vector streets · OpenFreeMap")).forEachIndexed{i,title->
                            DropdownMenuItem(text={Text(title)},onClick={attemptedFallback=false;layer=i;retry++;menu=false})
                        }
                    }
                }
                FilledTonalIconButton(onClick={selection?.clear();manual=false;fit++;selected=emptyList()},enabled=points.isNotEmpty()){
                    Icon(Icons.Outlined.CenterFocusStrong,bi("显示全部拍摄位置", "Show all photo locations"))
                }
            }
            if(sourceFailed && attemptedFallback) {
                Surface(Modifier.align(Alignment.BottomStart).padding(start=6.dp,bottom=mapBottomLift + 24.dp),shape=RoundedCornerShape(8.dp)){
                    TextButton(onClick={attemptedFallback=false;retry++;layer=1-layer}){Text(bi("底图加载失败 · 切换图层", "Could not load the basemap · Switch layer"))}
                }
            }
            Surface(Modifier.align(Alignment.BottomStart).padding(start=6.dp,bottom=mapBottomLift),shape=RoundedCornerShape(4.dp)){
                Row {
                    if(roadsRendered) Text(bi("路网已绘制 · ", "Streets loaded · "),Modifier.padding(start=4.dp),style=MaterialTheme.typography.labelSmall)
                    if(layer==1) Text("OpenFreeMap · OpenMapTiles  ",Modifier.clickable{uri.openUri("https://openfreemap.org/")}.padding(start=4.dp),style=MaterialTheme.typography.labelSmall)
                    Text("© OpenStreetMap contributors",Modifier.clickable{uri.openUri("https://www.openstreetmap.org/copyright")}.padding(horizontal=4.dp),style=MaterialTheme.typography.labelSmall)
                }
            }
        }
        if(selected.isNotEmpty()){
            Column(Modifier.fillMaxWidth().padding(bottom = stripBottomLift)) {
                Row(Modifier.fillMaxWidth().padding(start=12.dp,end=4.dp),verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.weight(1f)){
                        Text(selected.first().label,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.titleSmall)
                        Text(bi("此地图标记 · ${selected.size} 项", "Photos at this location · ${selected.size} items"),style=MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick={
                        val p=selected.first()
                        selection?.clear();manual=true;selected=emptyList()
                        m?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(p.latitude,p.longitude),
                            maxOf(15.0,(m.cameraPosition.zoom+1).coerceAtMost(19.0))))
                    }) { Text(bi("放大此处", "Zoom here")) }
                    IconButton(onClick={if (selection?.active == true) selection.clear() else selected=emptyList()}) {
                        Icon(Icons.Outlined.Close,bi("关闭地点照片", "Close location photos"))
                    }
                }
                val strip = photoReturnList { target -> photoReturnIndex(selected,target) { it.item } }
                val drag = if (selection == null) Modifier else Modifier.photoListDragSelection(
                    strip, { selected.map { it.item.viewerIdentity() } }, selection.ids,
                    itemIndex = { it }, horizontal = true, select = { selection.ids = it }
                )
                LazyRow(state=strip, modifier = drag,
                    contentPadding=PaddingValues(horizontal=10.dp,vertical=4.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    itemsIndexed(selected,key={_,p->p.item.id}){i,p->
                        Box(Modifier.size(80.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                            .photoResultClick(selection, p.item) { open(selected.map { it.item }, i) }) {
                            AsyncImage(thumbnail(p.item),p.item.filename, error=videoCoverPlaceholder(p.item.isVideo), fallback=videoCoverPlaceholder(p.item.isVideo),imageLoader=loader,contentScale=ContentScale.Crop,
                                modifier = Modifier.fillMaxSize())
                            PhotoResultSelectionBadge(selection?.contains(p.item) == true, Modifier.align(Alignment.TopEnd))
                        }
                    }
                }
                if (selection != null && selectionViewModel != null) {
                    PhotoResultSelectionBar(selection, selected.map { it.item }, selectionViewModel, selectionBaseUrl) { changed, action ->
                        if (action == PhotoBatchAction.DELETE) {
                            val keys = changed.map(PhotoItem::viewerIdentity).toSet()
                            selected = selected.filterNot { it.item.viewerIdentity() in keys }
                        }
                        if (action == PhotoBatchAction.MOVE) {
                            selected = emptyList()
                            onPhotosMoved()
                        }
                    }
                }
            }
        }
    }
}
