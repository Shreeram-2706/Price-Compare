package com.pricecompare.pricecompare_backend.scraping;

import com.pricecompare.pricecompare_backend.config.VendorAdapterProperties;
import com.pricecompare.pricecompare_backend.discovery.DiscoveryDiagnosticStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;

/**
 * Reusable HTTP HTML fetcher for Phase 2 discovery and scraping.
 * Respects HTTP access controls and never attempts to bypass CAPTCHAs or authentication gates.
 */
@Component
public class HttpPageFetcher {

    private static final Logger log = LoggerFactory.getLogger(HttpPageFetcher.class);
    private static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 PriceCompareBot/1.0";

    private final WebClient webClient;
    private final Duration timeout;

    public HttpPageFetcher(
            @Qualifier("discoveryWebClient") WebClient webClient,
            VendorAdapterProperties properties
    ) {
        this.webClient = webClient;
        int timeoutSec = properties != null ? Math.max(2, properties.getRequestTimeoutSeconds()) : 8;
        this.timeout = Duration.ofSeconds(timeoutSec);
    }

    public record FetchOutcome(
            int httpStatus,
            String html,
            DiscoveryDiagnosticStatus status,
            String reason
    ) {
        public boolean isUsable() {
            return status == DiscoveryDiagnosticStatus.SUCCESS && html != null && !html.isBlank();
        }
    }

    public Mono<FetchOutcome> fetchWithDiagnostics(String url) {
        if (url == null || url.isBlank()) {
            return Mono.just(new FetchOutcome(0, "", DiscoveryDiagnosticStatus.EMPTY_PAGE, "URL is blank"));
        }
        return webClient.get()
                .uri(URI.create(url))
                .header(HttpHeaders.USER_AGENT, USER_AGENT)
                .header(HttpHeaders.ACCEPT, "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header(HttpHeaders.ACCEPT_LANGUAGE, "en-IN,en;q=0.9")
                .exchangeToMono(response -> {
                    int code = response.statusCode().value();
                    if (code == 401 || code == 403 || code == 429) {
                        return response.releaseBody().thenReturn(
                                new FetchOutcome(code, "", DiscoveryDiagnosticStatus.HTTP_BLOCKED, "HTTP " + code + " access blocked")
                        );
                    }
                    if (response.statusCode().isError()) {
                        return response.releaseBody().thenReturn(
                                new FetchOutcome(code, "", DiscoveryDiagnosticStatus.HTTP_ERROR, "HTTP " + code + " error")
                        );
                    }
                    return response.bodyToMono(String.class)
                            .defaultIfEmpty("")
                            .map(body -> classifyBody(code, body));
                })
                .timeout(timeout)
                .onErrorResume(error -> Mono.just(
                        new FetchOutcome(0, "", DiscoveryDiagnosticStatus.HTTP_ERROR,
                                error.getClass().getSimpleName() + ": " + error.getMessage())
                ));
    }

    static FetchOutcome classifyBody(int code, String body) {
        if (body == null || body.isBlank()) {
            return new FetchOutcome(code, "", DiscoveryDiagnosticStatus.EMPTY_PAGE, "Response body is empty");
        }
        if (isChallengeOrBlockedPage(body)) {
            return new FetchOutcome(code, "", DiscoveryDiagnosticStatus.HTTP_BLOCKED, "CAPTCHA or bot-challenge detected");
        }
        if (isJavaScriptOnlyShell(body)) {
            return new FetchOutcome(code, body, DiscoveryDiagnosticStatus.JAVASCRIPT_REQUIRED, "Client-side JavaScript rendering required (empty SPA/autoExport shell)");
        }
        return new FetchOutcome(code, body, DiscoveryDiagnosticStatus.SUCCESS, null);
    }

    static boolean isJavaScriptOnlyShell(String html) {
        if (html == null) return false;
        if (html.contains("\"autoExport\":true") && html.contains("\"pageProps\":{}")) {
            return true;
        }
        String lower = html.toLowerCase(Locale.ROOT);
        return html.length() < 4000
                && (lower.contains("enable javascript") || lower.contains("id=\"root\"></div>") || lower.contains("id=\"app\"></div>"));
    }

    public Mono<String> fetchHtml(String url) {
        return fetchWithDiagnostics(url)
                .flatMap(outcome -> outcome.isUsable() ? Mono.just(outcome.html()) : Mono.empty());
    }

    public Mono<String> fetchPlainText(String url) {
        if (url == null || url.isBlank()) {
            return Mono.empty();
        }
        return webClient.get()
                .uri(URI.create(url))
                .header(HttpHeaders.USER_AGENT, USER_AGENT)
                .retrieve()
                .bodyToMono(String.class)
                .timeout(Duration.ofSeconds(4))
                .onErrorResume(error -> Mono.empty());
    }

    static boolean isChallengeOrBlockedPage(String html) {
        if (html == null || html.isBlank()) {
            return true;
        }
        if (html.length() < 1200) {
            String lower = html.toLowerCase(Locale.ROOT);
            return lower.contains("captcha")
                    || lower.contains("verify you are human")
                    || lower.contains("access denied")
                    || lower.contains("robot check");
        }
        String headLower = html.substring(0, Math.min(4000, html.length())).toLowerCase(Locale.ROOT);
        return headLower.contains("<title>robot check</title>")
                || headLower.contains("cf-turnstile")
                || headLower.contains("g-recaptcha");
    }
}
