package app.omnicria

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.omnicria.ai.WorkspaceToolbox
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WorkspaceToolboxTest {

    @Test
    fun writesReadsListsAndSearchesFiles() {
        val workspace = WorkspaceToolbox()
        val write = workspace.handle(
            JSONObject()
                .put("tool", "write_file")
                .put("path", "src/Main.kt")
                .put("content", "package sample\nfun main() = println(\"hello\")")
                .put("purpose", "entry point")
                .toString()
        )
        assertTrue(write.observation.startsWith("Arquivo salvo:"))

        val list = workspace.handle(JSONObject().put("tool", "list_files").toString())
        assertTrue(list.observation.contains("src/Main.kt"))

        val read = workspace.handle(
            JSONObject().put("tool", "read_file").put("path", "src/Main.kt").toString()
        )
        assertTrue(read.observation.contains("fun main()"))

        val search = workspace.handle(
            JSONObject().put("tool", "search_files").put("query", "println").toString()
        )
        assertTrue(search.observation.contains("src/Main.kt:2"))
    }

    @Test
    fun rejectsPathTraversal() {
        val workspace = WorkspaceToolbox()
        val result = workspace.handle(
            JSONObject()
                .put("tool", "write_file")
                .put("path", "../outside.txt")
                .put("content", "not allowed")
                .toString()
        )
        assertTrue(result.observation.contains("rejeitada"))
        assertTrue(workspace.snapshot().isEmpty())
    }

    @Test
    fun inspectionDoesNotClaimToCompileOrRunCode() {
        val workspace = WorkspaceToolbox()
        workspace.handle(
            JSONObject()
                .put("tool", "write_file")
                .put("path", "src/App.kt")
                .put("content", "fun main() { /* TODO */ }")
                .toString()
        )
        val inspection = workspace.handle(JSONObject().put("tool", "inspect_workspace").toString())
        assertTrue(inspection.observation.contains("inspeção estática"))
        assertFalse(inspection.observation.contains("compilado com sucesso"))
    }

    @Test
    fun finishReturnsStructuredMetadata() {
        val workspace = WorkspaceToolbox()
        val result = workspace.handle(
            JSONObject()
                .put("tool", "finish")
                .put("answer", "Concluído")
                .put("projectName", "Exemplo")
                .put("tests", org.json.JSONArray().put("Verificar inicialização"))
                .toString()
        )
        assertTrue(result.recognized)
        assertTrue(result.finished)
        assertTrue(result.answer.contains("Concluído"))
        assertTrue(result.tests.single().contains("inicialização"))
    }
}
