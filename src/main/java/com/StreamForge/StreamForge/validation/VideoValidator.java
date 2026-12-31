package com.StreamForge.StreamForge.validation;

import com.StreamForge.StreamForge.exception.InvalidVideoException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MultipartFile;
import java.util.Locale;
import java.io.InputStream;
import java.io.IOException;

import com.StreamForge.StreamForge.exception.StorageException;
@Component
public class VideoValidator {

    private final long maxFileSize;

    public VideoValidator(
            @Value("${app.video.max-file-size}") String maxFileSize) {

        this.maxFileSize = DataSize.parse(maxFileSize).toBytes();
    }

    public void validate(MultipartFile file) {

        if (file == null || file.isEmpty()) {
            throw new InvalidVideoException(
                    "Video file must not be empty"
            );
        }

        if (file.getSize() > maxFileSize) {
            throw new InvalidVideoException(
                    "Video exceeds the maximum allowed file size"
            );
        }

        String filename = file.getOriginalFilename();

        if (filename == null ||
                !filename.toLowerCase(Locale.ROOT).endsWith(".mp4")) {

            throw new InvalidVideoException(
                    "Only MP4 video files are allowed"
            );
        }

        String contentType = file.getContentType();

        if (!"video/mp4".equalsIgnoreCase(contentType)) {
            throw new InvalidVideoException(
                    "Only video/mp4 content type is allowed"
            );
        }
        validateFileSignature(file);
    }


    private void validateFileSignature(MultipartFile file) {

        try (InputStream inputStream = file.getInputStream()) {

            byte[] header = inputStream.readNBytes(12);

            if (header.length < 12 ||
                    header[4] != 'f' ||
                    header[5] != 't' ||
                    header[6] != 'y' ||
                    header[7] != 'p') {

                throw new InvalidVideoException(
                        "Invalid MP4 file signature"
                );
            }

        }  catch (IOException e) {

        throw new StorageException(
                "Unable to read video file", e
        );
    }
    }
}