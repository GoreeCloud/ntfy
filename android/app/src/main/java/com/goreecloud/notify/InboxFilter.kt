package com.goreecloud.notify

internal object InboxFilter {
    fun apply(messages: List<Notice>, query: String, minimumPriority: Int): List<Notice> {
        require(minimumPriority in 1..5)
        val term = query.trim()
        return messages.filter {
            it.priority >= minimumPriority &&
                (term.isEmpty() || it.title.contains(term, ignoreCase = true) ||
                    it.body.contains(term, ignoreCase = true) || it.topic.contains(term.removePrefix("#"), ignoreCase = true) && term != "#" || it.tags.any { tag -> tag.contains(term, ignoreCase = true) })
        }
    }
}
