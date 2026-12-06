package com.idroid.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrchArchiveTest {
    @Test fun okAnswer() = assertEquals(ArchiveResult.Ok, OrchArchive.parse("noise\n{\"ok\":true}\n"))

    @Test fun alreadyArchivedIsOk() =
        assertEquals(ArchiveResult.Ok, OrchArchive.parse("{\"error\":\"Não dá para arquivar: o run já está arquivado.\"}"))

    @Test fun conflict() =
        assertEquals(ArchiveResult.Refused("chat rodando"), OrchArchive.parse("{\"error\":\"chat rodando\"}"))

    @Test fun notImplementedByText() {
        assertEquals(ArchiveResult.Outdated, OrchArchive.parse("{\"error\":\"501: archive não suportado\"}"))
        assertEquals(ArchiveResult.Outdated, OrchArchive.parse("404 page not found"))
    }

    @Test fun emptyErrorUsesFallback() =
        assertEquals(ArchiveResult.Refused("não foi possível restaurar"), OrchArchive.parse("{\"ok\":false}", "não foi possível restaurar"))

    @Test fun bodies() {
        assertEquals("{\"run\":\"Agents/Runs/a.md\"}", OrchArchive.runBody("Agents/Runs/a.md"))
        assertEquals("{\"floor\":\"F\",\"reason\":\"velho\"}", OrchArchive.floorBody("F", "velho"))
        assertEquals("{\"floor\":\"F\"}", OrchArchive.floorBody("F", " "))
        assertEquals("{\"path\":\"Agents/Runs/_archive/a.md\"}", OrchArchive.restoreBody("Agents/Runs/_archive/a.md"))
    }

    @Test fun listParsesAndSorts() {
        val r = OrchArchive.parseList(
            "{\"runs\":[{\"path\":\"a.md\",\"title\":\"A\",\"floor\":\"F\",\"archivedAt\":\"2026-01-01T00:00:00Z\"}," +
                "{\"path\":\"b.md\",\"title\":\"B\",\"floor\":\"F\",\"archivedAt\":\"2026-02-01T00:00:00Z\"}]," +
                "\"floors\":[{\"name\":\"F\",\"path\":\"Agents/Floors/_archive/F.pen\",\"archivedAt\":\"2026-02-01\",\"extra\":1}]}",
        ) as ArchivedListResult.Available
        assertEquals(listOf("b.md", "a.md"), r.list.runs.map { it.path })
        assertEquals("F", r.list.floors.single().name)
    }

    @Test fun listOutdatedAndFailed() {
        assertEquals(ArchivedListResult.Outdated, OrchArchive.parseList("{\"error\":\"not found\"}"))
        assertEquals(ArchivedListResult.Failed("sem vault"), OrchArchive.parseList("{\"error\":\"sem vault\"}"))
    }

    @Test fun messagesAndHelpers() {
        assertNull(OrchArchive.message(ArchiveResult.Ok))
        assertTrue(OrchArchive.message(ArchiveResult.Outdated)!!.contains("atualize o plugin"))
        assertEquals("2026-12-06 14:42", OrchArchive.shortDate("2026-12-06T14:42:12Z"))
        assertEquals("2026-12-06", OrchArchive.shortDate("2026-12-06"))
        assertNull(OrchArchive.shortDate(null))
        assertEquals("x", OrchArchive.runTitle(ArchivedRun("Agents/Runs/_archive/x.md")))
    }
}
