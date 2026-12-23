package uz.kidzone.app.kidzo

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class KidzoAgentTest {

    private fun cardTitle(lang: String): String = runBlocking {
        val filter = ContentFilter(
            """{"stories":[{"id":"story-001","emoji":"🦁","category":"animals",
               "title":{"uz":"Sher va Sichqon","ru":"Лев и Мышь","en":"Lion and Mouse"}}]}""",
        )
        val agent = KidzoAgent.createStatic(filter) { it() }
        agent.requestRecommendations(lang)
        withTimeout(5_000) { agent.cards.first { it.isNotEmpty() } }.single().displayText
    }

    @Test
    fun storyCards_useTheChosenLanguage() {
        assertEquals("Lion and Mouse", cardTitle("en"))
        assertEquals("Лев и Мышь", cardTitle("ru"))
        assertEquals("Sher va Sichqon", cardTitle("uz"))
    }
}
