package com.pricecompare.pricecompare_backend.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Getter
@Setter
@ConfigurationProperties(prefix = "pricecompare.gemini")
public class GeminiProperties {
    private boolean enabled = true;
    private String baseUrl = "https://generativelanguage.googleapis.com";
    private String apiKey;
    private String model = "gemini-2.5-flash";
    private long timeoutSeconds = 15;
}
