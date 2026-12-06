package com.idroid.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OrchLibraryTest {
    private val sample = """{"items":[
        {"kind":"instruction","name":"Verificação","version":2,"description":"tsc e testes","instructions":[],"scope":"global"},
        {"kind":"role","name":"Revisor","version":1,"description":"Revisa diffs","instructions":["[[Regras do repo]]","Instructions/Verificação"],"scope":"project"},
        {"kind":"instruction","name":"Regras do repo","version":3,"description":"","instructions":[],"scope":"project","extra":1},
        {"kind":"instruction","name":"Commit","version":1}
    ]}"""

    private fun available() = OrchLibrary.parseLibrary(sample) as LibraryResult.Available

    @Test fun parsesItemsByKind() {
        val lib = available()
        assertEquals(listOf("Revisor"), lib.roles.map { it.name })
        assertEquals(listOf("Commit", "Regras do repo", "Verificação"), lib.instructions.map { it.name })
        assertEquals("project", lib.roles[0].scope)
        assertEquals("global", lib.instructions[0].scope)
    }

    @Test fun oldBridgeIsUnavailable() {
        assertTrue(OrchLibrary.parseLibrary("""{"error":"not found"}""") is LibraryResult.Unavailable)
        assertTrue(OrchLibrary.parseLibrary("Not Found") is LibraryResult.Unavailable)
        assertTrue(OrchLibrary.parseLibrary("") is LibraryResult.Unavailable)
    }

    @Test fun normalizesWikilinks() {
        assertEquals("Regras do repo", OrchLibrary.normalizeName("[[Instructions/Regras do repo|regras]]"))
        assertEquals("X", OrchLibrary.normalizeName(" X.md "))
    }

    @Test fun roleInstructionsAreLockedAndNotSentAsExtras() {
        val lib = available()
        val role = lib.roles[0]
        assertEquals(setOf("Regras do repo", "Verificação"), OrchLibrary.lockedInstructions(role))
        val rows = OrchLibrary.instructionRows(role, lib.instructions, setOf("Commit"))
        assertEquals(listOf(true, true, true), rows.map { it.checked })
        assertEquals(listOf(false, true, true), rows.map { it.locked })
        assertEquals(listOf("Commit"), OrchLibrary.extraInstructions(setOf("Verificação", "Commit"), role, lib.instructions))
        assertEquals(listOf("Commit", "Verificação"), OrchLibrary.extraInstructions(setOf("Verificação", "Commit"), null, lib.instructions))
    }

    @Test fun roleInstructionMissingFromLibraryStillShowsLocked() {
        val role = LibraryItem("role", "R", instructions = listOf("[[Fantasma]]"))
        val rows = OrchLibrary.instructionRows(role, emptyList(), emptySet())
        assertEquals("Fantasma", rows.single().name)
        assertTrue(rows.single().locked && rows.single().item == null)
    }

    @Test fun previewBodyAndAnswer() {
        assertEquals(
            """{"prompt":"oi","libraryRole":"Revisor","libraryInstructions":["Commit"],"projectId":"p1"}""",
            OrchLibrary.previewBody("oi", "Revisor", listOf("Commit"), "p1"),
        )
        assertEquals("""{"prompt":"oi"}""", OrchLibrary.previewBody("oi", null, emptyList(), null))
        val p = OrchLibrary.parsePreview("""{"text":"## Role: Revisor","used":["Roles/Revisor@1"]}""")
        assertEquals(listOf("Roles/Revisor@1"), p.used)
        try { OrchLibrary.parsePreview("""{"error":"Role não encontrado: X"}"""); fail() } catch (e: IllegalStateException) {
            assertEquals("Role não encontrado: X", e.message)
        }
    }

    @Test fun libraryPathEncodesProject() {
        assertEquals("/orchestrator/library", OrchLibrary.libraryPath(null))
        assertEquals("/orchestrator/library?projectId=Meu%20Projeto", OrchLibrary.libraryPath("Meu Projeto"))
    }
}
