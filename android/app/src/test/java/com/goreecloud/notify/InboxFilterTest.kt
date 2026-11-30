package com.goreecloud.notify

import org.junit.Assert.assertEquals
import org.junit.Test

class InboxFilterTest {
    private val messages = listOf(
        Notice("a", "Garden", "Water the plants", 2, ""),
        Notice("b", "Backup", "GARDEN photos saved", 5, ""),
        Notice("c", "Calendar", "Family reminder", 3, "")
    )
    @Test fun filtersTitleBodyAndPriorityWithoutChangingOrder() {
        assertEquals(listOf("a", "b"), InboxFilter.apply(messages, " garden ", 1).map { it.id })
        assertEquals(listOf("b"), InboxFilter.apply(messages, "garden", 3).map { it.id })
        assertEquals(listOf("b", "c"), InboxFilter.apply(messages, "", 3).map { it.id })
        assertEquals(messages, InboxFilter.apply(messages, " ", 1))
        assertEquals(emptyList<Notice>(), InboxFilter.apply(messages, "missing", 1))
    }
}
