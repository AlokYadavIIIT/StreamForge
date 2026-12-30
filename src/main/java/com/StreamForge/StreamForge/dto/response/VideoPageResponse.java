package com.StreamForge.StreamForge.dto.response;

import java.util.List;

public record VideoPageResponse(
        List<VideoResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean hasNext,
        boolean hasPrevious
) {
}