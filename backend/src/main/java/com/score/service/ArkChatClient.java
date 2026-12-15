package com.score.service;

import com.score.config.AiProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Slf4j
@Component
@RequiredArgsConstructor
public class ArkChatClient {

    private final AiProperties properties;
    private RestClient restClient;

    public Optional<String> complete(List<Map<String, Object>> messages,
                                     int maxTokens, boolean jsonMode) {
        if (!properties.configured()) {
            return Optional.empty();
        }
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", properties.getModel());
            body.put("messages", messages);
            body.put("max_tokens", maxTokens);
            body.put("thinking", Map.of("type", "disabled"));
            body.put("stream", false);
            if (jsonMode) {
                body.put("response_format", Map.of("type", "json_object"));
            }

            JsonNode response = client().post()
                    .uri(properties.getBaseUrl() + "/chat/completions")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + properties.getApiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
            String content = response == null ? null
                    : response.path("choices").path(0).path("message").path("content").asString();
            return content == null || content.isBlank()
                    ? Optional.empty() : Optional.of(content);
        } catch (RestClientResponseException e) {
            log.warn("Ark request failed with status {}", e.getStatusCode().value());
            return Optional.empty();
        } catch (RestClientException e) {
            log.warn("Ark request failed: {}", e.getClass().getSimpleName());
            return Optional.empty();
        } catch (RuntimeException e) {
            log.warn("Ark response unreadable: {}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private RestClient client() {
        if (restClient == null) {
            SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(10_000);
            factory.setReadTimeout(properties.getTimeoutSeconds() * 1000);
            restClient = RestClient.builder().requestFactory(factory).build();
        }
        return restClient;
    }
}
