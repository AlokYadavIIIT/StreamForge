package com.StreamForge.StreamForge.mapper;

import com.StreamForge.StreamForge.dto.response.VideoResponse;
import com.StreamForge.StreamForge.entity.Video;
import com.StreamForge.StreamForge.enums.VideoStatus;

public final class VideoMapper {

    private VideoMapper() {
    }

    public static VideoResponse toResponse(Video video) {

        boolean isReady =
                video.getStatus() == VideoStatus.READY;

        String playbackUrl = isReady
                ? "/api/videos/" + video.getId() + "/hls/index.m3u8"
                : null;

        String thumbnailKey = video.getThumbnailKey();

        String thumbnailUrl =
                isReady
                        && thumbnailKey != null
                        && !thumbnailKey.isBlank()

                        ? "/api/videos/" + video.getId() + "/thumbnail"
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
                thumbnailUrl,
                video.getCreatedAt(),
                video.getUpdatedAt()
        );
    }
}