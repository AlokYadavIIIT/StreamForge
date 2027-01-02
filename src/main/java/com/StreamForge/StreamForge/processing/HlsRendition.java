package com.StreamForge.StreamForge.processing;

public record HlsRendition(
        int height,
        int videoBitrateKbps,
        int audioBitrateKbps
) {

    public HlsRendition {
        if (height < 2 || height % 2 != 0
                || videoBitrateKbps <= 0
                || audioBitrateKbps <= 0) {

            throw new IllegalArgumentException(
                    "Invalid HLS rendition configuration"
            );
        }
    }

    public String name() {
        return height + "p";
    }
}