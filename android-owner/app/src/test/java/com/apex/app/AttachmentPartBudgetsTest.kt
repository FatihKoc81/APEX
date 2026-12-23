package com.apex.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentPartBudgetsTest {
    @Test fun preservesSingleVideoAndPhotoBehavior() {
        assertEquals(emptyList<Int>(), attachmentPartBudgets(emptyList()))
        assertEquals(listOf(1), attachmentPartBudgets(listOf(false)))
        assertEquals(listOf(24), attachmentPartBudgets(listOf(true)))
    }

    @Test fun fitsTwentyPhotosOrTwentyVideos() {
        assertEquals(List(20) { 1 }, attachmentPartBudgets(List(MAX_SELECTED_MEDIA) { false }))
        assertEquals(List(20) { 2 }, attachmentPartBudgets(List(MAX_SELECTED_MEDIA) { true }))
    }

    @Test fun preservesOrderAndAPlaceForEachMixedAttachment() {
        val mixed = List(20) { it % 3 == 1 }
        val budgets = attachmentPartBudgets(mixed)
        assertEquals(listOf(1, 4, 1, 1, 4, 1, 1, 4, 1, 1, 4, 1, 1, 4, 1, 1, 4, 1, 1, 3), budgets)
        assertEquals(40, budgets.sum())
    }

    @Test fun neverExceedsTheServerBudgetForAllowedSelections() {
        for (size in 0..MAX_SELECTED_MEDIA) {
            for (videos in 0..size) {
                val budgets = attachmentPartBudgets(List(size) { it < videos })
                assertEquals(size, budgets.size)
                assertTrue(budgets.sum() <= 40)
                assertTrue(budgets.all { it in 1..24 })
            }
        }
    }
}
