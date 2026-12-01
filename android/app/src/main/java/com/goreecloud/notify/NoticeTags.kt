package com.goreecloud.notify

internal object NoticeTags {
    private val pattern = Regex("^[A-Za-z0-9_-]{1,32}$")
    fun parse(value: String): List<String> {
        require(value.length <= 263)
        if (value.isBlank()) return emptyList()
        val tags = value.split(',').map { it.trim() }
        require(tags.size <= 8 && tags.all { pattern.matches(it) } && tags.distinct().size == tags.size)
        return tags
    }
    fun receive(values: List<String>): List<String> =
        values.take(32).filter { pattern.matches(it) }.distinct().take(8)
}
