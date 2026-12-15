package com.pricecompare.pricecompare_backend.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Getter
@Setter
@ConfigurationProperties(prefix = "pricecompare.providers")
public class ProviderProperties {
    private SerpApi serpapi = new SerpApi();
    private DataForSeo dataforseo = new DataForSeo();
    private long cacheTtlMinutes = 15;

    @Getter
    @Setter
    public static class SerpApi {
        private String baseUrl = "https://serpapi.com";
        private String apiKey;
        private boolean enabled = false;
        private int maxImmersiveProducts = 4;
        private int organicFallbackThreshold = 8;
    }

    @Getter
    @Setter
    public static class DataForSeo {
        private String baseUrl = "https://api.dataforseo.com";
        private String login;
        private String password;
        private boolean enabled = false;
        private String locationName = "India";
        private String languageName = "English";
        private int depth = 40;
    }
}
