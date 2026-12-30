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

    public HlsController(HlsService hlsService) {
        this.hlsService = hlsService;
    }

    @GetMapping("/index.m3u8")
    public ResponseEntity<Resource> getPlaylist(
            @PathVariable("videoId") UUID videoId
    ) {

        Resource playlist = hlsService.loadPlaylist(videoId);

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(
                        MediaType.parseMediaType(
                                "application/vnd.apple.mpegurl"
                        )
                )
                .body(playlist);
    }

    @GetMapping("/{segmentName}")
    public ResponseEntity<Resource> getSegment(
            @PathVariable("videoId") UUID videoId,
            @PathVariable("segmentName") String segmentName
    ) {

        Resource segment = hlsService.loadSegment(
                videoId,
                segmentName
        );

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(
                        MediaType.parseMediaType("video/mp2t")
                )
                .body(segment);
    }
}