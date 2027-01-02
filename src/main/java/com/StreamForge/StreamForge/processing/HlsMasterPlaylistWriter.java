package com.StreamForge.StreamForge.processing;

import com.StreamForge.StreamForge.exception.VideoProcessingException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class HlsMasterPlaylistWriter {

    private HlsMasterPlaylistWriter() {
    }

    public record Variant(
            HlsRendition rendition,
            int width,
            int height,
            long bandwidth,
            long averageBandwidth
    ) {

        public Variant {
            if (rendition == null
                    || width <= 0
                    || height <= 0
                    || bandwidth <= 0
                    || averageBandwidth <= 0) {

                throw new IllegalArgumentException(
                        "Invalid HLS variant metadata"
                );
            }
        }
    }

    public static Path write(
            Path outputDirectory,
            List<Variant> variants
    ) throws IOException {

        if (variants == null || variants.isEmpty()) {

            throw new VideoProcessingException(
                    "No HLS renditions available"
            );
        }

        StringBuilder content = new StringBuilder();

        content.append("#EXTM3U\n");
        content.append("#EXT-X-VERSION:6\n");

        Set<String> names = new HashSet<>();

        for (Variant variant : variants) {

            String name = variant.rendition().name();

            if (!names.add(name)) {
                throw new VideoProcessingException(
                        "Duplicate HLS rendition: " + name
                );
            }

            Path mediaPlaylist = outputDirectory
                    .resolve(name)
                    .resolve("index.m3u8");

            if (!Files.isRegularFile(mediaPlaylist)
                    || Files.size(mediaPlaylist) == 0) {

                throw new VideoProcessingException(
                        "Missing rendition playlist: " + name
                );
            }

            content.append("#EXT-X-STREAM-INF:")
                    .append("BANDWIDTH=")
                    .append(variant.bandwidth())
                    .append(",AVERAGE-BANDWIDTH=")
                    .append(variant.averageBandwidth())
                    .append(",RESOLUTION=")
                    .append(variant.width())
                    .append("x")
                    .append(variant.height())
                    .append("\n");

            content.append(name)
                    .append("/index.m3u8\n");
        }

        Path masterPlaylist =
                outputDirectory.resolve("index.m3u8");

        Files.writeString(
                masterPlaylist,
                content.toString(),
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE
        );

        return masterPlaylist;
    }
}