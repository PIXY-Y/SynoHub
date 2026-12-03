package com.synohub.feature.photos

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class PhotoMapViewportTest {
    private fun point(id:Long,lat:Double,lon:Double) = GeoPhoto(
        PhotoItem(id,"fixture.jpg",0,0,"photo","",0,PhotoSpace.SHARED),lat,lon,"fixture")
    @Test fun cameraFitsTheActualPhotosAndTakesTheShortRouteAcrossTheDateLine(){
        assertNull(fitPhotoMap(emptyList(),400,600))
        val one=fitPhotoMap(listOf(point(1,42.0,120.0)),400,600)!!
        assertEquals(42.0,one.lat,1e-8);assertEquals(120.0,one.lon,1e-8);assertEquals(15.0,one.zoom,0.0)
        val seam=fitPhotoMap(listOf(point(1,1.0,-179.9),point(2,1.0,179.9)),400,600)!!
        assertTrue(abs(seam.lon)>179);assertTrue(seam.zoom>8)
    }
    @Test fun zoomSplitsNearbyPhotosAndDoesNotAddPhotosOutsideTheViewport(){
        val a=point(1,51.50001,-0.13001);val b=point(2,51.502,-0.133);val c=point(3,39.0,116.0)
        fun groups(z:Int)=PhotoMapGrid(listOf(a,b,c),z).visible(51.51,51.49,-0.14,-0.12)
        assertEquals(listOf(1L,2L),groups(4).single().map {it.item.id})
        assertEquals(2,groups(16).size);assertTrue(groups(16).flatten().all{it.item.id != 3L})
    }
    @Test fun globalViewportAndCrossDateLineViewportIncludeBothSides(){
        val set=listOf(point(1,10.0,-179.0),point(2,10.0,179.0),point(3,0.0,30.0))
        assertEquals(setOf(1L,2L,3L),PhotoMapGrid(set,0).visible(85.0,-85.0,-180.0,180.0).flatten().map{it.item.id}.toSet())
        assertEquals(setOf(1L,2L),PhotoMapGrid(set,4).visible(15.0,5.0,170.0,-170.0).flatten().map{it.item.id}.toSet())
    }
}
