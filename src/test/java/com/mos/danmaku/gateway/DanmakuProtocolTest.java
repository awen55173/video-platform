package com.mos.danmaku.gateway;

import com.mos.testsupport.UnitTest;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@UnitTest
class DanmakuProtocolTest {

    @Test
    void parsesValidRoomVideoIds() {
        assertEquals(Optional.of(1L),
                DanmakuProtocol.parseRoomVideoId("/ws/bulletScreen", "/ws/bulletScreen/1"));
        assertEquals(Optional.of(200001L),
                DanmakuProtocol.parseRoomVideoId("/ws/bulletScreen/", "/ws/bulletScreen/200001"));
        assertEquals(Optional.of(Long.MAX_VALUE),
                DanmakuProtocol.parseRoomVideoId("/ws/bulletScreen", "/ws/bulletScreen/" + Long.MAX_VALUE));
    }

    @Test
    void rejectsInvalidRoomPaths() {
        for (String uri : new String[]{
                null,
                "",
                "/ws/bulletScreen",
                "/ws/bulletScreen/",
                "/ws/bulletScreen/0",
                "/ws/bulletScreen/01",
                "/ws/bulletScreen/-1",
                "/ws/bulletScreen/abc",
                "/ws/bulletScreen/200001?token=secret",
                "/ws/bulletScreen/200001/extra",
                "/ws/bulletScreen/9999999999999999999",
                "/other/200001"
        }) {
            assertTrue(DanmakuProtocol.parseRoomVideoId("/ws/bulletScreen", uri).isEmpty(),
                    "Expected empty for uri: " + uri);
        }
    }

    @Test
    void normalizesValidColorsAndRejectsInvalidColors() {
        assertEquals(Optional.of("#FFFFFF"), DanmakuProtocol.normalizeColor(null));
        assertEquals(Optional.of("#FFFFFF"), DanmakuProtocol.normalizeColor("   "));
        assertEquals(Optional.of("#A1B2C3"), DanmakuProtocol.normalizeColor(" #a1b2c3 "));

        for (String badColor : new String[]{"FFFFFF", "#FFF", "#12345G", "#1234567", "red"}) {
            assertTrue(DanmakuProtocol.normalizeColor(badColor).isEmpty(),
                    "Expected empty for color: " + badColor);
        }
    }
}
