package app.omnicria

import app.omnicria.ai.AgentPrompt
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentPromptTest {
    @Test
    fun codingAgentMustPlanReviewAndAvoidInventedTestClaims() {
        val system = AgentPrompt.system(emptyList())
        assertTrue(system.contains("Planeje antes de responder"))
        assertTrue(system.contains("Revise a solução"))
        assertTrue(system.contains("Não invente resultados de execução"))
        assertTrue(system.contains("objeto JSON válido"))
    }

    @Test
    fun reviewerIsRequiredToApproveOrDescribeFindings() {
        val review = AgentPrompt.review("rascunho")
        assertTrue(review.contains("approved"))
        assertTrue(review.contains("requiredChanges"))
    }

    @Test
    fun historyAndRepairBudgetsAreBounded() {
        assertTrue(AgentPrompt.MAX_HISTORY_MESSAGES in 1..20)
        assertTrue(AgentPrompt.MAX_REVIEW_ROUNDS in 0..2)
    }
}
