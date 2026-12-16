package com.mytv.tv.ui

enum class NavSection(
    val id: String,
    val title: String,
) {
    LIVE("nav.live", "直播"),
    EPG("nav.epg", "节目单"),
    VOD("nav.vod", "影视"),
    PLUGINS("nav.plugins", "插件"),
    SETTINGS("nav.settings", "设置"),
}
