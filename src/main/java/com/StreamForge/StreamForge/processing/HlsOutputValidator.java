package com.StreamForge.StreamForge.processing;

import com.StreamForge.StreamForge.exception.VideoProcessingException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class HlsOutputValidator {

    private static final double ALIGNMENT_TOLERANCE = 0.1;

    private HlsOutputValidator() {
    }

    private record Segment(
            Path path,
            double duration,
            long size
    ) {
    }

    public record MediaStats(
            Path firstSegment,
            List<Double> segmentDurations,
            long peakBandwidth,
            long averageBandwidth
    ) {
    }

    public static MediaStats validate(
            Path playlist
    ) throws IOException {

        if (!Files.isRegularFile(
                playlist, LinkOption.NOFOLLOW_LINKS)
                || Files.size(playlist) == 0) {

            throw new VideoProcessingException(
                    "Missing or empty HLS playlist"
            );
        }

        List<String> lines = Files.readAllLines(playlist);

        if (lines.isEmpty()
                || !lines.getFirst().equals("#EXTM3U")
                || !lines.contains("#EXT-X-ENDLIST")) {

            throw new VideoProcessingException(
                    "Incomplete HLS playlist"
            );
        }

        List<Segment> segments = new ArrayList<>();
        Set<String> references = new HashSet<>();

        double targetDuration = 0;
        double pendingDuration = -1;

        boolean ended = false;

        for (String rawLine : lines) {

            String line = rawLine.trim();

            if (line.isEmpty()) {
                continue;
            }

            if (ended) {
                throw new VideoProcessingException(
                        "Unexpected content after ENDLIST"
                );
            }

            if (line.startsWith("#EXT-X-TARGETDURATION:")) {

                targetDuration = parsePositive(
                        line.substring(
                                "#EXT-X-TARGETDURATION:".length()
                        )
                );

            } else if (line.startsWith("#EXTINF:")) {

                if (pendingDuration > 0) {
                    throw new VideoProcessingException(
                            "Missing segment reference"
                    );
                }

                String value = line.substring(
                        "#EXTINF:".length()
                ).split(",", 2)[0];

                pendingDuration = parsePositive(value);

            } else if (line.equals("#EXT-X-ENDLIST")) {

                ended = true;

            } else if (!line.startsWith("#")) {

                if (!line.matches("segment_[0-9]{3,}\\.ts")
                        || pendingDuration <= 0
                        || !references.add(line)) {

                    throw new VideoProcessingException(
                            "Invalid HLS segment reference: " + line
                    );
                }

                Path segment = playlist.getParent()
                        .resolve(line);

                if (!Files.isRegularFile(
                        segment, LinkOption.NOFOLLOW_LINKS)
                        || Files.size(segment) == 0) {

                    throw new VideoProcessingException(
                            "Missing or empty segment: " + line
                    );
                }

                segments.add(new Segment(
                        segment,
                        pendingDuration,
                        Files.size(segment)
                ));

                pendingDuration = -1;
            }
        }

        if (segments.isEmpty()
                || targetDuration <= 0
                || pendingDuration > 0) {

            throw new VideoProcessingException(
                    "Incomplete HLS segment metadata"
            );
        }

        double totalDuration = segments.stream()
                .mapToDouble(Segment::duration)
                .sum();

        double totalBits = segments.stream()
                .mapToDouble(segment -> segment.size() * 8.0)
                .sum();

        long averageBandwidth =
                (long) Math.ceil(totalBits / totalDuration);

        long peakBandwidth = calculatePeakBandwidth(
                segments,
                targetDuration,
                averageBandwidth
        );

        return new MediaStats(
                segments.getFirst().path(),
                segments.stream()
                        .map(Segment::duration)
                        .toList(),
                peakBandwidth,
                averageBandwidth
        );
    }

    private static double parsePositive(String value) {

        try {

            double number = Double.parseDouble(value);

            if (Double.isFinite(number) && number > 0) {
                return number;
            }

        } catch (NumberFormatException ignored) {
        }

        throw new VideoProcessingException(
                "Invalid HLS duration: " + value
        );
    }

    private static long calculatePeakBandwidth(
            List<Segment> segments,
            double targetDuration,
            long averageBandwidth
    ) {

        double minimum = targetDuration * 0.5;
        double maximum = targetDuration * 1.5;

        double peak = 0;

        for (int i = 0; i < segments.size(); i++) {

            double duration = 0;
            double bits = 0;

            for (int j = i; j < segments.size(); j++) {

                Segment segment = segments.get(j);

                duration += segment.duration();
                bits += segment.size() * 8.0;

                if (duration > maximum) {
                    break;
                }

                if (duration >= minimum) {
                    peak = Math.max(peak, bits / duration);
                }
            }
        }

        // Fallback for very short videos.
        return peak > 0
                ? (long) Math.ceil(peak)
                : averageBandwidth;
    }

    public static void validateAlignment(
            List<MediaStats> renditions
    ) {

        if (renditions == null || renditions.isEmpty()) {

            throw new VideoProcessingException(
                    "No renditions to validate"
            );
        }

        List<Double> reference =
                renditions.getFirst().segmentDurations();

        for (MediaStats rendition : renditions) {

            List<Double> actual =
                    rendition.segmentDurations();

            if (actual.size() != reference.size()) {

                throw new VideoProcessingException(
                        "Renditions have different segment counts"
                );
            }

            double expectedBoundary = 0;
            double actualBoundary = 0;

            for (int i = 0; i < reference.size(); i++) {

                expectedBoundary += reference.get(i);
                actualBoundary += actual.get(i);

                if (Math.abs(expectedBoundary - actualBoundary)
                        > ALIGNMENT_TOLERANCE) {

                    throw new VideoProcessingException(
                            "HLS segment boundaries are not aligned"
                    );
                }
            }
        }
    }
}