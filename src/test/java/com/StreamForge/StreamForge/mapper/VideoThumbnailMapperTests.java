package com.StreamForge.StreamForge.mapper;

import com.StreamForge.StreamForge.entity.Video;
import com.StreamForge.StreamForge.enums.VideoStatus;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VideoThumbnailMapperTests {

    @Test
    void shouldGenerateThumbnailUrlForReadyVideo() {

        UUID id = UUID.randomUUID();

        Video video = mock(Video.class);

        when(video.getId()).thenReturn(id);

        when(video.getStatus())
                .thenReturn(VideoStatus.READY);

        when(video.getThumbnailKey())
                .thenReturn(
                        id + "/" + UUID.randomUUID()
                                + "/thumbnail.jpg"
                );

        var response = VideoMapper.toResponse(video);

        assertEquals(
                "/api/videos/" + id + "/thumbnail",
                response.thumbnailUrl()
        );
    }

    @Test
    void shouldReturnNullWhenThumbnailIsUnavailable() {

        Video video = mock(Video.class);

        when(video.getStatus())
                .thenReturn(VideoStatus.READY);

        when(video.getThumbnailKey())
                .thenReturn(null);

        assertNull(
                VideoMapper.toResponse(video).thumbnailUrl()
        );
    }

    @Test
    void shouldReturnNullWhenVideoIsProcessing() {

        Video video = mock(Video.class);

        when(video.getStatus())
                .thenReturn(VideoStatus.PROCESSING);

        when(video.getThumbnailKey())
                .thenReturn("thumbnail.jpg");

        assertNull(
                VideoMapper.toResponse(video).thumbnailUrl()
        );
    }
}