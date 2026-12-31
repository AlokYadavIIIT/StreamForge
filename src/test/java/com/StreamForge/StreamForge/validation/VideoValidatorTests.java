package com.StreamForge.StreamForge.validation;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import static org.junit.jupiter.api.Assertions.*;

import com.StreamForge.StreamForge.exception.InvalidVideoException;

import org.springframework.web.multipart.MultipartFile;

import static org.mockito.Mockito.*;

import java.io.ByteArrayInputStream;

import java.io.IOException;

import com.StreamForge.StreamForge.exception.StorageException;

class VideoValidatorTests {

    private final VideoValidator videoValidator =
            new VideoValidator("100MB");

    private static final byte[] MP4_HEADER = {
            0, 0, 0, 24,
            'f', 't', 'y', 'p',
            'i', 's', 'o', 'm',
            0, 0, 2, 0,
            'i', 's', 'o', 'm',
            'm', 'p', '4', '2'
    };

    @Test
    void shouldAcceptValidMp4Header() {

        // Arrange
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "video.mp4",
                "video/mp4",
                MP4_HEADER
        );

        // Act and Assert
        assertDoesNotThrow(
                () -> videoValidator.validate(file)
        );
    }

    @Test
    void shouldRejectNullFile() {

        InvalidVideoException exception =
                assertThrows(
                        InvalidVideoException.class,
                        () -> videoValidator.validate(null)
                );

        assertEquals(
                "Video file must not be empty",
                exception.getMessage()
        );
    }

    @Test
    void shouldRejectEmptyFile() {

        // Arrange
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "empty.mp4",
                "video/mp4",
                new byte[0]
        );

        // Act and Assert
        InvalidVideoException exception =
                assertThrows(
                        InvalidVideoException.class,
                        () -> videoValidator.validate(file)
                );

        assertEquals(
                "Video file must not be empty",
                exception.getMessage()
        );
    }

    @Test
    void shouldRejectOversizedFile() throws Exception {

        // Arrange
        MultipartFile file = mock(MultipartFile.class);

        when(file.isEmpty()).thenReturn(false);

        when(file.getSize())
                .thenReturn(101L * 1024 * 1024);

        // Act and Assert
        InvalidVideoException exception =
                assertThrows(
                        InvalidVideoException.class,
                        () -> videoValidator.validate(file)
                );

        assertEquals(
                "Video exceeds the maximum allowed file size",
                exception.getMessage()
        );

        // Verify fail-fast validation
        verify(file, never()).getInputStream();
    }

    @Test
    void shouldAcceptFileAtMaximumSize() throws Exception {

        // Arrange
        MultipartFile file = mock(MultipartFile.class);

        when(file.isEmpty()).thenReturn(false);

        when(file.getSize())
                .thenReturn(100L * 1024 * 1024);

        when(file.getOriginalFilename())
                .thenReturn("video.mp4");

        when(file.getContentType())
                .thenReturn("video/mp4");

        when(file.getInputStream())
                .thenReturn(
                        new ByteArrayInputStream(MP4_HEADER)
                );

        // Act and Assert
        assertDoesNotThrow(
                () -> videoValidator.validate(file)
        );

        verify(file).getInputStream();
    }

    @Test
    void shouldRejectInvalidFileExtension() {

        // Arrange
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "video.avi",
                "video/mp4",
                MP4_HEADER
        );

        // Act and Assert
        InvalidVideoException exception =
                assertThrows(
                        InvalidVideoException.class,
                        () -> videoValidator.validate(file)
                );

        assertEquals(
                "Only MP4 video files are allowed",
                exception.getMessage()
        );
    }

    @Test
    void shouldAcceptUppercaseMp4Extension() {

        // Arrange
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "VIDEO.MP4",
                "video/mp4",
                MP4_HEADER
        );

        // Act and Assert
        assertDoesNotThrow(
                () -> videoValidator.validate(file)
        );
    }

    @Test
    void shouldRejectNullFilename() throws Exception {

        // Arrange
        MultipartFile file = mock(MultipartFile.class);

        when(file.isEmpty()).thenReturn(false);

        when(file.getSize()).thenReturn(1024L);

        when(file.getOriginalFilename()).thenReturn(null);

        // Act and Assert
        InvalidVideoException exception =
                assertThrows(
                        InvalidVideoException.class,
                        () -> videoValidator.validate(file)
                );

        assertEquals(
                "Only MP4 video files are allowed",
                exception.getMessage()
        );

        verify(file, never()).getInputStream();
    }

    @Test
    void shouldRejectIncorrectMimeType() {

        // Arrange
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "video.mp4",
                "image/png",
                MP4_HEADER
        );

        // Act and Assert
        InvalidVideoException exception =
                assertThrows(
                        InvalidVideoException.class,
                        () -> videoValidator.validate(file)
                );

        assertEquals(
                "Only video/mp4 content type is allowed",
                exception.getMessage()
        );
    }

    @Test
    void shouldRejectMissingMimeType() {

        // Arrange
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "video.mp4",
                null,
                MP4_HEADER
        );

        // Act and Assert
        InvalidVideoException exception =
                assertThrows(
                        InvalidVideoException.class,
                        () -> videoValidator.validate(file)
                );

        assertEquals(
                "Only video/mp4 content type is allowed",
                exception.getMessage()
        );
    }

    @Test
    void shouldRejectFakeMp4Signature() {

        // Arrange
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "fake.mp4",
                "video/mp4",
                new byte[]{
                        0, 0, 0, 24,
                        'f', 'a', 'k', 'e',
                        'i', 's', 'o', 'm'
                }
        );

        // Act and Assert
        InvalidVideoException exception =
                assertThrows(
                        InvalidVideoException.class,
                        () -> videoValidator.validate(file)
                );

        assertEquals(
                "Invalid MP4 file signature",
                exception.getMessage()
        );
    }

    @Test
    void shouldRejectIncompleteFileHeader() {

        // Arrange
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "incomplete.mp4",
                "video/mp4",
                new byte[]{0, 0, 0, 24}
        );

        // Act and Assert
        InvalidVideoException exception =
                assertThrows(
                        InvalidVideoException.class,
                        () -> videoValidator.validate(file)
                );

        assertEquals(
                "Invalid MP4 file signature",
                exception.getMessage()
        );
    }

    @Test
    void shouldThrowStorageExceptionWhenInputStreamFails()
            throws IOException {

        // Arrange
        MultipartFile file = mock(MultipartFile.class);

        when(file.isEmpty()).thenReturn(false);

        when(file.getSize()).thenReturn(1024L);

        when(file.getOriginalFilename())
                .thenReturn("video.mp4");

        when(file.getContentType())
                .thenReturn("video/mp4");

        IOException ioException =
                new IOException("Simulated disk failure");

        when(file.getInputStream())
                .thenThrow(ioException);

        // Act and Assert
        StorageException exception =
                assertThrows(
                        StorageException.class,
                        () -> videoValidator.validate(file)
                );

        assertEquals(
                "Unable to read video file",
                exception.getMessage()
        );

        assertSame(ioException, exception.getCause());
    }







}