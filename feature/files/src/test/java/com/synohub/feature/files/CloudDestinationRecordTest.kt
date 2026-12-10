package com.synohub.feature.files

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test

class CloudDestinationRecordTest {

    @Test fun cloudTaskDestinationEntriesResolvesProviderSubfolderAndAvoidsDuplicateSubfolder() {
        val roots = listOf(
            DriveRoot(name = "夸克网盘", path = "/SynoHub/1/Quark", driver = "Quark"),
            DriveRoot(name = "115", path = "/SynoHub/2/115", driver = "115 Open")
        )

        val quarkBody = buildJsonObject {
            put("dir", "/SynoHub/1/Quark/Movies")
            put("destination", "/home/Downloads")
            put("names", JsonArray(listOf(JsonPrimitive("film.mkv"), JsonPrimitive("notes.txt"))))
        }
        assertEquals(
            listOf(
                "film.mkv" to "/home/Downloads/夸克网盘/film.mkv",
                "notes.txt" to "/home/Downloads/夸克网盘/notes.txt"
            ),
            cloudTaskDestinationEntries(quarkBody, roots)
        )

        val alreadyInProviderBody = buildJsonObject {
            put("dir", "/SynoHub/2/115/Docs")
            put("destination", "/共享资料/115网盘")
            put("names", JsonArray(listOf(JsonPrimitive("report.pdf"))))
        }
        assertEquals(
            listOf("report.pdf" to "/共享资料/115网盘/report.pdf"),
            cloudTaskDestinationEntries(alreadyInProviderBody, roots)
        )
    }
}
