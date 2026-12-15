
package com.pricecompare.pricecompare_backend.integration.dataforseo;

import tools.jackson.databind.JsonNode;

import com.pricecompare.pricecompare_backend.config.ProviderProperties;
import com.pricecompare.pricecompare_backend.enums.OfferAvailability;
import com.pricecompare.pricecompare_backend.exception.ProviderIntegrationException;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderProduct;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderSearchRequest;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderSearchResult;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderUrlUtils;
import com.pricecompare.pricecompare_backend.integration.provider.ShoppingProvider;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Component
public class DataForSeoAdapter implements ShoppingProvider {

    private static final Logger log =
            LoggerFactory.getLogger(DataForSeoAdapter.class);

    private final WebClient webClient;
    private final ProviderProperties properties;

    public DataForSeoAdapter(
            @Qualifier("dataForSeoWebClient") WebClient webClient,
            ProviderProperties properties
    ) {
        this.webClient = webClient;
        this.properties = properties;
    }

    @Override
    public String getProviderName() {
        return "DATAFORSEO";
    }

    @Override
    public boolean isEnabled() {
        return properties.getDataforseo().isEnabled();
    }

    @Override
    public Mono<ProviderSearchResult> search(ProviderSearchRequest request) {

        if (!isEnabled()) {
            return Mono.error(
                    new ProviderIntegrationException(
                            "DataForSEO integration is disabled."
                    )
            );
        }

        String login = properties.getDataforseo().getLogin();
        String password = properties.getDataforseo().getPassword();

        if (login == null || login.isBlank()
                || password == null || password.isBlank()) {

            return Mono.error(
                    new ProviderIntegrationException(
                            "DataForSEO API credentials are not configured."
                    )
            );
        }

        Map<String, Object> task = Map.of(
                "keyword", request.query(),
                "location_name",
                request.location() == null
                        ? properties.getDataforseo().getLocationName()
                        : request.location(),
                "language_name",
                request.language() == null
                        ? properties.getDataforseo().getLanguageName()
                        : request.language(),
                "depth", properties.getDataforseo().getDepth()
        );

        log.info(
                "Submitting DataForSEO shopping task for query: {}",
                request.query()
        );

        return webClient.post()
                .uri("/v3/merchant/google/products/task_post")
                .bodyValue(List.of(task))
                .retrieve()
                .bodyToMono(JsonNode.class)
                .flatMap(response -> {

                    String taskId = extractTaskId(response);

                    log.info(
                            "DataForSEO task submitted successfully. Task ID: {}",
                            taskId
                    );

                    return waitForTask(taskId, request.query());
                })
                .onErrorMap(
                        error -> !(error instanceof ProviderIntegrationException),
                        error -> {

                            log.error(
                                    "DataForSEO search failed.",
                                    error
                            );

                            return new ProviderIntegrationException(
                                    "DataForSEO search failed: "
                                            + error.getMessage(),
                                    error
                            );
                        }
                );
    }

    private String extractTaskId(JsonNode response) {

        if (response.path("status_code").asInt() != 20000) {

            throw new ProviderIntegrationException(
                    "DataForSEO task submission failed: "
                            + response.path("status_message").asText()
            );
        }

        JsonNode tasks = response.path("tasks");

        if (!tasks.isArray() || tasks.isEmpty()) {

            throw new ProviderIntegrationException(
                    "DataForSEO did not return a task."
            );
        }

        JsonNode firstTask = tasks.get(0);

        if (firstTask.path("status_code").asInt() >= 40000) {

            throw new ProviderIntegrationException(
                    "DataForSEO task error: "
                            + firstTask.path("status_message").asText()
            );
        }

        String taskId = firstTask.path("id").asText(null);

        if (taskId == null || taskId.isBlank()) {

            throw new ProviderIntegrationException(
                    "DataForSEO task ID is missing."
            );
        }

        return taskId;
    }


    private Mono<ProviderSearchResult> waitForTask(
            String taskId,
            String query
    ) {

        return Mono.defer(() ->

                        webClient.get()
                                .uri("/v3/merchant/google/products/tasks_ready")
                                .retrieve()
                                .bodyToMono(JsonNode.class)
                                .flatMap(response -> {

                                    if (response.path("status_code").asInt() != 20000) {

                                        log.error(
                                                "DataForSEO tasks_ready error. Task ID: {}, Response: {}",
                                                taskId,
                                                response
                                        );

                                        return Mono.error(
                                                new ProviderIntegrationException(
                                                        "DataForSEO tasks_ready failed: "
                                                                + response.path("status_message").asText()
                                                )
                                        );
                                    }

                                    JsonNode tasks = response.path("tasks");

                                    int readyTaskCount = 0;

                                    if (tasks.isArray()) {
                                        for (JsonNode task : tasks) {
                                            JsonNode results = task.path("result");

                                            if (results.isArray()) {
                                                readyTaskCount += results.size();
                                            }
                                        }
                                    }

                                    log.info(
                                            "DataForSEO polling. Target Task ID: {}, Ready results: {}",
                                            taskId,
                                            readyTaskCount
                                    );

                                    if (!isTaskReady(response, taskId)) {

                                        log.debug(
                                                "DataForSEO task is not ready yet. Task ID: {}",
                                                taskId
                                        );

                                        return Mono.empty();
                                    }

                                    log.info(
                                            "DataForSEO task is ready. Fetching results. Task ID: {}",
                                            taskId
                                    );

                                    return fetchTaskResult(taskId, query);
                                })
                )
                .repeatWhenEmpty(repeat ->
                        repeat.delayElements(Duration.ofSeconds(2))
                                .take(10)
                )
                .switchIfEmpty(
                        Mono.error(
                                new ProviderIntegrationException(
                                        "DataForSEO task " + taskId
                                                + " did not become ready within 20 seconds."
                                )
                        )
                );
    }


    private boolean isTaskReady(
            JsonNode response,
            String taskId
    ) {

        JsonNode tasks = response.path("tasks");

        if (!tasks.isArray()) {
            return false;
        }

        for (JsonNode task : tasks) {

            JsonNode results = task.path("result");

            if (!results.isArray()) {
                continue;
            }

            for (JsonNode result : results) {

                String readyTaskId = result.path("id").asText("");

                if (taskId.equals(readyTaskId)) {
                    return true;
                }
            }
        }

        return false;
    }

    private Mono<ProviderSearchResult> fetchTaskResult(
            String taskId,
            String query
    ) {

        return webClient.get()
                .uri(
                        "/v3/merchant/google/products/task_get/advanced/{id}",
                        taskId
                )
                .retrieve()
                .bodyToMono(JsonNode.class)
                .map(response -> mapResponse(response, query));
    }

    private ProviderSearchResult mapResponse(
            JsonNode response,
            String query
    ) {

        if (response.path("status_code").asInt() != 20000) {

            throw new ProviderIntegrationException(
                    "DataForSEO result retrieval failed: "
                            + response.path("status_message").asText()
            );
        }

        JsonNode tasks = response.path("tasks");

        if (!tasks.isArray() || tasks.isEmpty()) {

            throw new ProviderIntegrationException(
                    "DataForSEO returned no task results."
            );
        }

        JsonNode task = tasks.get(0);

        if (task.path("status_code").asInt() >= 40000) {

            throw new ProviderIntegrationException(
                    "DataForSEO task failed: "
                            + task.path("status_message").asText()
            );
        }

        JsonNode resultArray = task.path("result");

        List<ProviderProduct> products = new ArrayList<>();

        if (resultArray.isArray() && !resultArray.isEmpty()) {

            JsonNode items = resultArray.get(0).path("items");

            if (items.isArray()) {

                for (JsonNode item : items) {

                    ProviderProduct product = mapProduct(item);

                    if (product != null) {
                        products.add(product);
                    }
                }
            }
        }

        log.info(
                "DataForSEO returned {} valid products for query: {}",
                products.size(),
                query
        );

        return new ProviderSearchResult(
                getProviderName(),
                query,
                products,
                Instant.now(),
                true,
                null
        );
    }

    private ProviderProduct mapProduct(JsonNode item) {

        String title = getText(item, "title");

        BigDecimal price = getDecimal(item, "price");

        if (title == null || title.isBlank()
                || price == null || price.signum() < 0) {

            return null;
        }

        String imageUrl = null;

        JsonNode images = item.path("product_images");

        if (images.isArray() && !images.isEmpty()) {
            imageUrl = images.get(0).asText(null);
        }

        String delivery = getText(
                item.path("delivery_info"),
                "delivery_message"
        );

        String domain = getText(item, "domain");
        String seller = getText(item, "seller");
        if (seller == null) {
            seller = getText(item, "source");
        }
        if (seller == null) {
            seller = domain;
        }

        String productUrl = firstDirectVendorUrl(
                getText(item, "url"),
                getText(item, "seller_url"),
                getText(item, "marketplace_url"),
                getText(item, "shopping_url")
        );
        if (productUrl == null) {
            return null;
        }

        String resolvedDomain = ProviderUrlUtils.extractHostDomain(productUrl);
        if (resolvedDomain != null) {
            domain = resolvedDomain;
        }

        return new ProviderProduct(
                title,
                seller,
                domain,
                getText(item, "product_id"),
                price,
                getDecimal(item, "old_price"),
                getText(item, "currency"),
                productUrl,
                imageUrl,
                delivery,
                getProviderName(),
                OfferAvailability.UNKNOWN,
                getText(item, "description")
        );
    }

    private String firstDirectVendorUrl(String... candidates) {
        for (String candidate : candidates) {
            String resolved = ProviderUrlUtils.resolveDirectVendorUrl(candidate);
            if (resolved != null) {
                return resolved;
            }
        }
        return null;
    }

    private String getText(JsonNode node, String field) {

        JsonNode value = node.path(field);

        if (value.isMissingNode() || value.isNull()) {
            return null;
        }

        String text = value.asText();

        return text.isBlank() ? null : text;
    }

    private BigDecimal getDecimal(JsonNode node, String field) {

        JsonNode value = node.path(field);

        if (value.isNumber()) {
            return value.decimalValue();
        }

        if (value.isTextual()) {

            try {
                return new BigDecimal(value.asText().trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
