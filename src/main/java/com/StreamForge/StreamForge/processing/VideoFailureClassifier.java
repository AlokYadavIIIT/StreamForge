package com.StreamForge.StreamForge.processing;

import org.springframework.stereotype.Component;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeoutException;

@Component
public class VideoFailureClassifier {

    public boolean isRetryable(Throwable exception) {

        Objects.requireNonNull(
                exception,
                "Exception is required"
        );

        Set<Throwable> visited =
                Collections.newSetFromMap(
                        new IdentityHashMap<>()
                );

        Throwable current = exception;

        boolean retryable = false;

        while (current != null && visited.add(current)) {

            if (current instanceof InterruptedException) {
                return false;
            }

            if (current instanceof SocketTimeoutException
                    || current instanceof ConnectException
                    || current instanceof TimeoutException) {

                retryable = true;
            }

            current = current.getCause();
        }

        return retryable;
    }
}