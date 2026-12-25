package com.rikkei.oms;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class OmsBackendApplication {
    public static void main(String[] args) {
        SpringApplication.run(OmsBackendApplication.class, args);
    }
}
