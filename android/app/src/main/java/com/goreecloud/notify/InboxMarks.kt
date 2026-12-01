package com.goreecloud.notify

// Marks belong only to the current bounded in-memory inbox.
internal data class InboxMarks(val read: Set<String> = emptySet(), val starred: Set<String> = emptySet()) {
    fun retain(messages: List<Notice>): InboxMarks {
        val keys = messages.map(::key).toSet()
        return InboxMarks(read.intersect(keys), starred.intersect(keys))
    }
    fun markRead(notice: Notice) = copy(read = read + key(notice))
    fun toggleRead(notice: Notice) = copy(read = toggle(read, key(notice)))
    fun toggleStar(notice: Notice) = copy(starred = toggle(starred, key(notice)))
    fun markAll(messages: List<Notice>) = copy(read = messages.map(::key).toSet())
    fun filter(messages: List<Notice>, mode: String) = messages.filter {
        when (mode) {
            "Unread" -> key(it) !in read
            "Starred" -> key(it) in starred
            else -> true
        }
    }
    companion object {
        fun key(notice: Notice) = notice.topic + ":" + notice.id
        private fun toggle(values: Set<String>, key: String) = if (key in values) values - key else values + key
    }
}
