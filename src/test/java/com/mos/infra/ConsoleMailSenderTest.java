package com.mos.infra;

import com.mos.testsupport.SliceTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SliceTest
class ConsoleMailSenderTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(ConsoleMailSender.class);

    @Test
    void registersOnlyUnderLocalAndTestProfiles() {
        contextRunner.withPropertyValues("spring.profiles.active=local")
                .run(context -> assertTrue(context.containsBean("consoleMailSender")));

        contextRunner.withPropertyValues("spring.profiles.active=test")
                .run(context -> assertTrue(context.containsBean("consoleMailSender")));

        contextRunner.withPropertyValues("spring.profiles.active=prod")
                .run(context -> assertFalse(context.containsBean("consoleMailSender")));
    }
}
