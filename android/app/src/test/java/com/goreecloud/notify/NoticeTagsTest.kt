package com.goreecloud.notify
import org.junit.Assert.*
import org.junit.Test
class NoticeTagsTest {
    @Test fun validatesBoundedTags() {
        assertEquals(listOf("backup", "family-1"), NoticeTags.parse("backup, family-1"))
        assertEquals(emptyList<String>(), NoticeTags.parse(""))
        for (bad in listOf("a,a", "a,", "a b", "a\nb", "a".repeat(33), (1..9).joinToString(",")))
            assertTrue(runCatching { NoticeTags.parse(bad) }.isFailure)
        assertEquals(listOf("ok"), NoticeTags.receive(listOf("ok", "ok", "<bad>", "")))
    }
    @Test fun searchMatchesTags() {
        val notice = Notice("a", "", "text", 3, "", "general", listOf("backup"))
        assertEquals(listOf(notice), InboxFilter.apply(listOf(notice), "BACKUP", 1))
    }
}
