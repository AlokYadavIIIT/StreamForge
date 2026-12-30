package com.StreamForge.StreamForge.controller;

import com.StreamForge.StreamForge.service.VideoService;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.StreamForge.StreamForge.dto.request.VideoRequest;
import com.StreamForge.StreamForge.dto.response.VideoResponse;

import jakarta.validation.Valid;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.multipart.MultipartFile;

import java.net.URI;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.List;
import java.util.UUID;

import com.StreamForge.StreamForge.dto.response.VideoPageResponse;
import org.springframework.web.bind.annotation.RequestParam;

@RestController
@RequestMapping("/api/videos")
public class VideoController {

    private final VideoService videoService;

    public VideoController(VideoService videoService) {
        this.videoService = videoService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<VideoResponse> uploadVideo(

            @Valid @RequestPart("metadata") VideoRequest request,

            @RequestPart("file") MultipartFile file) {

        VideoResponse response = videoService.uploadVideo(request, file);

        URI location = URI.create("/api/videos/" + response.id());

        return ResponseEntity.created(location)
                .body(response);
    }

    @GetMapping
    public ResponseEntity<VideoPageResponse> listVideos(

            @RequestParam(name = "page", defaultValue = "0")
            int page,

            @RequestParam(name = "size", defaultValue = "20")
            int size,

            @RequestParam(name = "sortBy", defaultValue = "createdAt")
            String sortBy,

            @RequestParam(name = "direction", defaultValue = "desc")
            String direction) {

        return ResponseEntity.ok(
                videoService.listVideos(
                        page, size, sortBy, direction
                )
        );
    }

    @GetMapping("/{id}")
    public ResponseEntity<VideoResponse> getVideoById(
            @PathVariable("id") UUID id) {

        return ResponseEntity.ok(videoService.getVideoById(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<VideoResponse> updateVideo(
            @PathVariable("id") UUID id,
            @Valid @RequestBody VideoRequest request) {

        return ResponseEntity.ok(
                videoService.updateVideo(id, request)
        );
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteVideo(
            @PathVariable("id") UUID id) {

        videoService.deleteVideo(id);

        return ResponseEntity.noContent().build();
    }

}