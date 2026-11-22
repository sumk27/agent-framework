package com.agentplatform.rag.pipeline;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Live embedding generator supporting OpenAI, Ollama, and local /v1/embeddings endpoints,
 * with fast deterministic fallback when endpoints are unreachable or unconfigured.
 */
public class LiveEmbeddingGenerator implements EmbeddingGenerator {

    private static final Logger log = LoggerFactory.getLogger(LiveEmbeddingGenerator.class);

    private final String endpointUrl;
    private final String model;
    private final String apiKey;
    private final int dimension;
    private final DeterministicEmbeddingGenerator fallback;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    public LiveEmbeddingGenerator(
        @Nullable String endpointUrl,
        String model,
        @Nullable String apiKey,
        int dimension
    ) {
        this.endpointUrl = endpointUrl != null ? endpointUrl.replaceAll("/+$", "") : "";
        this.model = model;
        this.apiKey = apiKey != null ? apiKey : "";
        this.dimension = dimension;
        this.fallback = new DeterministicEmbeddingGenerator(dimension);
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(1200))
            .build();
        this.objectMapper = new ObjectMapper();
    }

    @Override
    public int vectorDimension() {
        return dimension;
    }

    @Override
    public List<Float> generateEmbedding(String text) {
        if (endpointUrl.isBlank()) {
            return fallback.generateEmbedding(text);
        }

        try {
            String jsonPayload = objectMapper.writeValueAsString(Map.of(
                "model", model,
                "input", text
            ));

            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                .uri(URI.create(endpointUrl + "/v1/embeddings"))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(4))
                .POST(HttpRequest.BodyPublishers.ofString(jsonPayload));

            if (!apiKey.isBlank()) {
                reqBuilder.header("Authorization", "Bearer " + apiKey);
            }

            HttpResponse<String> response = httpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200) {
                JsonNode root = objectMapper.readTree(response.body());
                JsonNode data = root.path("data");
                if (data.isArray() && !data.isEmpty()) {
                    JsonNode emb = data.get(0).path("embedding");
                    if (emb.isArray()) {
                        List<Float> result = new ArrayList<>();
                        for (JsonNode val : emb) {
                            result.add((float) val.asDouble());
                        }
                        if (result.size() == dimension) {
                            return result;
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.debug("Live embedding request failed ({}), falling back to deterministic: {}", endpointUrl, e.getMessage());
        }

        return fallback.generateEmbedding(text);
    }
}
