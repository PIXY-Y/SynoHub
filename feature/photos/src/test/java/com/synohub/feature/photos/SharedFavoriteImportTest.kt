package com.synohub.feature.photos

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class SharedFavoriteImportTest {
    private fun item(id: Long) = PhotoItem(id,"image$id",1,0,"photo","",0,PhotoSpace.SHARED)
    @Test fun pagesOlderNativeMarksAndCountsOnlyConfirmedChanges() = runBlocking {
        val offsets = mutableListOf<Int>(); val marked = mutableListOf<Long>()
        val rows = (0L..4L).map(::item)
        val summary = importLegacyFavorites({ offset, n -> offsets += offset; rows.drop(offset).take(n) },
            { if(it.id == 3L) throw IOException("read-only"); marked += it.id }, limit=2)
        assertEquals(listOf(0,2,4),offsets)
        assertEquals(listOf(0L,1L,2L,4L),marked)
        assertEquals(FavoriteImportResult(4,1,"read-only"),summary)
    }
    @Test fun cancelledReadIsNotAnEmptySuccessfulImport() = runBlocking {
        assertTrue(runCatching { importLegacyFavorites({ _,_ -> throw CancellationException() },{}) }.exceptionOrNull() is CancellationException)
    }
}
