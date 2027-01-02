package com.StreamForge.StreamForge.processing;

import org.junit.jupiter.api.Test;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HlsRenditionSelectorTests {

    private final HlsRenditionSelector selector =
            new HlsRenditionSelector(
                    800, 1400, 2800, 5000
            );

    private List<Integer> heights(int sourceHeight) {

        return selector.selectRenditions(sourceHeight)
                .stream()
                .map(HlsRendition::height)
                .toList();
    }

    @Test
    void shouldSelectAllRenditionsFor1080p() {

        assertEquals(
                List.of(360, 480, 720, 1080),
                heights(1080)
        );
    }

    @Test
    void shouldLimit4kVideoTo1080p() {

        assertEquals(
                List.of(360, 480, 720, 1080),
                heights(2160)
        );
    }

    @Test
    void shouldSelectThreeRenditionsFor720p() {

        assertEquals(
                List.of(360, 480, 720),
                heights(720)
        );
    }

    @Test
    void shouldSelectTwoRenditionsFor480p() {

        assertEquals(
                List.of(360, 480),
                heights(480)
        );
    }

    @Test
    void shouldSelectSingleRenditionFor408p() {

        assertEquals(
                List.of(360),
                heights(408)
        );
    }

    @Test
    void shouldSelectSingleRenditionFor360p() {

        assertEquals(
                List.of(360),
                heights(360)
        );
    }

    @Test
    void shouldPreserveLowResolutionVideo() {

        assertEquals(
                List.of(240),
                heights(240)
        );
    }

    @Test
    void shouldRoundOddFallbackHeightDown() {

        assertEquals(
                List.of(240),
                heights(241)
        );
    }

    @Test
    void shouldRejectInvalidSourceHeight() {

        assertThrows(
                IllegalArgumentException.class,
                () -> selector.selectRenditions(0)
        );
    }

    @Test
    void shouldUseConfiguredBitrates() {

        List<Integer> bitrates =
                selector.selectRenditions(1080)
                        .stream()
                        .map(HlsRendition::videoBitrateKbps)
                        .toList();

        assertEquals(
                List.of(800, 1400, 2800, 5000),
                bitrates
        );
    }

    @Test
    void shouldGenerateCorrectRenditionName() {

        HlsRendition rendition =
                new HlsRendition(720, 2800, 128);

        assertEquals("720p", rendition.name());
    }

    @Test
    void shouldRejectInvalidRenditionConfiguration() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new HlsRendition(361, 800, 96)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> new HlsRendition(360, 0, 96)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> new HlsRendition(360, 800, 0)
        );
    }
}