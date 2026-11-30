package com.mos;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Mos 视频社区后端应用入口
 */
@Slf4j
@SpringBootApplication
public class MosApplication {

    public static void main(String[] args) {
        SpringApplication.run(MosApplication.class, args);
        log.info("Mos application started successfully");
    }
}
