package com.StreamForge.StreamForge.dto.response;

import com.StreamForge.StreamForge.enums.VideoStatus;

import java.time.Instant;
import java.util.UUID;

public record VideoResponse(

        UUID id,
        String title,
        String description,
        Long fileSize,
        Long duration,
        Integer width,
        Integer height,
        String videoCodec,
        VideoStatus status,
        String playbackUrl,
        String thumbnailUrl,
        Instant createdAt,
        Instant updatedAt

) {
}