package com.StreamForge.StreamForge.controller;

import com.StreamForge.StreamForge.service.HlsService;
import com.StreamForge.StreamForge.exception.GlobalExceptionHandler;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.StreamForge.StreamForge.exception.VideoNotFoundException;
import com.StreamForge.StreamForge.exception.VideoNotReadyException;
import com.StreamForge.StreamForge.exception.HlsFileNotFoundException;
import com.StreamForge.StreamForge.exception.InvalidVideoRequestException;
import com.StreamForge.StreamForge.exception.StorageException;


class HlsControllerTests {

    private MockMvc mockMvc;
    private HlsService hlsService;
    private UUID videoId;

    @BeforeEach
    void setUp() {

        hlsService = mock(HlsService.class);

        mockMvc = MockMvcBuilders
                .standaloneSetup(new HlsController(hlsService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        videoId = UUID.randomUUID();
    }

    @Test
    void shouldReturnHlsPlaylist() throws Exception {

        String playlist = """
                #EXTM3U
                #EXT-X-VERSION:3
                #EXT-X-TARGETDURATION:6
                #EXTINF:6.0,
                segment_000.ts
                #EXT-X-ENDLIST
                """;

        when(hlsService.loadPlaylist(videoId))
                .thenReturn(new ByteArrayResource(
                        playlist.getBytes(StandardCharsets.UTF_8)
                ));

        mockMvc.perform(
                        get("/api/videos/{videoId}/hls/index.m3u8",
                                videoId)
                )
                .andExpect(status().isOk())
                .andExpect(content().contentType(
                        "application/vnd.apple.mpegurl"
                ))
                .andExpect(header().string(
                        HttpHeaders.CACHE_CONTROL,
                        "no-store"
                ))
                .andExpect(content().string(playlist));

        verify(hlsService).loadPlaylist(videoId);
    }

    @Test
    void shouldReturnHlsSegment() throws Exception {

        byte[] segment = {1, 2, 3, 4, 5};

        when(hlsService.loadSegment(
                videoId,
                "segment_000.ts"
        )).thenReturn(new ByteArrayResource(segment));

        mockMvc.perform(
                        get("/api/videos/{videoId}/hls/{segmentName}",
                                videoId,
                                "segment_000.ts")
                )
                .andExpect(status().isOk())
                .andExpect(content().contentType("video/mp2t"))
                .andExpect(header().string(
                        HttpHeaders.CACHE_CONTROL,
                        "no-store"
                ))
                .andExpect(content().bytes(segment));

        verify(hlsService).loadSegment(
                videoId,
                "segment_000.ts"
        );
    }

    @Test
    void shouldReturn404WhenVideoDoesNotExist()
            throws Exception {

        when(hlsService.loadPlaylist(videoId))
                .thenThrow(new VideoNotFoundException(videoId));

        mockMvc.perform(
                        get("/api/videos/{videoId}/hls/index.m3u8",
                                videoId)
                )
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title")
                        .value("Video Not Found"));
    }

    @Test
    void shouldReturn404WhenHlsFileIsMissing()
            throws Exception {

        when(hlsService.loadPlaylist(videoId))
                .thenThrow(new HlsFileNotFoundException(
                        "HLS file not found"
                ));

        mockMvc.perform(
                        get("/api/videos/{videoId}/hls/index.m3u8",
                                videoId)
                )
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title")
                        .value("HLS File Not Found"));
    }

    @Test
    void shouldReturn409WhenVideoIsNotReady()
            throws Exception {

        when(hlsService.loadPlaylist(videoId))
                .thenThrow(new VideoNotReadyException(
                        "Video is not ready for playback"
                ));

        mockMvc.perform(
                        get("/api/videos/{videoId}/hls/index.m3u8",
                                videoId)
                )
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.title")
                        .value("Video Not Ready"));
    }

    @Test
    void shouldReturn400ForInvalidSegmentName()
            throws Exception {

        when(hlsService.loadSegment(videoId, "invalid.txt"))
                .thenThrow(new InvalidVideoRequestException(
                        "Invalid video segment name"
                ));

        mockMvc.perform(
                        get("/api/videos/{videoId}/hls/{segmentName}",
                                videoId, "invalid.txt")
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title")
                        .value("Invalid Video Request"));
    }

    @Test
    void shouldReturn500WhenStorageFails()
            throws Exception {

        when(hlsService.loadPlaylist(videoId))
                .thenThrow(new StorageException(
                        "Simulated storage failure"
                ));

        mockMvc.perform(
                        get("/api/videos/{videoId}/hls/index.m3u8",
                                videoId)
                )
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.title")
                        .value("Storage Error"))
                .andExpect(jsonPath("$.detail")
                        .value("Unable to complete the video storage operation."));
    }


}