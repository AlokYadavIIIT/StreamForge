package com.StreamForge.StreamForge.exception;


public class InvalidVideoRequestException
        extends IllegalArgumentException {

    public InvalidVideoRequestException(String message) {
        super(message);
    }
}