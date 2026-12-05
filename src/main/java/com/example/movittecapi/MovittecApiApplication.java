package com.example.movittecapi;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class MovittecApiApplication {

    public static void main(String[] args) {
        SpringApplication.run(MovittecApiApplication.class, args);
    }
}