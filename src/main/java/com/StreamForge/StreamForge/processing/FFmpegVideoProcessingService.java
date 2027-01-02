package com.StreamForge.StreamForge.processing;

import com.StreamForge.StreamForge.exception.VideoProcessingException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.concurrent.TimeoutException;

import com.StreamForge.StreamForge.metadata.VideoMetadata;
import com.StreamForge.StreamForge.metadata.VideoMetadataService;

@Service
public class FFmpegVideoProcessingService
        implements VideoProcessingService {

    private static final Logger log =
            LoggerFactory.getLogger(
                    FFmpegVideoProcessingService.class);

    private final String ffmpegPath;
    private final long timeoutSeconds;
    private final VideoMetadataService metadataService;
    private final HlsRenditionSelector renditionSelector;

    // Constructor injection
    public FFmpegVideoProcessingService(
            @Value("${app.processing.ffmpeg-path}")
            String ffmpegPath,

            @Value("${app.processing.timeout-seconds}")
            long timeoutSeconds,

            VideoMetadataService metadataService,
            HlsRenditionSelector renditionSelector
    ) {

        if (timeoutSeconds <= 0) {
            throw new IllegalArgumentException(
                    "Processing timeout must be positive"
            );
        }

        this.ffmpegPath = ffmpegPath;
        this.timeoutSeconds = timeoutSeconds;
        this.metadataService = metadataService;
        this.renditionSelector = renditionSelector;
    }

    @Override
    public Path processVideo(Path inputPath,
                             Path outputDirectory) {

        if (inputPath == null ||
                !Files.isRegularFile(inputPath) ||
                !Files.isReadable(inputPath)) {

            throw new VideoProcessingException(
                    "Input video is missing or unreadable");
        }

        if (outputDirectory == null) {
            throw new VideoProcessingException(
                    "Output directory is required");
        }

        Path input = inputPath.toAbsolutePath().normalize();

        Path output = outputDirectory
                .toAbsolutePath()
                .normalize();

        Path playlistPath = output.resolve("index.m3u8");
        Path logFile = output.resolve("ffmpeg.log");

        Process process = null;

        boolean outputCreated = false;
        boolean success = false;
        boolean interrupted = false;

        try {

            Files.createDirectory(output);

            outputCreated = true;

            VideoMetadata sourceMetadata =
                    metadataService.extractMetadata(input);

            List<HlsRendition> renditions =
                    renditionSelector.selectRenditions(
                            sourceMetadata.height()
                    );

            for (HlsRendition rendition : renditions) {

                Files.createDirectory(
                        output.resolve(rendition.name())
                );
            }

            log.info("Selected HLS renditions: {}", renditions);

            List<String> arguments =
                    HlsCommandBuilder.build(
                            input,
                            output,
                            renditions
                    );

            log.info("Starting video processing: {}", input);

            process = startFfmpeg(arguments, logFile);

            log.info("FFmpeg process started. PID: {}",
                    process.pid());

            boolean completed = process.waitFor(
                    timeoutSeconds, TimeUnit.SECONDS);

            if (!completed) {

                throw new VideoProcessingException(
                        "Video processing timed out",
                        new TimeoutException(
                                "FFmpeg exceeded " + timeoutSeconds + " seconds"
                        )
                );
            }

            int exitCode = process.exitValue();

            validateExitCode(exitCode, logFile);

            List<HlsOutputValidator.MediaStats> mediaStats =
                    new ArrayList<>();

            List<HlsMasterPlaylistWriter.Variant> variants =
                    new ArrayList<>();

            for (HlsRendition rendition : renditions) {

                Path renditionPlaylist = output
                        .resolve(rendition.name())
                        .resolve("index.m3u8");

                HlsOutputValidator.MediaStats stats =
                        HlsOutputValidator.validate(
                                renditionPlaylist
                        );

                VideoMetadata encodedMetadata =
                        metadataService.extractMetadata(
                                stats.firstSegment()
                        );

                mediaStats.add(stats);

                variants.add(
                        new HlsMasterPlaylistWriter.Variant(
                                rendition,
                                encodedMetadata.width(),
                                encodedMetadata.height(),
                                stats.peakBandwidth(),
                                stats.averageBandwidth()
                        )
                );
            }

            HlsOutputValidator.validateAlignment(mediaStats);

            HlsMasterPlaylistWriter.write(output, variants);

            log.info("Video processing completed: {}",
                    playlistPath);

            success = true;

            return playlistPath;

        } catch (IOException e) {

            throw new VideoProcessingException(
                    "Video processing failed", e);

        } catch (InterruptedException e) {

            interrupted = true;

            throw new VideoProcessingException(
                    "Video processing interrupted", e);

        } finally {

            try {

                if (outputCreated && !success) {

                    stopProcess(process);

                    if (process == null || !process.isAlive()) {

                        logFailureDiagnostics(logFile);

                        cleanupOutput(output);

                    } else {

                        log.error(
                                "Cleanup deferred because FFmpeg is still running: {}",
                                output);
                    }
                }

            } finally {

                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    // Launch FFmpeg as an OS process
    Process startFfmpeg(
            List<String> arguments,
            Path logFile) throws IOException {

        List<String> command = new ArrayList<>();

        command.add(ffmpegPath);
        command.addAll(arguments);

        ProcessBuilder processBuilder =
                new ProcessBuilder(command);

        // Merge stdout and stderr
        processBuilder.redirectErrorStream(true);

        // Capture FFmpeg logs
        processBuilder.redirectOutput(logFile.toFile());

        return processBuilder.start();
    }

    // Validate FFmpeg exit code
    private void validateExitCode(
            int exitCode, Path logFile) {

        if (exitCode != 0) {

            log.error(
                    "FFmpeg failed with exit code {}. Diagnostics: {}",
                    exitCode, logFile);

            throw new VideoProcessingException(
                    "FFmpeg failed with exit code: " + exitCode);
        }
    }

    // Terminate FFmpeg on timeout or interruption
    private void stopProcess(Process process) {

        if (process == null || !process.isAlive()) {
            return;
        }

        process.destroyForcibly();

        try {

            if (!process.waitFor(5, TimeUnit.SECONDS)) {

                log.error(
                        "FFmpeg process has not terminated. PID: {}",
                        process.pid());
            }

        } catch (InterruptedException e) {

            Thread.currentThread().interrupt();
        }
    }

    private void cleanupOutput(Path outputDirectory) {

        try {

            Files.walkFileTree(outputDirectory,
                    new SimpleFileVisitor<Path>() {

                        @Override
                        public FileVisitResult visitFile(
                                Path file,
                                BasicFileAttributes attrs)
                                throws IOException {

                            Files.deleteIfExists(file);

                            return FileVisitResult.CONTINUE;
                        }

                        @Override
                        public FileVisitResult postVisitDirectory(
                                Path dir, IOException exc)
                                throws IOException {

                            if (exc != null) {
                                throw exc;
                            }

                            Files.deleteIfExists(dir);

                            return FileVisitResult.CONTINUE;
                        }
                    });

            log.info("Cleaned incomplete processing output: {}",
                    outputDirectory);

        } catch (IOException | SecurityException e) {

            log.error("Failed to clean processing output: {}",
                    outputDirectory, e);
        }
    }

    private void logFailureDiagnostics(Path logFile) {

        if (!Files.isRegularFile(logFile)) {
            return;
        }

        try (RandomAccessFile file =
                     new RandomAccessFile(logFile.toFile(), "r")) {

            long length = file.length();

            int bytesToRead = (int) Math.min(length, 4096);

            byte[] buffer = new byte[bytesToRead];

            file.seek(length - bytesToRead);
            file.readFully(buffer);

            String diagnostics =
                    new String(buffer, StandardCharsets.UTF_8)
                            .replaceAll("\\p{Cntrl}", " ");

            log.warn("FFmpeg failure diagnostics: {}",
                    diagnostics);

        } catch (IOException | SecurityException e) {

            log.warn("Unable to read FFmpeg diagnostics", e);
        }
    }

}









