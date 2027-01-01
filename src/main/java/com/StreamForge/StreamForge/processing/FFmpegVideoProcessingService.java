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
@Service
public class FFmpegVideoProcessingService
        implements VideoProcessingService {

    private static final Logger log =
            LoggerFactory.getLogger(
                    FFmpegVideoProcessingService.class);

    private final String ffmpegPath;
    private final long timeoutSeconds;

    // Constructor injection
    public FFmpegVideoProcessingService(
            @Value("${app.processing.ffmpeg-path}")
            String ffmpegPath,

            @Value("${app.processing.timeout-seconds}")
            long timeoutSeconds) {

        if (timeoutSeconds <= 0) {
            throw new IllegalArgumentException(
                    "Processing timeout must be positive");
        }

        this.ffmpegPath = ffmpegPath;
        this.timeoutSeconds = timeoutSeconds;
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

            List<String> arguments =
                    buildHlsArguments(input, output);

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

            validateHlsOutput(playlistPath);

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

    // Build FFmpeg command arguments
    private List<String> buildHlsArguments(
            Path inputPath,
            Path outputDirectory) {

        return List.of(

                "-hide_banner",
                "-nostdin",
                "-nostats",
                "-n",

                "-i", inputPath.toString(),

                "-map", "0:v:0",
                "-map", "0:a:0?",

                "-c:v", "libx264",
                "-preset", "fast",
                "-crf", "23",
                "-pix_fmt", "yuv420p",
                "-flags", "+cgop",

                "-force_key_frames",
                "expr:gte(t,n_forced*6)",

                "-c:a", "aac",
                "-b:a", "128k",

                "-f", "hls",
                "-hls_time", "6",
                "-hls_playlist_type", "vod",
                "-hls_segment_type", "mpegts",
                "-hls_flags", "independent_segments",

                "-hls_segment_filename",
                outputDirectory.resolve(
                        "segment_%03d.ts").toString(),

                outputDirectory.resolve(
                        "index.m3u8").toString()
        );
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

    // Validate generated HLS playlist and segments
    private void validateHlsOutput(Path playlistPath)
            throws IOException {

        if (!Files.isRegularFile(playlistPath) ||
                Files.size(playlistPath) == 0) {

            throw new VideoProcessingException(
                    "HLS playlist is missing or empty");
        }

        List<String> lines = Files.readAllLines(playlistPath);

        if (lines.isEmpty() ||
                !lines.getFirst().equals("#EXTM3U") ||
                !lines.contains("#EXT-X-ENDLIST")) {

            throw new VideoProcessingException(
                    "Incomplete HLS playlist");
        }

        int segmentCount = 0;

        for (String line : lines) {

            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }

            if (!line.matches("segment_[0-9]{3,}\\.ts")) {

                throw new VideoProcessingException(
                        "Invalid segment reference");
            }

            Path segmentPath = playlistPath
                    .getParent()
                    .resolve(line);

            if (!Files.isRegularFile(segmentPath) ||
                    Files.size(segmentPath) == 0) {

                throw new VideoProcessingException(
                        "Missing or empty HLS segment: " + line);
            }

            segmentCount++;
        }

        if (segmentCount == 0) {

            throw new VideoProcessingException(
                    "No HLS segments generated");
        }

        log.info("Validated {} HLS segments", segmentCount);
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









