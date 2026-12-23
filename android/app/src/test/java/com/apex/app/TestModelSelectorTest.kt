package com.apex.app

import org.junit.Assert.*
import org.junit.Test

class TestModelSelectorTest {
    @Test fun `normal model labels never imply configuration`() {
        val groq = PlayProvider("groq", "Groq", true, "fixture-groq")
        val suppliedPrivate = PlayProvider("kimi", "Private", true, "secret-fixture")
        val list = testProviderCatalog(listOf(groq, suppliedPrivate))
        assertEquals(listOf("kimi", "amazon_ergo", "openai", "deepseek_v41", "muse_ember", "groq"), list.map { it.id })
        assertEquals(listOf("groq"), list.filter { it.configured }.map { it.id })
        assertEquals(groq, selectReadyProvider(list, "auto"))
        assertEquals(groq, selectReadyProvider(list, "groq"))
        assertNull(selectReadyProvider(list, "kimi"))
        assertNull(selectReadyProvider(testProviderCatalog(emptyList()), "auto"))
    }
}
