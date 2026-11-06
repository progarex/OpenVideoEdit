package org.libreframe.app.studio.domain.model

/**
 * The single audibility rule shared by preview, export and the UI (brief P2): a track is audible when it is not
 * muted and either no track in the project is soloed or this track is soloed itself.
 * `hidden` never matters (it only affects the picture) and `locked` only affects editing. A clip is audible on top of
 * that when `!clip.muted`; clip gain is `clip.volume * track.volume`.
 */
fun Project.isAudible(track: Track): Boolean = !track.muted && (tracks.none { it.solo } || track.solo)
