package com.idroid.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrchTasksTest {
    private fun t(id: String, parent: String? = null, state: String = "pendente", priority: String = "normal", at: String = "2026-12-24 10:00") =
        OrchTask(id, "run.md", "Você", priority, "tarefa $id", at, state, parent)

    @Test fun parsesTasks() {
        val r = OrchTasks.parseTasks("""{"tasks":[{"id":"a","owner":"r.md","from":"Ana","priority":"high","task":"x","at":"t","state":"andamento","parent":null},{"owner":"sem id"}]}""")
        val ok = r as TasksResult.Ok
        assertEquals(1, ok.tasks.size)
        assertEquals("andamento", ok.tasks[0].state)
        assertNull(ok.tasks[0].parent)
    }

    @Test fun tasksErrors() {
        assertEquals(TasksResult.Outdated, OrchTasks.parseTasks("""{"error":"501: recarregue o Obsidian do Mac (Cmd+R)"}"""))
        assertEquals(TasksResult.Failed("boom"), OrchTasks.parseTasks("""{"error":"boom"}"""))
        assertEquals(TasksResult.Outdated, OrchTasks.parseTasks("404 page not found"))
    }

    @Test fun actionResults() {
        assertEquals(TaskActionResult.Ok(null), OrchTasks.parseAction("""{"ok":true}"""))
        assertEquals(TaskActionResult.Ok("Agents/Summaries/s.md"), OrchTasks.parseAction("""{"ok":true,"summaryPath":"Agents/Summaries/s.md"}"""))
        assertEquals(TaskActionResult.OpenChildren(2), OrchTasks.parseAction("""{"error":"Há 2","open":2}"""))
        assertEquals(TaskActionResult.Refused("A tarefa não está mais pendente."), OrchTasks.parseAction("""{"error":"A tarefa não está mais pendente."}"""))
        assertEquals(TaskActionResult.Outdated, OrchTasks.parseAction("""{"error":"501: recarregue"}"""))
        assertTrue(OrchTasks.message(TaskActionResult.Outdated)!!.contains("atualize"))
    }

    @Test fun treeNestsAggregatesAndOrders() {
        val tree = OrchTasks.buildTree(
            listOf(
                t("m", at = "2026-12-24 09:00"),
                t("f1", parent = "m", state = "feita"),
                t("f2", parent = "m"),
                t("f3", parent = "m", state = "cancelada"),
                t("urgente", priority = "high", at = "2026-12-24 11:00"),
                t("orfa", parent = "inexistente", priority = "low"),
            ),
        )
        assertEquals(listOf("urgente", "m", "orfa"), tree.map { it.task.id })
        val m = tree[1]
        assertEquals(3, m.children.size)
        assertEquals(1, m.done)
        assertEquals(3, m.total) // mãe + f1 + f2; cancelada não conta
    }

    @Test fun cycleDoesNotLoop() {
        val tree = OrchTasks.buildTree(listOf(t("a", parent = "b"), t("b", parent = "a")))
        assertTrue(tree.isEmpty()) // sem raiz: nada a mostrar, mas sem travar
    }

    @Test fun bodies() {
        assertEquals("""{"target":"r.md","task":"x","priority":"high","parent":"p"}""", OrchTasks.queueBody("r.md", "x", "high", "p"))
        assertEquals("""{"target":"r.md","task":"x","priority":"low"}""", OrchTasks.queueBody("r.md", "x", "low", " "))
        assertEquals("""{"run":"r","id":"i","direction":"down"}""", OrchTasks.moveBody("r", "i", false))
        assertEquals("""{"run":"r","id":"i","force":true}""", OrchTasks.closeBody("r", "i", true))
        assertEquals("""{"run":"r","id":"i"}""", OrchTasks.closeBody("r", "i", false))
    }
}
