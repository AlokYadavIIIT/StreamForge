package com.StreamForge.StreamForge.mapper;

import com.StreamForge.StreamForge.dto.response.VideoResponse;
import com.StreamForge.StreamForge.entity.Video;
import com.StreamForge.StreamForge.enums.VideoStatus;

public final class VideoMapper {

    private VideoMapper() {
    }

    public static VideoResponse toResponse(Video video) {

        String playbackUrl = video.getStatus() == VideoStatus.READY
                ? "/api/videos/" + video.getId() + "/hls/index.m3u8"
                : null;

        return new VideoResponse(
                video.getId(),
                video.getTitle(),
                video.getDescription(),
                video.getFileSize(),
                video.getDuration(),
                video.getWidth(),
                video.getHeight(),
                video.getVideoCodec(),
                video.getStatus(),
                playbackUrl,
                video.getCreatedAt(),
                video.getUpdatedAt()
        );
    }
}