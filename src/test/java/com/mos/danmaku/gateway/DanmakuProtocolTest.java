package com.mos.danmaku.gateway;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
}
