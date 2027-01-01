package com.StreamForge.StreamForge.metadata;

import com.StreamForge.StreamForge.exception.VideoMetadataExtractionException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Service
public class FFprobeVideoMetadataService
        implements VideoMetadataService {

    private static final Logger log =
            LoggerFactory.getLogger(
                    FFprobeVideoMetadataService.class
            );

    private static final int MAX_JSON_BYTES = 65536;

    private final String ffprobePath;
    private final long timeoutSeconds;
    private final JsonMapper jsonMapper;

    public FFprobeVideoMetadataService(

            @Value("${app.metadata.ffprobe-path}")
            String ffprobePath,

            @Value("${app.metadata.timeout-seconds}")
            long timeoutSeconds,

            JsonMapper jsonMapper
    ) {

        if (ffprobePath == null || ffprobePath.isBlank()) {
            throw new IllegalArgumentException(
                    "FFprobe executable path is required"
            );
        }

        if (timeoutSeconds <= 0) {
            throw new IllegalArgumentException(
                    "FFprobe timeout must be positive"
            );
        }

        this.ffprobePath = ffprobePath;
        this.timeoutSeconds = timeoutSeconds;
        this.jsonMapper = jsonMapper;
    }

    @Override
    public VideoMetadata extractMetadata(Path inputPath) {

        // 1. Validate input

        if (inputPath == null
                || !Files.isRegularFile(inputPath)
                || !Files.isReadable(inputPath)) {

            throw new VideoMetadataExtractionException(
                    "Input video is missing or unreadable"
            );
        }

        Path jsonFile = null;
        Process process = null;
        boolean interrupted = false;

        try {

            // 2. Create temporary JSON output file

            jsonFile = Files.createTempFile(
                    "streamforge-ffprobe-",
                    ".json"
            );

            // 3. Build FFprobe command

            List<String> command = List.of(
                    ffprobePath,
                    "-v", "error",
                    "-select_streams", "v:0",
                    "-show_entries",
                    "format=duration:stream=codec_name,width,height",
                    "-of", "json",
                    inputPath.toAbsolutePath()
                            .normalize()
                            .toString()
            );

            // 4. Start FFprobe

            process = startProbe(command, jsonFile);

            log.info(
                    "FFprobe process started. PID: {}",
                    process.pid()
            );

            // 5. Wait with timeout

            boolean completed = process.waitFor(
                    timeoutSeconds,
                    TimeUnit.SECONDS
            );

            if (!completed) {

                throw new VideoMetadataExtractionException(
                        "FFprobe execution timed out",
                        new TimeoutException(
                                "FFprobe exceeded "
                                        + timeoutSeconds
                                        + " seconds"
                        )
                );
            }

            // 6. Verify exit code

            if (process.exitValue() != 0) {

                log.warn(
                        "FFprobe exited with code {}",
                        process.exitValue()
                );

                throw new VideoMetadataExtractionException(
                        "FFprobe failed to extract metadata"
                );
            }

            // 7. Read and parse JSON output

            byte[] json;

            try (InputStream input =
                         Files.newInputStream(jsonFile)) {

                json = input.readNBytes(MAX_JSON_BYTES + 1);
            }

            if (json.length > MAX_JSON_BYTES) {

                throw new VideoMetadataExtractionException(
                        "FFprobe JSON output is too large"
                );
            }

            return parseMetadata(json);

        } catch (IOException ex) {

            throw new VideoMetadataExtractionException(
                    "Unable to execute FFprobe",
                    ex
            );

        } catch (InterruptedException ex) {

            interrupted = true;

            throw new VideoMetadataExtractionException(
                    "Metadata extraction was interrupted",
                    ex
            );

        } finally {

            // 8. Stop unfinished process

            if (process != null && process.isAlive()) {

                process.destroyForcibly();

                try {

                    process.waitFor(5, TimeUnit.SECONDS);

                } catch (InterruptedException ex) {

                    interrupted = true;
                }
            }

            // 9. Clean up temporary file

            if (jsonFile != null) {

                try {

                    Files.deleteIfExists(jsonFile);

                } catch (IOException ex) {

                    log.warn(
                            "Unable to delete temporary FFprobe output",
                            ex
                    );
                }
            }

            // 10. Restore interrupt status

            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private VideoMetadata parseMetadata(byte[] json) {

        try {

            JsonNode root = jsonMapper.readTree(json);

            JsonNode stream =
                    root.path("streams").path(0);

            JsonNode durationNode =
                    root.path("format").path("duration");

            JsonNode widthNode = stream.path("width");
            JsonNode heightNode = stream.path("height");
            JsonNode codecNode = stream.path("codec_name");

            // Validate JSON field types

            if (!durationNode.isString()
                    || !widthNode.isIntegralNumber()
                    || !heightNode.isIntegralNumber()
                    || !widthNode.canConvertToInt()
                    || !heightNode.canConvertToInt()
                    || !codecNode.isString()) {

                throw new VideoMetadataExtractionException(
                        "Missing or invalid metadata fields"
                );
            }

            String durationText = durationNode.asString();

            if (durationText.length() > 32
                    || !durationText.matches("[0-9]+(\\.[0-9]+)?")) {

                throw new VideoMetadataExtractionException(
                        "Invalid video duration"
                );
            }

            // Convert duration to milliseconds

            long durationMillis = new BigDecimal(durationText)
                    .multiply(BigDecimal.valueOf(1000))
                    .setScale(0, RoundingMode.HALF_UP)
                    .longValueExact();

            int width = widthNode.intValue();
            int height = heightNode.intValue();

            String codec = codecNode.asString().trim();

            // Validate actual values

            if (durationMillis <= 0
                    || width <= 0
                    || height <= 0
                    || codec.isBlank()
                    || "unknown".equalsIgnoreCase(codec)
                    || "N/A".equalsIgnoreCase(codec)) {

                throw new VideoMetadataExtractionException(
                        "Incomplete or invalid video metadata"
                );
            }

            return new VideoMetadata(
                    durationMillis,
                    width,
                    height,
                    codec
            );

        } catch (VideoMetadataExtractionException ex) {

            throw ex;

        } catch (RuntimeException ex) {

            throw new VideoMetadataExtractionException(
                    "Unable to parse FFprobe metadata",
                    ex
            );
        }
    }

    Process startProbe(
            List<String> command,
            Path jsonFile
    ) throws IOException {

        return new ProcessBuilder(command)
                .redirectOutput(jsonFile.toFile())
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
    }
}