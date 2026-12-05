package com.mos;

import com.mos.testsupport.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
@IntegrationTest
class MosApplicationTests {

    @Test
    void contextLoads() {
    }
}
