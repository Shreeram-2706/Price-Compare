package com.pricecompare.pricecompare_backend.config;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.client.WebClient;

@Configuration
@EnableConfigurationProperties(ProviderProperties.class)
public class ProviderConfig {

    @Bean
    @Qualifier("serpApiWebClient")
    public WebClient serpApiWebClient(ProviderProperties properties) {

        return WebClient.builder()
                .baseUrl(properties.getSerpapi().getBaseUrl())
                .codecs(configurer -> configurer
                        .defaultCodecs()
                        .maxInMemorySize(10 * 1024 * 1024))
                .build();
    }

    @Bean
    @Qualifier("dataForSeoWebClient")
    public WebClient dataForSeoWebClient(ProviderProperties properties) {

        return WebClient.builder()
                .baseUrl(properties.getDataforseo().getBaseUrl())
                .codecs(configurer -> configurer
                        .defaultCodecs()
                        .maxInMemorySize(10 * 1024 * 1024))
                .defaultHeaders(headers -> {
                    String login = properties.getDataforseo().getLogin();
                    String password = properties.getDataforseo().getPassword();

                    if (login != null && !login.isBlank()
                            && password != null && !password.isBlank()) {
                        headers.setBasicAuth(login, password);
                    }
                })
                .build();
    }
}
