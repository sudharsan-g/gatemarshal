package com.gatemarshal;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ClockConfig {

    /** One clock for the app, so tests can fix time (token expiry, JWT timestamps). */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
