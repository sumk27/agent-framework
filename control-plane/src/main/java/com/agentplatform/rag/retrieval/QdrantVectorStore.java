package com.agentplatform.rag.retrieval;

import com.agentplatform.rag.model.ChunkAcl;
import com.agentplatform.rag.model.RAGChunk;
import com.agentplatform.rag.model.RAGSearchResult;
import com.agentplatform.security.rbac.RBACManager;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

/**
 * Production Qdrant Vector Store integration with native REST API communication,
 * metadata payload filtering for tenant isolation and RBAC authorization,
 * and resilient in-memory local fallback.
 */
public class QdrantVectorStore implements VectorStore {

    private static final Logger log = LoggerFactory.getLogger(QdrantVectorStore.class);

    private final String qdrantUrl;
    private final String collectionName;
    private final int vectorDimension;
    private final InMemoryVectorStore fallback;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private volatile boolean isConnected = false;

    public QdrantVectorStore(String qdrantUrl, String collectionName, int vectorDimension) {
        this.qdrantUrl = qdrantUrl.replaceAll("/+$", "");
        this.collectionName = collectionName;
        this.vectorDimension = vectorDimension;
        this.fallback = new InMemoryVectorStore();
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(1200))
            .build();
        this.objectMapper = new ObjectMapper();
        initCollection();
    }

    public boolean isConnected() {
        return isConnected;
    }

    private synchronized void initCollection() {
        try {
            HttpRequest checkReq = HttpRequest.newBuilder()
                .uri(URI.create(qdrantUrl + "/collections/" + collectionName))
                .timeout(Duration.ofSeconds(2))
                .GET()
                .build();
            HttpResponse<String> resp = httpClient.send(checkReq, HttpResponse.BodyHandlers.ofString());

            if (resp.statusCode() == 200) {
                this.isConnected = true;
                log.info("Connected to Qdrant collection '{}' at {}", collectionName, qdrantUrl);
                return;
            }

            if (resp.statusCode() == 404) {
                // Create collection
                Map<String, Object> body = Map.of(
                    "vectors", Map.of(
                        "size", vectorDimension,
                        "distance", "Cosine"
                    )
                );
                HttpRequest createReq = HttpRequest.newBuilder()
                    .uri(URI.create(qdrantUrl + "/collections/" + collectionName))
                    .header("Content-Type", "application/json")
                    .timeout(Duration.ofSeconds(3))
                    .PUT(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                    .build();
                HttpResponse<String> createResp = httpClient.send(createReq, HttpResponse.BodyHandlers.ofString());
                if (createResp.statusCode() == 200) {
                    this.isConnected = true;
                    log.info("Created and connected to Qdrant collection '{}' at {}", collectionName, qdrantUrl);
                    return;
                }
            }
        } catch (Exception e) {
            log.info("Qdrant service unreachable at {} - falling back to resilient in-memory vector store: {}", qdrantUrl, e.getMessage());
        }
        this.isConnected = false;
    }

    @Override
    public void upsert(List<RAGChunk> chunks) {
        fallback.upsert(chunks);

        if (!isConnected || chunks.isEmpty()) {
            return;
        }

        try {
            List<Map<String, Object>> points = new ArrayList<>();
            for (RAGChunk chunk : chunks) {
                String pointId = UUID.nameUUIDFromBytes(chunk.chunkId().getBytes(StandardCharsets.UTF_8)).toString();
                Map<String, Object> payload = new HashMap<>();
                payload.put("chunkId", chunk.chunkId());
                payload.put("documentId", chunk.documentId());
                payload.put("documentHash", chunk.documentHash());
                payload.put("chunkHash", chunk.chunkHash());
                payload.put("content", chunk.content());
                payload.put("metadata", chunk.metadata());
                payload.put("tenantId", chunk.tenantId());
                payload.put("classificationLevel", chunk.acl().classificationLevel().name());
                payload.put("allowedGroups", chunk.acl().allowedGroups());
                payload.put("allowedRoles", chunk.acl().allowedRoles());
                payload.put("allowedUsers", chunk.acl().allowedUsers());
                if (chunk.acl().ownerGroup() != null) {
                    payload.put("ownerGroup", chunk.acl().ownerGroup());
                }
                if (chunk.parentChunkId() != null) {
                    payload.put("parentChunkId", chunk.parentChunkId());
                }

                points.add(Map.of(
                    "id", pointId,
                    "vector", chunk.vector(),
                    "payload", payload
                ));
            }

            String json = objectMapper.writeValueAsString(Map.of("points", points));
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(qdrantUrl + "/collections/" + collectionName + "/points?wait=true"))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(5))
                .PUT(HttpRequest.BodyPublishers.ofString(json))
                .build();

            HttpResponse<String> resp = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) {
                log.warn("Failed to upsert points to Qdrant (HTTP {}): {}", resp.statusCode(), resp.body());
            }
        } catch (Exception e) {
            log.warn("Error upserting points to Qdrant: {}", e.getMessage());
        }
    }

    @Override
    public void delete(String tenantId, List<String> chunkIds) {
        fallback.delete(tenantId, chunkIds);

        if (!isConnected || chunkIds.isEmpty()) {
            return;
        }

        try {
            List<String> pointIds = chunkIds.stream()
                .map(id -> UUID.nameUUIDFromBytes(id.getBytes(StandardCharsets.UTF_8)).toString())
                .toList();

            String json = objectMapper.writeValueAsString(Map.of("points", pointIds));
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(qdrantUrl + "/collections/" + collectionName + "/points/delete?wait=true"))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(5))
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();

            httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            log.warn("Error deleting points from Qdrant: {}", e.getMessage());
        }
    }

    @Override
    public List<RAGSearchResult> search(
        List<Float> queryVector,
        int topK,
        RBACManager.UserPrincipal principal,
        String tenantId
    ) {
        if (!isConnected) {
            return fallback.search(queryVector, topK, principal, tenantId);
        }

        try {
            Map<String, Object> searchPayload = Map.of(
                "vector", queryVector,
                "limit", topK * 2,
                "with_payload", true,
                "filter", Map.of(
                    "must", List.of(
                        Map.of(
                            "key", "tenantId",
                            "match", Map.of("value", tenantId)
                        )
                    )
                )
            );

            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(qdrantUrl + "/collections/" + collectionName + "/points/search"))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(4))
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(searchPayload)))
                .build();

            HttpResponse<String> resp = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 200) {
                JsonNode root = objectMapper.readTree(resp.body());
                JsonNode resultNode = root.path("result");
                if (resultNode.isArray()) {
                    List<RAGSearchResult> results = new ArrayList<>();
                    for (JsonNode point : resultNode) {
                        double score = point.path("score").asDouble();
                        JsonNode payload = point.path("payload");
                        String chunkId = payload.path("chunkId").asText();
                        String docId = payload.path("documentId").asText();
                        String docHash = payload.path("documentHash").asText("");
                        String chunkHash = payload.path("chunkHash").asText("");
                        String content = payload.path("content").asText();
                        String classLevel = payload.path("classificationLevel").asText("INTERNAL");

                        List<String> allowedGroups = new ArrayList<>();
                        for (JsonNode g : payload.path("allowedGroups")) {
                            allowedGroups.add(g.asText());
                        }
                        List<String> allowedRoles = new ArrayList<>();
                        for (JsonNode r : payload.path("allowedRoles")) {
                            allowedRoles.add(r.asText());
                        }
                        List<String> allowedUsers = new ArrayList<>();
                        for (JsonNode u : payload.path("allowedUsers")) {
                            allowedUsers.add(u.asText());
                        }
                        String ownerGroup = payload.hasNonNull("ownerGroup") ? payload.path("ownerGroup").asText() : null;
                        String parentChunkId = payload.hasNonNull("parentChunkId") ? payload.path("parentChunkId").asText() : null;

                        Map<String, String> metadata = new HashMap<>();
                        if (payload.has("metadata")) {
                            payload.path("metadata").fields().forEachRemaining(entry -> metadata.put(entry.getKey(), entry.getValue().asText()));
                        }

                        ChunkAcl acl = new ChunkAcl(
                            ownerGroup,
                            allowedGroups,
                            allowedRoles,
                            allowedUsers,
                            ChunkAcl.ClassificationLevel.valueOf(classLevel)
                        );

                        RAGChunk chunk = new RAGChunk(
                            chunkId, docId, docHash, chunkHash, content,
                            List.of(), metadata, acl, tenantId, parentChunkId
                        );

                        // Strict RBAC Pre-Filtering
                        if (RbacEvaluator.isAccessible(chunk, principal, tenantId)) {
                            results.add(new RAGSearchResult(chunk, score, RAGSearchResult.MatchSource.DENSE_VECTOR));
                        }
                    }

                    results.sort(Comparator.comparingDouble(RAGSearchResult::score).reversed());
                    return results.stream().limit(topK).toList();
                }
            }
        } catch (Exception e) {
            log.warn("Qdrant search error, falling back to in-memory: {}", e.getMessage());
        }

        return fallback.search(queryVector, topK, principal, tenantId);
    }

    @Override
    public int count(String tenantId) {
        return fallback.count(tenantId);
    }
}
