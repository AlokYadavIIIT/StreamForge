package com.StreamForge.StreamForge.processing;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class HlsCommandBuilder {

    private HlsCommandBuilder() {
    }

    public static List<String> build(
            Path inputPath,
            Path outputDirectory,
            List<HlsRendition> renditions
    ) {

        if (renditions == null || renditions.isEmpty()) {
            throw new IllegalArgumentException(
                    "At least one HLS rendition is required"
            );
        }

        List<String> arguments = new ArrayList<>();

        arguments.addAll(List.of(
                "-hide_banner",
                "-nostdin",
                "-nostats",
                "-n",
                "-i", inputPath.toString()
        ));

        for (HlsRendition rendition : renditions) {

            Path renditionDirectory =
                    outputDirectory.resolve(rendition.name());

            long videoBitrate =
                    rendition.videoBitrateKbps();

            long maxRate = videoBitrate * 12 / 10;

            long bufferSize = videoBitrate * 2;

            arguments.addAll(List.of(

                    "-map", "0:v:0",
                    "-map", "0:a:0?",

                    "-vf", "scale=-2:'min(trunc(ih/2)*2,"
                            + rendition.height() + ")'",

                    "-c:v", "libx264",
                    "-preset", "fast",
                    "-pix_fmt", "yuv420p",

                    "-b:v", videoBitrate + "k",
                    "-maxrate", maxRate + "k",
                    "-bufsize", bufferSize + "k",

                    "-flags", "+cgop",
                    "-sc_threshold", "0",

                    "-force_key_frames",
                    "expr:gte(t,n_forced*6)",

                    "-c:a", "aac",
                    "-b:a", rendition.audioBitrateKbps() + "k",

                    "-f", "hls",
                    "-hls_time", "6",
                    "-hls_playlist_type", "vod",
                    "-hls_segment_type", "mpegts",
                    "-hls_flags", "independent_segments",

                    "-hls_segment_filename",
                    renditionDirectory.resolve(
                            "segment_%03d.ts"
                    ).toString(),

                    renditionDirectory.resolve(
                            "index.m3u8"
                    ).toString()
            ));
        }

        return List.copyOf(arguments);
    }
}