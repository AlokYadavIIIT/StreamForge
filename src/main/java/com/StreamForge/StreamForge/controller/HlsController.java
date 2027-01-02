package com.StreamForge.StreamForge.controller;

import com.StreamForge.StreamForge.service.HlsService;

import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/videos/{videoId}/hls")
public class HlsController {

    private final HlsService hlsService;

    private static final MediaType PLAYLIST_TYPE =
            MediaType.parseMediaType(
                    "application/vnd.apple.mpegurl"
            );

    private static final MediaType SEGMENT_TYPE =
            MediaType.parseMediaType("video/mp2t");

    public HlsController(HlsService hlsService) {
        this.hlsService = hlsService;
    }

    // Master playlist or legacy media playlist.

    @GetMapping("/index.m3u8")
    public ResponseEntity<Resource> getPlaylist(
            @PathVariable("videoId") UUID videoId
    ) {

        return buildResponse(
                hlsService.loadPlaylist(videoId),
                PLAYLIST_TYPE
        );
    }

    // Legacy segment endpoint.

    @GetMapping("/{segmentName}")
    public ResponseEntity<Resource> getSegment(
            @PathVariable("videoId") UUID videoId,
            @PathVariable("segmentName") String segmentName
    ) {

        return buildResponse(
                hlsService.loadSegment(videoId, segmentName),
                SEGMENT_TYPE
        );
    }

    // Resolution-specific media playlist.

    @GetMapping("/{rendition}/index.m3u8")
    public ResponseEntity<Resource> getRenditionPlaylist(
            @PathVariable("videoId") UUID videoId,
            @PathVariable("rendition") String rendition
    ) {

        return buildResponse(
                hlsService.loadRenditionPlaylist(
                        videoId,
                        rendition
                ),
                PLAYLIST_TYPE
        );
    }

    // Resolution-specific video segment.

    @GetMapping("/{rendition}/{segmentName}")
    public ResponseEntity<Resource> getRenditionSegment(
            @PathVariable("videoId") UUID videoId,
            @PathVariable("rendition") String rendition,
            @PathVariable("segmentName") String segmentName
    ) {

        return buildResponse(
                hlsService.loadRenditionSegment(
                        videoId,
                        rendition,
                        segmentName
                ),
                SEGMENT_TYPE
        );
    }

    private ResponseEntity<Resource> buildResponse(
            Resource resource,
            MediaType mediaType
    ) {

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(mediaType)
                .body(resource);
    }
}