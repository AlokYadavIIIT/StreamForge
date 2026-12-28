package com.StreamForge.StreamForge.dto;

import com.StreamForge.StreamForge.dto.request.VideoRequest;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VideoRequestTests {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setup() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void cleanup() {
        factory.close();
    }

    @Test
    void validRequestShouldPass() {

        VideoRequest request =
                new VideoRequest("College Vlog", null);

        assertTrue(validator.validate(request).isEmpty());
    }

    @Test
    void blankTitleShouldFail() {

        VideoRequest request =
                new VideoRequest("   ", "Description");

        assertFalse(validator.validate(request).isEmpty());
    }

    @Test
    void nullTitleShouldFail() {

        VideoRequest request =
                new VideoRequest(null, "Description");

        assertFalse(validator.validate(request).isEmpty());
    }

    @Test
    void oversizedTitleShouldFail() {

        VideoRequest request =
                new VideoRequest("a".repeat(201), null);

        assertFalse(validator.validate(request).isEmpty());
    }

    @Test
    void oversizedDescriptionShouldFail() {

        VideoRequest request =
                new VideoRequest(
                        "College Vlog",
                        "a".repeat(5001)
                );

        assertFalse(validator.validate(request).isEmpty());
    }
}