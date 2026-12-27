package com.parejaplay.ui

import com.parejaplay.R

/** Iconos (cada uno son dos capas: contorno + relleno lavanda desplazado). */
enum class Ic(val ink: Int, val fill: Int?) {
    MIC(R.drawable.ic_mic_ink, R.drawable.ic_mic_fill),
    CAMERA(R.drawable.ic_camera_ink, R.drawable.ic_camera_fill),
    CHAT(R.drawable.ic_chat_ink, R.drawable.ic_chat_fill),
    PAUSE(R.drawable.ic_pause_ink, R.drawable.ic_pause_fill),
    PLAY(R.drawable.ic_play_ink, R.drawable.ic_play_fill),
    WINDOW(R.drawable.ic_window_ink, R.drawable.ic_window_fill),
    CLOSE(R.drawable.ic_close_ink, R.drawable.ic_close_fill),
    KEY(R.drawable.ic_key_ink, R.drawable.ic_key_fill),
    CLAPPER(R.drawable.ic_clapper_ink, R.drawable.ic_clapper_fill),
    CAT(R.drawable.ic_cat_ink, R.drawable.ic_cat_fill),
    BLOCK(R.drawable.ic_block_ink, R.drawable.ic_block_fill),
    HEART(R.drawable.ic_heart_ink, R.drawable.ic_heart_fill),
    SEND(R.drawable.ic_send_ink, R.drawable.ic_send_fill),
    BOOKMARK(R.drawable.ic_bookmark_ink, R.drawable.ic_bookmark_fill),
    LOGO(R.drawable.ic_logo_ink, R.drawable.ic_logo_fill),
    SUN(R.drawable.ic_sun_ink, R.drawable.ic_sun_fill),
    MOON(R.drawable.ic_moon_ink, R.drawable.ic_moon_fill),
    SHARE(R.drawable.ic_share_ink, R.drawable.ic_share_fill),
    SLASH(R.drawable.ic_slash_ink, null),
    GRIP(R.drawable.ic_grip_ink, null)
}
