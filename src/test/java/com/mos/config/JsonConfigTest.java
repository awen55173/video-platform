package com.mos.config;

import com.mos.testsupport.IntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mos.common.BaseResponse;
import com.mos.common.ResultUtils;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@IntegrationTest
class JsonConfigTest {

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void shouldSerializeLongAsStringWhileKeepingIntAsNumber() throws Exception {
        long unsafeJsInt = 9007199254740993L; // 2^53 + 1
        SamplePayload payload = new SamplePayload(unsafeJsInt, unsafeJsInt + 1L, 42);
        BaseResponse<SamplePayload> response = ResultUtils.success(payload);

        String json = objectMapper.writeValueAsString(response);
        JsonNode root = objectMapper.readTree(json);

        assertTrue(root.get("code").isNumber());
        assertEquals(0, root.get("code").asInt());

        JsonNode data = root.get("data");
        assertTrue(data.get("boxedId").isTextual());
        assertEquals("9007199254740993", data.get("boxedId").asText());

        assertTrue(data.get("primitiveId").isTextual());
        assertEquals("9007199254740994", data.get("primitiveId").asText());

        assertTrue(data.get("count").isNumber());
        assertEquals(42, data.get("count").asInt());
    }

    record SamplePayload(Long boxedId, long primitiveId, int count) {
    }
}
