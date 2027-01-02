package com.StreamForge.StreamForge.thumbnail;

import com.StreamForge.StreamForge.exception.ThumbnailGenerationException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Service
public class FFmpegThumbnailGenerationService
        implements ThumbnailGenerationService {

    private static final Logger log =
            LoggerFactory.getLogger(
                    FFmpegThumbnailGenerationService.class
            );

    private final String ffmpegPath;
    private final long timeoutSeconds;

    public FFmpegThumbnailGenerationService(
            @Value("${app.processing.ffmpeg-path}")
            String ffmpegPath,

            @Value("${app.thumbnail.timeout-seconds:30}")
            long timeoutSeconds
    ) {

        if (ffmpegPath == null
                || ffmpegPath.isBlank()
                || timeoutSeconds <= 0) {

            throw new IllegalArgumentException(
                    "Invalid thumbnail configuration"
            );
        }

        this.ffmpegPath = ffmpegPath;
        this.timeoutSeconds = timeoutSeconds;
    }

    @Override
    public Path generateThumbnail(
            Path inputPath,
            Path outputDirectory,
            long durationMillis
    ) {

        validateInput(
                inputPath,
                outputDirectory,
                durationMillis
        );

        Path input = inputPath
                .toAbsolutePath()
                .normalize();

        Path output = outputDirectory
                .toAbsolutePath()
                .normalize();

        Path thumbnail = output.resolve("thumbnail.jpg");

        Path temporary = output.resolve("thumbnail.part.jpg");

        Path logFile = output.resolve("thumbnail.log");

        Process process = null;

        boolean temporaryCreated = false;
        boolean interrupted = false;

        try {

            if (Files.exists(
                    thumbnail,
                    LinkOption.NOFOLLOW_LINKS
            )) {

                throw new ThumbnailGenerationException(
                        "Thumbnail already exists"
                );
            }

            // Reserve temporary files without overwriting existing files.

            Files.createFile(temporary);
            temporaryCreated = true;

            Files.createFile(logFile);

            List<String> arguments = buildArguments(
                    input,
                    temporary,
                    durationMillis
            );

            log.info("Generating thumbnail for: {}", input);

            process = startFfmpeg(arguments, logFile);

            boolean completed = process.waitFor(
                    timeoutSeconds,
                    TimeUnit.SECONDS
            );

            if (!completed) {

                throw new ThumbnailGenerationException(
                        "Thumbnail generation timed out",
                        new TimeoutException(
                                "FFmpeg exceeded "
                                        + timeoutSeconds
                                        + " seconds"
                        )
                );
            }

            if (process.exitValue() != 0) {

                throw new ThumbnailGenerationException(
                        "Thumbnail FFmpeg failed with exit code: "
                                + process.exitValue()
                );
            }

            validateThumbnail(temporary);

            Files.move(temporary, thumbnail);

            log.info("Thumbnail generated: {}", thumbnail);

            return thumbnail;

        } catch (IOException e) {

            throw new ThumbnailGenerationException(
                    "Unable to generate thumbnail", e
            );

        } catch (InterruptedException e) {

            interrupted = true;

            throw new ThumbnailGenerationException(
                    "Thumbnail generation interrupted", e
            );

        } finally {

            try {

                stopProcess(process);

                if (temporaryCreated
                        && (process == null || !process.isAlive())) {

                    try {

                        Files.deleteIfExists(temporary);

                    } catch (IOException e) {

                        log.warn(
                                "Unable to clean temporary thumbnail: {}",
                                temporary, e
                        );
                    }
                }

            } finally {

                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    private void validateInput(
            Path input,
            Path output,
            long durationMillis
    ) {

        if (input == null
                || !Files.isRegularFile(input)
                || !Files.isReadable(input)) {

            throw new ThumbnailGenerationException(
                    "Input video is missing or unreadable"
            );
        }

        if (output == null
                || !Files.isDirectory(
                output,
                LinkOption.NOFOLLOW_LINKS
        )) {

            throw new ThumbnailGenerationException(
                    "Thumbnail output directory is invalid"
            );
        }

        if (durationMillis <= 0) {

            throw new ThumbnailGenerationException(
                    "Invalid video duration"
            );
        }
    }

    private List<String> buildArguments(
            Path input,
            Path temporary,
            long durationMillis
    ) {

        long timestampMillis =
                Math.min(5000L, durationMillis / 2);

        String timestamp = BigDecimal
                .valueOf(timestampMillis, 3)
                .toPlainString();

        return List.of(

                "-hide_banner",
                "-nostdin",
                "-loglevel", "error",

                // Overwrite only the temporary file reserved by us.
                "-y",

                "-ss", timestamp,

                "-i", input.toString(),

                "-map", "0:v:0",

                "-frames:v", "1",

                "-an",

                "-vf",
                "scale=w='min(320,iw)':"
                        + "h='min(320,ih)':"
                        + "force_original_aspect_ratio=decrease",

                "-c:v", "mjpeg",

                "-q:v", "3",

                "-update", "1",

                temporary.toString()
        );
    }

    Process startFfmpeg(
            List<String> arguments,
            Path logFile
    ) throws IOException {

        List<String> command = new ArrayList<>();

        command.add(ffmpegPath);
        command.addAll(arguments);

        return new ProcessBuilder(command)
                .redirectErrorStream(true)
                .redirectOutput(logFile.toFile())
                .start();
    }

    private void validateThumbnail(Path thumbnail)
            throws IOException {

        if (!Files.isRegularFile(
                thumbnail, LinkOption.NOFOLLOW_LINKS)
                || Files.size(thumbnail) == 0) {

            throw new ThumbnailGenerationException(
                    "Thumbnail is missing or empty"
            );
        }

        BufferedImage image = ImageIO.read(
                thumbnail.toFile()
        );

        if (image == null) {

            throw new ThumbnailGenerationException(
                    "Generated thumbnail is invalid"
            );
        }

        try {

            if (image.getWidth() <= 0
                    || image.getHeight() <= 0
                    || image.getWidth() > 320
                    || image.getHeight() > 320) {

                throw new ThumbnailGenerationException(
                        "Invalid thumbnail dimensions"
                );
            }

        } finally {

            image.flush();
        }
    }

    private void stopProcess(Process process) {

        if (process == null || !process.isAlive()) {
            return;
        }

        process.destroyForcibly();

        try {

            if (!process.waitFor(5, TimeUnit.SECONDS)) {

                log.error(
                        "Thumbnail FFmpeg process is still running: {}",
                        process.pid()
                );
            }

        } catch (InterruptedException e) {

            Thread.currentThread().interrupt();
        }
    }
}