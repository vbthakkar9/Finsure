package com.finsure;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class FinsureApplication {

    public static void main(String[] args) {
        SpringApplication.run(FinsureApplication.class, args);
    }
}
