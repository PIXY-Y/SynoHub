package com.synohub.feature.photos

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class FilePhotoChangesTest {
    @Test fun fullPathsOnlyAndActivePersonalSpace() {
        val raw=Json.parseToJsonElement("""{"list":[{"id":4,"filename":"a.webp","additional":{"folder":"/Family"}}]}""").jsonObject
        val img=parsePhotoItems(raw,PhotoSpace.PERSONAL).single()
        val path=photoLibraryPath("/homes/me/Photos/Family/a.webp","me")!!
        assertEquals("/home/Photos/Family/a.webp",path)
        assertTrue(PhotoPathChanges(mapOf(path to true)).hides(img))
        assertTrue(PhotoPathChanges(mapOf("/home/Photos/Family" to true)).hides(img))
        assertFalse(PhotoPathChanges(mapOf(path to true)).hides(img.copy(folder="/Trips")))
        assertFalse(PhotoPathChanges(mapOf(path to true)).hides(img.copy(space=PhotoSpace.SHARED)))
        assertFalse(PhotoPathChanges(mapOf(path to true)).hides(img.copy(receivedAlbum=true)))
        assertFalse(PhotoPathChanges(mapOf("/home/Photos/Fam" to true)).hides(img))
        assertNull(photoLibraryPath("/homes/another/Photos/Family/a.webp","me"))
    }
    @Test fun recreatingASingleFileUnderADeletedFolderDoesNotBringBackItsSiblings() {
        val img=PhotoItem(1,"a.webp",7,1,"photo","",0,PhotoSpace.SHARED,folder="/Trip")
        val folderGone=PhotoPathChanges().changed(setOf("/photo/Trip"),restored=false)
        val onePresent=folderGone.changed(setOf("/photo/Trip/a.webp"),restored=true)
        assertFalse(onePresent.hides(img));assertTrue(onePresent.hides(img.copy(filename="b.webp")))
        assertTrue(onePresent.changed(setOf("/photo/Trip"),restored=false).hides(img))
    }
}
