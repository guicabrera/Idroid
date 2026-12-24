package com.idroid.app

import com.idroid.app.data.ChannelResult
import com.idroid.app.data.OrchPlanning
import com.idroid.app.data.PlanningResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrchPlanningTest {
    private val answer = """{"notes":[
        {"path":"p.md","name":"proj","kind":"Project","status":"inprogress"},
        {"path":"e.md","name":"ep","kind":"Epic","status":"todo","project":"proj"},
        {"path":"t1.md","name":"t1","kind":"Task","status":"done","epic":"ep","project":"proj"},
        {"path":"t2.md","name":"t2","kind":"Task","status":"todo","epic":"ep"},
        {"path":"t3.md","name":"t3","kind":"Task","status":"todo"}],
        "agents":[{"path":"r.md","title":"A","status":"running","task":"t2"}]}""".lines().joinToString("") { it.trim() }

    @Test fun treeNestsProjectEpicTask() {
        val d = (OrchPlanning.parsePlanning(answer) as PlanningResult.Ok).data
        val tree = OrchPlanning.buildTree(d.notes)
        assertEquals(listOf("proj", "t3"), tree.map { it.note.name })
        val epic = tree[0].children.single()
        assertEquals(listOf("t1", "t2"), epic.children.map { it.note.name })
        assertEquals(1, epic.done); assertEquals(2, epic.total)
        assertEquals("A", OrchPlanning.agentsOf(epic.children[1].note, d.agents).single().title)
    }

    @Test fun outdatedBridgeGivesActionableMessage() {
        val r = OrchPlanning.parsePlanning("""{"error":"501: recarregue o Obsidian do Mac (Cmd+R)"}""") as PlanningResult.Failed
        assertEquals(OrchPlanning.OUTDATED_MESSAGE, r.message)
    }

    @Test fun assignParsesOkAndError() {
        assertNull(OrchPlanning.parseAssign("""{"ok":true,"id":"x"}"""))
        assertEquals("ocupado", OrchPlanning.parseAssign("""{"error":"ocupado"}"""))
        assertTrue(OrchPlanning.assignBody("t.md", "r.md", true).contains("\"high\""))
    }

    @Test fun channelParses() {
        val r = OrchPlanning.parseChannel("""{"devices":[{"device":"a","updatedAt":5,"online":true}],"agents":[{"run":"r","title":"T","status":"running","doing":"","device":"a","online":true}],"tasks":[],"locks":[],"messages":[{"id":"m","at":1,"from":"x","to":"all","text":"oi"}]}""")
        val d = (r as ChannelResult.Ok).data
        assertEquals("T", d.agents.single().title); assertEquals("oi", d.messages.single().text)
    }
}
