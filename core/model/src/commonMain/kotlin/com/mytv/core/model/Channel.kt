package com.mytv.core.model

@JvmInline
value class ChannelId(val value: String)

@JvmInline
value class LineId(val value: String)

enum class Category { LIVE, MOVIE, SERIES, ANIME, OTHER }

data class Channel(
    val id: ChannelId,
    val name: String,
    val logoUrl: String? = null,
    val group: String? = null,
    val number: Int? = null,
    val category: Category = Category.LIVE,
    val lines: List<Line> = emptyList(),
)
