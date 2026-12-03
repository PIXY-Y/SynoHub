package com.synohub.feature.photos

import kotlin.math.*

internal data class PhotoMapCamera(val lat: Double,val lon: Double,val zoom: Double)
private fun x(lon:Double) = ((lon+180)/360).mod(1.0)
private fun y(lat:Double) = (.5 - asinh(tan(Math.toRadians(lat.coerceIn(-85.05112878,85.05112878))))/(2*PI)).coerceIn(0.0,1.0)
private fun zoomFor(span:Double, pixels:Int) =
    if (span < 1e-10) 15.0 else log2(pixels.coerceAtLeast(32)/(512.0*span))

/** Fit the short arc through the points, not the whole globe when an album crosses 180°. */
internal fun fitPhotoMap(points:List<GeoPhoto>, widthDp:Int, heightDp:Int):PhotoMapCamera? {
    if (points.isEmpty()) return null
    val xs=points.map { x(it.longitude) }.sorted()
    var start=xs.first();var gap=1.0-xs.last()+xs.first()
    for(i in 1 until xs.size) if(xs[i]-xs[i-1]>gap){gap=xs[i]-xs[i-1];start=xs[i]}
    val span=1.0-gap
    val top=points.minOf { y(it.latitude) };val bottom=points.maxOf { y(it.latitude) }
    return PhotoMapCamera(Math.toDegrees(atan(sinh(PI*(1-top-bottom)))),
        ((start+span/2).mod(1.0))*360-180,
        min(zoomFor(span,widthDp-100),zoomFor(bottom-top,heightDp-156)).coerceIn(0.0,15.0))
}

/** Buckets follow the Web Mercator zoom. Limit Compose thumbnails to cells intersecting the viewport. */
internal class PhotoMapGrid(points:List<GeoPhoto>, zoom:Int) {
    private val n=1 shl (zoom.coerceIn(0,20)+3)
    private fun col(lon:Double)=(x(lon)*n).toInt().coerceIn(0,n-1)
    private fun row(lat:Double)=(y(lat)*n).toInt().coerceIn(0,n-1)
    private fun key(cx:Int,cy:Int) = cx.toLong()*n+cy
    private val groups=points.groupBy { key(col(it.longitude),row(it.latitude)) }
    fun visible(north:Double,south:Double,west:Double,east:Double):List<List<GeoPhoto>> {
        val l=col(west);val r=col(east)
        val cols=when {
            east-west>=359.999 -> n
            else -> (r-l).mod(n)+1
        }
        val visible=mutableListOf<List<GeoPhoto>>()
        for(i in 0 until min(n,cols+2)) {
            val cx=(l+i-1).mod(n)
            for (cy in (row(north)-1).coerceAtLeast(0)..(row(south)+1).coerceAtMost(n-1))
                groups[key(cx,cy)]?.let(visible::add)
        }
        return visible
    }
}
