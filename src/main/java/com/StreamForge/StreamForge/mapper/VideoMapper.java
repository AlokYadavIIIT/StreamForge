package com.StreamForge.StreamForge.mapper;

import com.StreamForge.StreamForge.dto.response.VideoResponse;
import com.StreamForge.StreamForge.entity.Video;
import com.StreamForge.StreamForge.enums.VideoStatus;

public final class VideoMapper {

    private VideoMapper() {
    }

    public static VideoResponse toResponse(Video video) {

        String playbackUrl = null;

        if (video.getStatus() == VideoStatus.READY) {
            playbackUrl = "/videos/"
                    + video.getId()
                    + "/stream";
        }

        return new VideoResponse(
                video.getId(),
                video.getTitle(),
                video.getDescription(),
                video.getFileSize(),
                video.getDuration(),
                video.getStatus(),
                playbackUrl,
                video.getCreatedAt(),
                video.getUpdatedAt()
        );
    }
}