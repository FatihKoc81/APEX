package com.apex.app

internal const val MAX_SELECTED_MEDIA = 20
private const val MAX_REQUEST_PARTS = 40 // Both Render and the Cloudflare fallback accept 40 parts.
private const val MAX_FRAMES_PER_VIDEO = 24

/** Reserve one part per non-video attachment and divide the rest evenly among videos. */
internal fun attachmentPartBudgets(isVideo: List<Boolean>): List<Int> {
    require(isVideo.size <= MAX_REQUEST_PARTS)
    val videos = isVideo.count { it }
    if (videos == 0) return List(isVideo.size) { 1 }
    val available = MAX_REQUEST_PARTS - (isVideo.size - videos)
    val frames = available / videos
    val remainder = available % videos
    var videoIndex = 0
    return isVideo.map { video ->
        if (!video) 1
        else minOf(MAX_FRAMES_PER_VIDEO, frames + if (videoIndex++ < remainder) 1 else 0)
    }
}
