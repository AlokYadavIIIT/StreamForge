package com.StreamForge.StreamForge.processing;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class HlsRenditionSelector {

    private final List<HlsRendition> renditions;

    public HlsRenditionSelector(
            @Value("${app.processing.bitrate.360p:800}")
            int bitrate360p,

            @Value("${app.processing.bitrate.480p:1400}")
            int bitrate480p,

            @Value("${app.processing.bitrate.720p:2800}")
            int bitrate720p,

            @Value("${app.processing.bitrate.1080p:5000}")
            int bitrate1080p
    ) {

        this.renditions = List.of(
                new HlsRendition(360, bitrate360p, 96),
                new HlsRendition(480, bitrate480p, 128),
                new HlsRendition(720, bitrate720p, 128),
                new HlsRendition(1080, bitrate1080p, 128)
        );
    }

    public List<HlsRendition> selectRenditions(
            int sourceHeight
    ) {

        if (sourceHeight < 2) {
            throw new IllegalArgumentException(
                    "Invalid source video height"
            );
        }

        List<HlsRendition> selected = renditions.stream()
                .filter(rendition ->
                        rendition.height() <= sourceHeight)
                .toList();

        if (!selected.isEmpty()) {
            return selected;
        }

        int evenHeight = sourceHeight - sourceHeight % 2;

        return List.of(
                new HlsRendition(evenHeight, 400, 96)
        );
    }
}