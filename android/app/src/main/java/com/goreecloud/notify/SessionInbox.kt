package com.goreecloud.notify

// The in-memory inbox may outlive an individual subscription collector.
// A replay already present in that inbox must not become a second row or alert.
internal object SessionInbox {
    fun append(current: List<Notice>, notice: Notice): List<Notice>? {
        if (current.any { InboxMarks.key(it) == InboxMarks.key(notice) }) return null
        return (listOf(notice) + current).sortedByDescending { it.createdAt }.take(50)
    }
}
