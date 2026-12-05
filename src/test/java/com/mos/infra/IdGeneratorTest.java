package com.mos.infra;

import com.mos.testsupport.UnitTest;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@UnitTest
class IdGeneratorTest {

    @Test
    void shouldGenerateStrictlyIncreasingUniqueIds() {
        IdGenerator generator = new IdGenerator(1, 1);
        long prev = 0L;
        for (int i = 0; i < 10_000; i++) {
            long current = generator.nextId();
            assertTrue(current > prev, "ID must be strictly increasing");
            prev = current;
        }
    }

    @Test
    void shouldGenerateUniqueIdsConcurrently() throws Exception {
        IdGenerator generator = new IdGenerator(2, 3);
        int threadCount = 8;
        int perThread = 1_000;
        Set<Long> ids = ConcurrentHashMap.newKeySet();
        CountDownLatch startLatch = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();

        try (ExecutorService pool = Executors.newFixedThreadPool(threadCount)) {
            for (int t = 0; t < threadCount; t++) {
                futures.add(pool.submit(() -> {
                    startLatch.await();
                    for (int i = 0; i < perThread; i++) {
                        ids.add(generator.nextId());
                    }
                    return null;
                }));
            }
            startLatch.countDown();
            for (Future<?> future : futures) {
                future.get();
            }
        }

        assertEquals(threadCount * perThread, ids.size());
    }

    @Test
    void shouldRejectInvalidWorkerOrDatacenterId() {
        assertThrows(IllegalArgumentException.class, () -> new IdGenerator(-1, 1));
        assertThrows(IllegalArgumentException.class, () -> new IdGenerator(32, 1));
        assertThrows(IllegalArgumentException.class, () -> new IdGenerator(1, -1));
        assertThrows(IllegalArgumentException.class, () -> new IdGenerator(1, 32));
    }
}
