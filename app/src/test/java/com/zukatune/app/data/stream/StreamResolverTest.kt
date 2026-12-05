package com.zukatune.app.data.stream

import com.zukatune.app.model.AudioQuality
import org.junit.Assert.assertEquals
import org.junit.Test

class StreamResolverTest {

    @Test
    fun `picks audio format matching LOW, MEDIUM, and HIGH quality preferences`() {
        val candidates = listOf(
            StreamResolver.AudioCandidate(139, "u1", "audio/mp4", "audio/mp4; codecs=\"mp4a.40.5\"", 49_000, 1_200_000),
            StreamResolver.AudioCandidate(249, "u2", "audio/webm", "audio/webm; codecs=\"opus\"", 56_000, 1_300_000),
            StreamResolver.AudioCandidate(140, "u3", "audio/mp4", "audio/mp4; codecs=\"mp4a.40.2\"", 130_000, 3_200_000),
            StreamResolver.AudioCandidate(251, "u4", "audio/webm", "audio/webm; codecs=\"opus\"", 143_000, 3_400_000)
        )

        assertEquals(249, StreamResolver.pickBestAudioFormat(candidates, AudioQuality.LOW)?.itag)
        assertEquals(140, StreamResolver.pickBestAudioFormat(candidates, AudioQuality.MEDIUM)?.itag)
        assertEquals(251, StreamResolver.pickBestAudioFormat(candidates, AudioQuality.HIGH)?.itag)
    }

    @Test
    fun `extracts expire epoch seconds from googlevideo URL`() {
        val url = "https://rr1---sn.googlevideo.com/videoplayback?expire=1799999999&itag=251&mime=audio%2Fwebm"
        assertEquals(1799999999L, StreamResolver.extractExpireParam(url))
    }
}
