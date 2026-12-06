package com.idroid.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrchModelsTest {
    @Test fun parsesModels() {
        val r = OrchModels.parseModels("""{"models":[{"id":"opus","name":"Opus 5.5","backendId":"anthropic"},{"id":"x"},{"name":"sem id"},{"id":"opus","name":"dup"}]}""")
        val list = (r as ModelsResult.Available).models
        assertEquals(listOf("opus", "x"), list.map { it.id })
        assertEquals("x", list[1].name)
        assertEquals("anthropic", list[0].backendId)
        assertEquals("Opus 5.5", OrchModels.modelLabel("opus", list))
        assertEquals("zzz", OrchModels.modelLabel("zzz", list))
        assertEquals("padrão", OrchModels.modelLabel(null, list))
    }

    @Test fun oldBridgeModelsUnavailable() {
        assertTrue(OrchModels.parseModels("Not Found") is ModelsResult.Unavailable)
        assertEquals("nope", (OrchModels.parseModels("""{"error":"nope"}""") as ModelsResult.Unavailable).reason)
    }

    @Test fun roleFieldsAndPrefill() {
        val lib = OrchLibrary.parseLibrary("""{"items":[{"kind":"role","name":"Revisor","tools":["read","grep"],"canSpawn":false,"teammate":"revisor","model":"opus"},{"kind":"role","name":"Livre","tools":[{"name":"bash"}],"teammate":" "}]}""") as LibraryResult.Available
        val rev = lib.roles.first { it.name == "Revisor" }
        assertEquals(RolePrefill("revisor", "opus"), OrchModels.prefill(rev))
        assertEquals(listOf("read", "grep"), OrchModels.tools(rev))
        assertEquals(false, rev.canSpawn)
        val livre = lib.roles.first { it.name == "Livre" }
        assertEquals(RolePrefill(null, null), OrchModels.prefill(livre))
        assertEquals(listOf("bash"), OrchModels.tools(livre))
        assertEquals(RolePrefill(null, null), OrchModels.prefill(null))
        assertEquals(emptyList<String>(), OrchModels.tools(LibraryItem("role", "x")))
    }

    @Test fun livenessLabels() {
        fun l(lv: String?, st: String = "running", w: List<String> = emptyList()) = OrchLiveness.label(st, null, lv, w)
        assertEquals("trabalhando", l("working"))
        assertEquals("ocioso", l("idle"))
        assertEquals("aguardando 2 sub-chats", l("waiting", "waiting", listOf("a", "b")))
        assertEquals("aguardando 1 sub-chat", l("waiting", w = listOf("a")))
        assertEquals("travado", l("stalled"))
        assertEquals("sem sessão", l("no-session"))
        assertEquals("não iniciado", l("not-started", "queued"))
        assertEquals("rodando", l(null))
        assertEquals("aguardando", l(null, "waiting"))
        assertEquals("concluído", l("idle", "done"))
        assertEquals("aguardando você", l("idle", "needs-input"))
        assertEquals("pede permissão", OrchLiveness.label("running", "awaiting_permission", "working", emptyList()))
        assertEquals("stalled", OrchLiveness.tone("running", null, "stalled"))
        assertEquals("busy", OrchLiveness.tone("running", "running", null))
        assertEquals("idle", OrchLiveness.tone("running", "running", "idle"))
    }

    @Test fun pendingAndWaitingDetail() {
        assertNull(OrchLiveness.pendingLabel(0))
        assertNull(OrchLiveness.pendingLabel(null))
        assertEquals("1 msg pendente", OrchLiveness.pendingLabel(1))
        assertEquals("3 msgs pendentes", OrchLiveness.pendingLabel(3))
        assertEquals("aguarda: A, B", OrchLiveness.waitingDetail(listOf("Agents/Runs/A.md", "[[B]]")))
        assertNull(OrchLiveness.waitingDetail(emptyList()))
    }
}
