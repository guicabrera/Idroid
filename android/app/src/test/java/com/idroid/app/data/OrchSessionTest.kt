package com.idroid.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrchSessionTest {
    @Test fun okWithSession() = assertEquals(SessionResult.Ok("abc"), OrchSession.parse("noise\n{\"ok\":true,\"session\":\"abc\"}"))

    @Test fun okCompact() = assertEquals(SessionResult.Ok(null), OrchSession.parse("{\"ok\":true}"))

    @Test fun conflictAndBadRequest() {
        assertEquals(SessionResult.Refused("chat rodando"), OrchSession.parse("{\"error\":\"chat rodando\"}"))
        assertEquals(SessionResult.Refused("run é obrigatório."), OrchSession.parse("{\"error\":\"run é obrigatório.\"}"))
    }

    @Test fun outdated() {
        assertEquals(SessionResult.Outdated, OrchSession.parse("{\"error\":\"501: recarregue o Obsidian do Mac (Cmd+R)\"}"))
        assertEquals(SessionResult.Outdated, OrchSession.parse("404 page not found"))
        assertEquals(SessionResult.Outdated, OrchSession.parse("{\"error\":\"unknown endpoint\"}"))
        assertTrue(OrchSession.message(SessionResult.Outdated)!!.contains("atualize"))
        assertNull(OrchSession.message(SessionResult.Ok(null)))
    }

    @Test fun plainTextIsRefused() = assertEquals(SessionResult.Refused("curl: (28) timeout"), OrchSession.parse("curl: (28) timeout"))

    @Test fun bodies() {
        assertEquals("{\"run\":\"a.md\"}", OrchSession.compactBody("a.md"))
        assertEquals("{\"run\":\"a.md\",\"mode\":\"handoff\"}", OrchSession.newSessionBody("a.md", NewSessionMode.HANDOFF, "ignorado"))
        assertEquals("{\"run\":\"a.md\",\"mode\":\"clean\"}", OrchSession.newSessionBody("a.md", NewSessionMode.CLEAN, "  "))
        assertEquals("{\"run\":\"a.md\",\"mode\":\"clean\",\"objective\":\"x\"}", OrchSession.newSessionBody("a.md", NewSessionMode.CLEAN, " x "))
    }

    @Test fun contextBadge() {
        assertNull(OrchSession.contextLabel(null))
        assertEquals("· 42%", OrchSession.contextLabel(41.6))
        assertFalse(OrchSession.contextAlert(69))
        assertTrue(OrchSession.contextAlert(70))
        assertFalse(OrchSession.contextAlert(null))
    }

    @Test fun sessionsAndNextDemand() {
        assertNull(OrchSession.sessionsLabel(1))
        assertEquals("3 sessões", OrchSession.sessionsLabel(3))
        assertTrue(OrchSession.showNextDemand("orchestrator", "done"))
        assertFalse(OrchSession.showNextDemand("worker", "done"))
        assertFalse(OrchSession.showNextDemand("orchestrator", "running"))
    }

    @Test fun labels() {
        assertEquals("Gerando resumo e abrindo nova sessão…", OrchSession.busyLabel(NewSessionMode.HANDOFF))
        assertEquals("Compactando…", OrchSession.busyLabel(null))
    }

    @Test fun patchClamps() = assertEquals(
        "{\"patch\":{\"rotateOnContext\":true,\"rotateThreshold\":95,\"stallAfterMinutes\":0}}",
        OrchSession.settingsPatch(RotationSettings(true, 300, -5)),
    )

    @Test fun longCallUsesTimeout() {
        val c = OrchSession.longCallCommand("/orchestrator/new-session")
        assertTrue(c.contains("--max-time 120"))
        assertTrue(c.contains("/orchestrator/new-session\""))
    }
}
