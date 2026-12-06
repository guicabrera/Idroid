package com.idroid.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrchHibernateTest {
    @Test fun okAnswer() = assertEquals(HibernateResult.Ok, OrchHibernate.parse("{\"ok\":true}"))

    @Test fun okAfterNoise() = assertEquals(HibernateResult.Ok, OrchHibernate.parse("warming\n{\"ok\":true}\n"))

    @Test fun conflictShowsMessage() =
        assertEquals(HibernateResult.Refused("chat rodando"), OrchHibernate.parse("{\"error\":\"chat rodando\"}"))

    @Test fun notImplementedIsOutdated() =
        assertEquals(HibernateResult.Outdated, OrchHibernate.parse("{\"error\":\"not implemented\"}"))

    @Test fun oldBridgeNotFoundIsOutdated() {
        assertEquals(HibernateResult.Outdated, OrchHibernate.parse("{\"error\":\"not found\"}"))
        assertEquals(HibernateResult.Outdated, OrchHibernate.parse("404 page not found"))
    }

    @Test fun messages() {
        assertNull(OrchHibernate.message(HibernateResult.Ok))
        assertTrue(OrchHibernate.message(HibernateResult.Outdated)!!.contains("atualize o plugin"))
    }

    @Test fun bodyHasRun() = assertEquals("{\"run\":\"Agents/Runs/a.md\"}", OrchHibernate.body("Agents/Runs/a.md"))

    @Test fun patchClampsAndKeepsZero() {
        val patch = OrchHibernate.settingsPatch(MemorySettings(0, 0, true, 200, 9999))
        assertEquals(
            "{\"patch\":{\"hibernateAfterMinutes\":0,\"maxLiveChats\":1,\"autoCompact\":true,\"compactThreshold\":95,\"autoArchiveDays\":365}}",
            patch,
        )
    }

    @Test fun parseIntFallback() {
        assertEquals(7, OrchHibernate.parseInt(" 7 ", 1))
        assertEquals(1, OrchHibernate.parseInt("", 1))
    }
}
