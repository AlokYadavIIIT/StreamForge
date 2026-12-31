package com.StreamForge.StreamForge.mapper;

import com.StreamForge.StreamForge.entity.Video;
import com.StreamForge.StreamForge.dto.response.VideoResponse;
import com.StreamForge.StreamForge.enums.VideoStatus;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VideoMapperTests {

    @Test
    void shouldMapNewVideo() {

        Video video = new Video(
                "College Vlog",
                "College memories",
                "video.mp4",
                UUID.randomUUID() + ".mp4"
        );

        VideoResponse response = VideoMapper.toResponse(video);

        assertEquals(video.getId(), response.id());
        assertEquals("College Vlog", response.title());
        assertEquals("College memories", response.description());
        assertEquals(VideoStatus.UPLOADING, response.status());
        assertNull(response.playbackUrl());
    }

    @Test
    void shouldGeneratePlaybackUrlForReadyVideo() {

        UUID id = UUID.randomUUID();

        Video video = mock(Video.class);

        when(video.getId()).thenReturn(id);
        when(video.getStatus()).thenReturn(VideoStatus.READY);

        VideoResponse response = VideoMapper.toResponse(video);

        assertEquals(
                "/api/videos/" + id + "/hls/index.m3u8",
                response.playbackUrl()
        );
    }
}