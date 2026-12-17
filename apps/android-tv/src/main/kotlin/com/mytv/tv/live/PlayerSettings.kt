package com.mytv.tv.live

import android.content.Context
import com.mytv.core.model.PlaybackFacts
import com.mytv.platform.player.LivePlayer

/** 直播播放内核偏好：media3（默认）/ ijk。切换后需重启应用。 */
object PlayerSettings {
    const val MEDIA3 = "media3"
    const val IJK = "ijk"
    private const val PREFS = "mytv_player"
    private const val KEY_LIVE_CORE = "liveCore"

    fun liveCore(context: Context): String =
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LIVE_CORE, MEDIA3)
            ?.takeIf { it == MEDIA3 || it == IJK }
            ?: MEDIA3

    fun setLiveCore(
        context: Context,
        core: String,
    ) {
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LIVE_CORE, if (core == IJK) IJK else MEDIA3)
            .apply()
    }

    fun label(core: String): String = if (core == IJK) "IJK（兼容/软解）" else "Media3（默认）"

    fun createLivePlayer(
        context: Context,
        media3: LivePlayer,
        onFacts: (PlaybackFacts) -> Unit,
    ): LivePlayer = if (liveCore(context) == IJK) IjkLivePlayer(context, onFacts) else media3
}
