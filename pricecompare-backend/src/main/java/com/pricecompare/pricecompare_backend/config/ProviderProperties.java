package com.pricecompare.pricecompare_backend.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Getter
@Setter
@ConfigurationProperties(prefix = "pricecompare.providers")
public class ProviderProperties {
    private long cacheTtlMinutes = 15;
    private long timeoutSeconds = 75;
}
