package com.goreecloud.notify

import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class InboxPresentationTest {
    @Test fun datesUseLocalCalendarAndHandleMalformedValues() {
        val zone = ZoneId.of("America/Chicago")
        val today = LocalDate.of(2026,12,1)
        assertEquals("Yesterday", InboxPresentation.day("2026-12-01T01:00:00Z",zone,today,Locale.US))
        assertEquals("Today", InboxPresentation.day("2026-12-01T13:15:03Z",zone,today,Locale.US))
        assertEquals("7:15 AM", InboxPresentation.time("2026-12-01T13:15:03Z",zone,Locale.US).replace('\u202f', ' ').replace('\u00a0', ' '))
        assertEquals("Unknown date", InboxPresentation.day("bad",zone,today,Locale.US))
        assertEquals("", InboxPresentation.time("bad",zone,Locale.US))
    }
    @Test fun topicInitialsAndPriorityAreStable() {
        assertEquals("GA",InboxPresentation.initials("goreecloud-alerts"))
        assertEquals("#",InboxPresentation.initials("--"))
        assertEquals("Urgent",InboxPresentation.priority(5))
    }
    @Test fun allFivePriorityLabelsMatchTheProtocol() {
        assertEquals(listOf("Minimum", "Low", "Normal", "High", "Urgent"),
            (1..5).map(InboxPresentation::priority))
    }
    @Test fun openingNoticeIsIdempotentAndSearchMatchesTopic() {
        val a = Notice("same","Title","Body",3,"","goreecloud-alerts")
        val b = a.copy(topic="general")
        val marks = InboxMarks().markRead(a).markRead(a)
        assertEquals(listOf(b),marks.filter(listOf(a,b),"Unread"))
        assertEquals(listOf(a),InboxFilter.apply(listOf(a,b),"#goreecloud",1))
        assertEquals(emptyList<Notice>(),InboxFilter.apply(listOf(a,b),"#",1))
    }
}
