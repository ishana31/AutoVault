package com.autovault;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class AutoVaultApplication {

    public static void main(String[] args) {
        SpringApplication.run(AutoVaultApplication.class, args);
    }
}
