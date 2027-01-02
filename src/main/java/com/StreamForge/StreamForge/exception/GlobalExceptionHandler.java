package com.StreamForge.StreamForge.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler
        extends ResponseEntityExceptionHandler {

    private static final Logger log =
            LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(VideoNotFoundException.class)
    public ProblemDetail handleVideoNotFound(
            VideoNotFoundException ex) {

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.NOT_FOUND,
                ex.getMessage()
        );

        problem.setTitle("Video Not Found");

        return problem;
    }

    @ExceptionHandler(InvalidVideoRequestException.class)
    public ProblemDetail handleInvalidRequest(
            InvalidVideoRequestException ex) {

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST,
                ex.getMessage()
        );

        problem.setTitle("Invalid Video Request");

        return problem;
    }

    @ExceptionHandler(StorageException.class)
    public ProblemDetail handleStorageException(
            StorageException ex) {

        log.error("Video storage operation failed", ex);

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "Unable to complete the video storage operation."
        );

        problem.setTitle("Storage Error");

        return problem;
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {

        Map<String, String> errors = new LinkedHashMap<>();

        ex.getBindingResult()
                .getFieldErrors()
                .forEach(error -> errors.putIfAbsent(
                        error.getField(),
                        error.getDefaultMessage()
                ));

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                status,
                "One or more request fields are invalid."
        );

        problem.setTitle("Validation Failed");
        problem.setProperty("errors", errors);

        return handleExceptionInternal(
                ex, problem, headers, status, request
        );
    }

    @ExceptionHandler(HlsFileNotFoundException.class)
    public ProblemDetail handleHlsFileNotFound(
            HlsFileNotFoundException ex) {

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.NOT_FOUND,
                ex.getMessage()
        );

        problem.setTitle("HLS File Not Found");

        return problem;
    }

    @ExceptionHandler(VideoNotReadyException.class)
    public ProblemDetail handleVideoNotReady(
            VideoNotReadyException ex) {

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.CONFLICT,
                ex.getMessage()
        );

        problem.setTitle("Video Not Ready");

        return problem;
    }

    @ExceptionHandler(InvalidVideoException.class)
    public ProblemDetail handleInvalidVideo(
            InvalidVideoException ex) {

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST,
                ex.getMessage()
        );

        problem.setTitle("Invalid Video File");

        return problem;
    }

    @ExceptionHandler(VideoProcessingConflictException.class)
    public ProblemDetail handleProcessingConflict(
            VideoProcessingConflictException ex
    ) {

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.CONFLICT,
                ex.getMessage()
        );

        problem.setTitle("Video Processing Conflict");

        return problem;
    }

    @ExceptionHandler(ThumbnailNotFoundException.class)
    public ProblemDetail handleThumbnailNotFound(
            ThumbnailNotFoundException ex
    ) {

        ProblemDetail problem =
                ProblemDetail.forStatusAndDetail(
                        HttpStatus.NOT_FOUND,
                        ex.getMessage()
                );

        problem.setTitle("Thumbnail Not Found");

        return problem;
    }

}