package com.goreecloud.notify

import org.junit.Assert.*
import org.junit.Test

class InboxMarksTest {
    private val a = Notice("same", "", "A", 3, "", "alpha")
    private val b = Notice("same", "", "B", 3, "", "beta")
    @Test fun marksAreTopicScopedAndIndependent() {
        val marks = InboxMarks().toggleRead(a).toggleStar(b)
        assertEquals(listOf(b), marks.filter(listOf(a,b), "Unread"))
        assertEquals(listOf(b), marks.filter(listOf(a,b), "Starred"))
        assertEquals(listOf(a,b), marks.toggleRead(a).filter(listOf(a,b), "Unread"))
        assertTrue(marks.toggleStar(b).starred.isEmpty())
    }
    @Test fun evictedMessagesLoseMarksAndMarkAllIsBounded() {
        val marks = InboxMarks().toggleStar(a).markAll(listOf(a,b)).retain(listOf(b))
        assertEquals(setOf("beta:same"), marks.read)
        assertTrue(marks.starred.isEmpty())
        assertTrue(marks.filter(listOf(b), "Unread").isEmpty())
        assertEquals(listOf(b), InboxMarks().filter(listOf(b), "Unread"))
    }
}
