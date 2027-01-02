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
@RequestMapping("/api/videos/{videoId}/thumbnail")
public class ThumbnailController {

    private final HlsService hlsService;

    public ThumbnailController(HlsService hlsService) {

        this.hlsService = hlsService;
    }

    @GetMapping
    public ResponseEntity<Resource> getThumbnail(
            @PathVariable("videoId") UUID videoId
    ) {

        Resource thumbnail =
                hlsService.loadThumbnail(videoId);

        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_JPEG)
                .cacheControl(CacheControl.noStore())
                .body(thumbnail);
    }
}