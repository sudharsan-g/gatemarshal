package com.gatemarshal;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Placeholder endpoint so the dashboard has something to call until the real API lands (T31). */
@RestController
public class InfoController {

    @GetMapping("/api/info")
    public Map<String, String> info() {
        return Map.of("name", "GateMarshal", "status", "skeleton");
    }
}
