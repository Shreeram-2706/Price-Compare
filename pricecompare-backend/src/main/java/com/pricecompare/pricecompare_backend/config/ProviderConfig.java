package com.pricecompare.pricecompare_backend.config;

import io.netty.resolver.DefaultAddressResolverGroup;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;

@Configuration
@EnableConfigurationProperties({ProviderProperties.class, GeminiProperties.class, VendorAdapterProperties.class})
public class ProviderConfig {
    private ReactorClientHttpConnector systemDnsConnector() {
        HttpClient httpClient = HttpClient.create()
                .resolver(DefaultAddressResolverGroup.INSTANCE)
                .followRedirect(true)
                .compress(true);
        return new ReactorClientHttpConnector(httpClient);
    }

    @Bean
    @Qualifier("geminiWebClient")
    public WebClient geminiWebClient(GeminiProperties properties) {
        return WebClient.builder()
                .clientConnector(systemDnsConnector())
                .baseUrl(properties.getBaseUrl())
                .codecs(configurer -> configurer
                        .defaultCodecs()
                        .maxInMemorySize(4 * 1024 * 1024))
                .build();
    }

    @Bean
    @Qualifier("discoveryWebClient")
    public WebClient discoveryWebClient() {
        return WebClient.builder()
                .clientConnector(systemDnsConnector())
                .codecs(configurer -> configurer
                        .defaultCodecs()
                        .maxInMemorySize(8 * 1024 * 1024))
                .build();
    }
}
