package com.techviz.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@Configuration
public class PasswordEncoderConfig {

    // Registers a single bcrypt-based PasswordEncoder bean so every class that needs to
    // hash or verify a password (registration, login, change-password, ...) injects the
    // same implementation from one place, without hardcoding BCryptPasswordEncoder itself.
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
