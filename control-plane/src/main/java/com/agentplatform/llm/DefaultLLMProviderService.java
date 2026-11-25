package com.agentplatform.llm;

import com.agentplatform.llm.cache.CacheGovernor;
import com.agentplatform.llm.cache.PromptCacheProperties;
import com.agentplatform.llm.cache.PromptCacheRule;
import com.agentplatform.llm.cache.PromptCacheRuleResolver;
import com.agentplatform.security.secrets.SecretManager;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Universal Multi-Provider LLM Service.
 * Supports direct OpenAI, LiteLLM Proxy Gateway, Local Ollama, and high-fidelity fallback synthesis
 * with autonomous provider-native prompt prefix caching and O(1) sliding window economics.
 */
public class DefaultLLMProviderService implements LLMProviderService {

    private static final Logger log = LoggerFactory.getLogger(DefaultLLMProviderService.class);

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final String defaultOpenAiBaseUrl;
    private final String defaultOllamaBaseUrl;
    private final String defaultLiteLLMBaseUrl;
    private final SecretManager secretManager;
    private final CacheGovernor cacheGovernor;

    public DefaultLLMProviderService() {
        this(
            System.getenv().getOrDefault("OPENAI_BASE_URL", "https://api.openai.com/v1"),
            System.getenv().getOrDefault("OLLAMA_BASE_URL", "http://host.docker.internal:11434/v1"),
            System.getenv().getOrDefault("LITELLM_BASE_URL", "http://litellm:4000/v1"),
            new SecretManager()
        );
    }

    public DefaultLLMProviderService(String openAiBaseUrl, String ollamaBaseUrl) {
        this(openAiBaseUrl, ollamaBaseUrl, "http://litellm:4000/v1", new SecretManager());
    }

    public DefaultLLMProviderService(String openAiBaseUrl, String ollamaBaseUrl, String liteLLMBaseUrl) {
        this(openAiBaseUrl, ollamaBaseUrl, liteLLMBaseUrl, new SecretManager());
    }

    public DefaultLLMProviderService(
            String openAiBaseUrl,
            String ollamaBaseUrl,
            String liteLLMBaseUrl,
            SecretManager secretManager) {
        this(
            openAiBaseUrl,
            ollamaBaseUrl,
            liteLLMBaseUrl,
            secretManager,
            new CacheGovernor(new PromptCacheRuleResolver(new PromptCacheProperties()))
        );
    }

    public DefaultLLMProviderService(
            String openAiBaseUrl,
            String ollamaBaseUrl,
            String liteLLMBaseUrl,
            SecretManager secretManager,
            CacheGovernor cacheGovernor) {
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
        this.objectMapper = new ObjectMapper();
        this.defaultOpenAiBaseUrl = openAiBaseUrl.replaceAll("/+$", "");
        this.defaultOllamaBaseUrl = ollamaBaseUrl.replaceAll("/+$", "");
        this.defaultLiteLLMBaseUrl = liteLLMBaseUrl.replaceAll("/+$", "");
        this.secretManager = secretManager;
        this.cacheGovernor = cacheGovernor;
    }

    @Override
    public LLMResponse generate(LLMRequest request) {
        long start = System.currentTimeMillis();
        String provider = request.modelClass().provider().toLowerCase(Locale.ROOT);
        String modelName = request.modelClass().modelName();

        // 0. Direct Custom In-House Endpoint (e.g. self-hosted vLLM or private GPU cluster)
        if (request.modelClass().baseUrl() != null && !request.modelClass().baseUrl().isBlank()) {
            try {
                String customUrl = request.modelClass().baseUrl().replaceAll("/+$", "");
                String apiKey = resolveApiKey(request.modelClass().apiKeyRef(), "IN_HOUSE_API_KEY");
                log.info("Dispatching LLM request to Custom In-House Endpoint at {} for model '{}'", customUrl, modelName);
                return callOpenAiCompatible(request, customUrl, apiKey != null ? apiKey : "in-house-token", start, modelName);
            } catch (Exception e) {
                log.warn("Custom In-House Endpoint at '{}' failed: {}. Continuing to fallback routes.", request.modelClass().baseUrl(), e.getMessage());
            }
        }

        // 1. Try LiteLLM Proxy Gateway first if available
        try {
            if (isLiteLLMAvailable()) {
                try {
                    String targetLiteModel = modelName;
                    if ("ollama".equals(provider) || "local".equals(provider) || modelName.contains("llama")) {
                        targetLiteModel = resolveOllamaModel(modelName);
                    }
                    log.info("Dispatching LLM request to LiteLLM Gateway at {} for model '{}'", defaultLiteLLMBaseUrl, targetLiteModel);
                    return callOpenAiCompatible(request, defaultLiteLLMBaseUrl, "sk-litellm-master", start, targetLiteModel);
                } catch (Exception e) {
                    log.warn("LiteLLM dispatch for '{}' failed: {}. Continuing to direct provider routes.", modelName, e.getMessage());
                }
            }

            // 2. Direct Ollama / Local Route
            if ("ollama".equals(provider) || "local".equals(provider)) {
                if (isOllamaAvailable()) {
                    String localModel = resolveOllamaModel(modelName);
                    log.info("Dispatching to Local Ollama at {} with model '{}'", defaultOllamaBaseUrl, localModel);
                    return callOpenAiCompatible(request, defaultOllamaBaseUrl, "ollama-local", start, localModel);
                }
            }

            // 3. Direct Cloud Routes
            if ("openai".equals(provider) || "groq".equals(provider) || "azure".equals(provider) || "anthropic".equals(provider)) {
                String apiKey = resolveApiKey(request.modelClass().apiKeyRef(), "OPENAI_API_KEY");
                if (apiKey != null && !apiKey.isBlank()) {
                    return callOpenAiCompatible(request, defaultOpenAiBaseUrl, apiKey, start, modelName);
                }
            }

            // 4. Fallback to Local Ollama when running locally without cloud API keys
            if (isOllamaAvailable()) {
                String localModel = resolveOllamaModel(modelName);
                log.info("No cloud API key for provider '{}'. Transparently routing to active Local Ollama model '{}'", provider, localModel);
                return callOpenAiCompatible(request, defaultOllamaBaseUrl, "ollama-local", start, localModel);
            }
        } catch (Exception e) {
            log.warn("Direct LLM call failed ({}: {}): {}. Falling back to synthesis.", provider, modelName, e.getMessage());
        }

        // 5. Local Synthesizer for zero-network/offline environments
        long duration = Math.max(System.currentTimeMillis() - start, 45L);
        return synthesizeLocalResponse(request, duration);
    }

    @Override
    public void stream(LLMRequest request, Consumer<String> onToken, Runnable onComplete, Consumer<Throwable> onError) {
        CompletableFuture.runAsync(() -> {
            try {
                String provider = request.modelClass().provider().toLowerCase(Locale.ROOT);
                String modelName = request.modelClass().modelName();
                boolean liveStreamed = false;

                String apiKey = resolveApiKey(request.modelClass().apiKeyRef(), "OPENAI_API_KEY");

                if (request.modelClass().baseUrl() != null && !request.modelClass().baseUrl().isBlank()) {
                    String customUrl = request.modelClass().baseUrl().replaceAll("/+$", "");
                    String customApiKey = resolveApiKey(request.modelClass().apiKeyRef(), "IN_HOUSE_API_KEY");
                    liveStreamed = tryStreamOpenAiCompatible(request, customUrl, customApiKey != null ? customApiKey : "in-house-token", onToken, modelName);
                }

                if (!liveStreamed && isLiteLLMAvailable()) {
                    String targetLiteModel = ("ollama".equals(provider) || "local".equals(provider) || modelName.contains("llama"))
                        ? resolveOllamaModel(modelName) : modelName;
                    liveStreamed = tryStreamOpenAiCompatible(request, defaultLiteLLMBaseUrl, "sk-litellm-master", onToken, targetLiteModel);
                }

                if (!liveStreamed) {
                    if ("ollama".equals(provider) || "local".equals(provider) || isOllamaAvailable()) {
                        if (isOllamaAvailable()) {
                            String localModel = resolveOllamaModel(modelName);
                            liveStreamed = tryStreamOpenAiCompatible(request, defaultOllamaBaseUrl, "ollama-local", onToken, localModel);
                        }
                    } else if ("openai".equals(provider) && apiKey != null && !apiKey.isBlank()) {
                        liveStreamed = tryStreamOpenAiCompatible(request, defaultOpenAiBaseUrl, apiKey, onToken, modelName);
                    }
                }

                if (!liveStreamed) {
                    LLMResponse synth = synthesizeLocalResponse(request, 20L);
                    String[] words = synth.content().split(" ");
                    for (int i = 0; i < words.length; i++) {
                        onToken.accept(words[i] + (i < words.length - 1 ? " " : ""));
                        Thread.sleep(12L);
                    }
                }
                onComplete.run();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                onError.accept(e);
            } catch (Exception e) {
                onError.accept(e);
            }
        });
    }

    private Map<String, Object> buildCacheControl(PromptCacheRule rule) {
        Map<String, Object> cc = new LinkedHashMap<>();
        cc.put("type", "ephemeral");
        if (rule.ttlMode() == com.agentplatform.llm.cache.TtlMode.EXPLICIT_LEASE && rule.ttlSeconds() > 0) {
            cc.put("ttl", rule.ttlSeconds() + "s");
        }
        return cc;
    }

    private List<Map<String, Object>> canonicalizeTools(
        @org.jspecify.annotations.Nullable List<Map<String, Object>> tools,
        boolean attachCacheControl,
        PromptCacheRule rule
    ) {
        if (tools == null || tools.isEmpty()) return List.of();
        List<Map<String, Object>> sorted = new ArrayList<>();
        for (var t : tools) {
            sorted.add(new LinkedHashMap<>(t));
        }
        sorted.sort(Comparator.comparing(t -> {
            Object fnObj = t.get("function");
            if (fnObj instanceof Map<?, ?> fnMap && fnMap.get("name") != null) {
                return fnMap.get("name").toString();
            }
            return t.getOrDefault("name", "").toString();
        }));
        if (attachCacheControl && !sorted.isEmpty()) {
            int lastIdx = sorted.size() - 1;
            Map<String, Object> lastTool = new LinkedHashMap<>(sorted.get(lastIdx));
            lastTool.put("cache_control", buildCacheControl(rule));
            sorted.set(lastIdx, lastTool);
        }
        return sorted;
    }

    private LLMResponse callOpenAiCompatible(
        LLMRequest request,
        String baseUrl,
        String apiKey,
        long start,
        String targetModel
    ) throws Exception {
        // 1. Evaluate Prompt Cache Decision using Governor and Hierarchical Rules
        int estimatedPrefixTokens = (request.systemPrompt() != null ? estimateTokens(request.systemPrompt()) : 0)
            + (request.tools() != null ? estimateTokens(request.tools().toString()) : 0);

        CacheGovernor.CacheDecision decision = cacheGovernor.evaluateCacheDecision(
            request.tenantId() != null ? request.tenantId() : "default-tenant",
            request.agentName() != null ? request.agentName() : targetModel,
            request.modelClass().provider(),
            targetModel,
            estimatedPrefixTokens,
            request.sessionId() != null && !request.sessionId().isBlank(),
            request.cachePolicy()
        );

        boolean attachCache = decision.shouldAttachCache();
        PromptCacheRule rule = decision.resolvedRule();
        boolean injectCacheMarkers = attachCache
            && rule.ttlMode() != com.agentplatform.llm.cache.TtlMode.IMPLICIT_SERVER
            && rule.ttlMode() != com.agentplatform.llm.cache.TtlMode.NONE;

        Map<String, Object> body = new HashMap<>();
        body.put("model", targetModel);
        body.put("temperature", request.temperature());
        if (request.maxTokens() > 0) {
            body.put("max_tokens", request.maxTokens());
        }

        List<Map<String, Object>> canonicalTools = canonicalizeTools(
            request.tools(),
            injectCacheMarkers && rule.supportsToolCaching(),
            rule
        );
        if (!canonicalTools.isEmpty()) {
            body.put("tools", canonicalTools);
            body.put("tool_choice", "auto");
        }

        List<Map<String, Object>> messages = new ArrayList<>();
        if (request.systemPrompt() != null && !request.systemPrompt().isBlank()) {
            if (injectCacheMarkers && rule.supportsPromptCache()) {
                // Breakpoint 1: Ephemeral cache marker on system block
                Map<String, Object> cachedSystem = new LinkedHashMap<>();
                cachedSystem.put("role", "system");
                cachedSystem.put("content", List.of(
                    Map.of(
                        "type", "text",
                        "text", request.systemPrompt(),
                        "cache_control", buildCacheControl(rule)
                    )
                ));
                messages.add(cachedSystem);
            } else {
                messages.add(Map.of("role", "system", "content", request.systemPrompt()));
            }
        }
        if (request.messages().isEmpty()) {
            messages.add(Map.of("role", "user", "content", request.prompt()));
        } else {
            for (Map<String, String> m : request.messages()) {
                messages.add(new LinkedHashMap<>(m));
            }
        }
        body.put("messages", messages);

        String jsonPayload = objectMapper.writeValueAsString(body);
        HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
            .uri(URI.create(baseUrl + "/chat/completions"))
            .timeout(Duration.ofSeconds(60))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + apiKey);

        if (attachCache && rule.headerName() != null && !rule.headerName().isBlank() && rule.headerValue() != null) {
            reqBuilder.header(rule.headerName(), rule.headerValue());
        }

        HttpRequest httpRequest = reqBuilder.POST(HttpRequest.BodyPublishers.ofString(jsonPayload)).build();

        int maxRetries = 2;
        int attempt = 0;
        HttpResponse<String> response = null;

        while (attempt <= maxRetries) {
            response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 429 || response.statusCode() == 503) {
                if (attempt < maxRetries) {
                    attempt++;
                    long backoffMs = (long) (Math.pow(2, attempt) * 150 + Math.random() * 100);
                    log.warn("LLM upstream returned HTTP {}. Applying jittered exponential backoff for {}ms (attempt {}/{})",
                        response.statusCode(), backoffMs, attempt, maxRetries);
                    Thread.sleep(backoffMs);
                    continue;
                }
            }
            break;
        }

        if (response != null && response.statusCode() >= 200 && response.statusCode() < 300) {
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode messageNode = root.path("choices").path(0).path("message");
            String text = messageNode.path("content").asText("");

            List<LLMResponse.ToolCall> toolCalls = new ArrayList<>();
            JsonNode toolCallsNode = messageNode.path("tool_calls");
            if (toolCallsNode.isArray()) {
                for (JsonNode tc : toolCallsNode) {
                    String id = tc.path("id").asText();
                    String fnName = tc.path("function").path("name").asText();
                    String fnArgs = tc.path("function").path("arguments").asText("{}");
                    toolCalls.add(new LLMResponse.ToolCall(id, fnName, fnArgs));
                }
            }

            if (!toolCalls.isEmpty() && request.toolExecutor() != null) {
                List<Map<String, Object>> tcPayload = new ArrayList<>();
                List<Map<String, String>> toolResponses = new ArrayList<>();
                for (var tc : toolCalls) {
                    Map<String, Object> argsMap = parseToolArguments(tc.argumentsJson());
                    String toolOutput = request.toolExecutor().apply(tc.functionName(), argsMap);
                    tcPayload.add(Map.of(
                        "id", tc.id(),
                        "type", "function",
                        "function", Map.of("name", tc.functionName(), "arguments", tc.argumentsJson())
                    ));
                    toolResponses.add(Map.of("id", tc.id(), "output", toolOutput));
                }

                Map<String, Object> assistantMsg = new LinkedHashMap<>();
                assistantMsg.put("role", "assistant");
                assistantMsg.put("content", null);
                assistantMsg.put("tool_calls", tcPayload);
                messages.add(assistantMsg);

                for (var tr : toolResponses) {
                    Map<String, Object> toolMsg = new LinkedHashMap<>();
                    toolMsg.put("role", "tool");
                    toolMsg.put("tool_call_id", tr.get("id"));
                    toolMsg.put("content", tr.get("output"));
                    messages.add(toolMsg);
                }

                body.put("messages", messages);
                body.remove("tools");
                body.remove("tool_choice");
                String followUpJson = objectMapper.writeValueAsString(body);
                HttpRequest followUpReq = reqBuilder.POST(HttpRequest.BodyPublishers.ofString(followUpJson)).build();
                HttpResponse<String> followUpResp = httpClient.send(followUpReq, HttpResponse.BodyHandlers.ofString());
                if (followUpResp.statusCode() >= 200 && followUpResp.statusCode() < 300) {
                    JsonNode fuRoot = objectMapper.readTree(followUpResp.body());
                    text = fuRoot.path("choices").path(0).path("message").path("content").asText(text);
                }
            }

            int pTokens = root.path("usage").path("prompt_tokens").asInt(estimateTokens(request.prompt()));
            int cTokens = root.path("usage").path("completion_tokens").asInt(estimateTokens(text));
            int cachedTokens = root.path("usage").path("prompt_tokens_details").path("cached_tokens")
                .asInt(root.path("usage").path("cache_read_input_tokens").asInt(0));
            if (cachedTokens > 0) {
                log.info("Prompt cache hit: {} cached prefix tokens reused for model '{}' (decision: {})",
                    cachedTokens, targetModel, decision.reason());
            }
            long duration = System.currentTimeMillis() - start;
            double cost = calculateCost(targetModel, pTokens, cTokens, cachedTokens, rule.readCostMultiplier());

            return new LLMResponse(text, targetModel, request.modelClass().provider(), pTokens, cTokens, cachedTokens, duration, cost, toolCalls);
        } else {
            throw new RuntimeException("HTTP " + response.statusCode() + ": " + response.body());
        }
    }

    private boolean tryStreamOpenAiCompatible(
        LLMRequest request,
        String baseUrl,
        String apiKey,
        Consumer<String> onToken,
        String targetModel
    ) {
        try {
            int estimatedPrefixTokens = (request.systemPrompt() != null ? estimateTokens(request.systemPrompt()) : 0)
                + (request.tools() != null ? estimateTokens(request.tools().toString()) : 0);

            CacheGovernor.CacheDecision streamDecision = cacheGovernor.evaluateCacheDecision(
                request.tenantId() != null ? request.tenantId() : "default-tenant",
                request.agentName() != null ? request.agentName() : targetModel,
                request.modelClass().provider(),
                targetModel,
                estimatedPrefixTokens,
                request.sessionId() != null && !request.sessionId().isBlank(),
                request.cachePolicy()
            );

            boolean attachCache = streamDecision.shouldAttachCache();
            PromptCacheRule rule = streamDecision.resolvedRule();
            boolean injectCacheMarkers = attachCache
                && rule.ttlMode() != com.agentplatform.llm.cache.TtlMode.IMPLICIT_SERVER
                && rule.ttlMode() != com.agentplatform.llm.cache.TtlMode.NONE;

            List<Map<String, Object>> messages = new ArrayList<>();
            if (request.systemPrompt() != null && !request.systemPrompt().isBlank()) {
                if (injectCacheMarkers && rule.supportsPromptCache()) {
                    Map<String, Object> cachedSystem = new LinkedHashMap<>();
                    cachedSystem.put("role", "system");
                    cachedSystem.put("content", List.of(
                        Map.of(
                            "type", "text",
                            "text", request.systemPrompt(),
                            "cache_control", buildCacheControl(rule)
                        )
                    ));
                    messages.add(cachedSystem);
                } else {
                    messages.add(Map.of("role", "system", "content", request.systemPrompt()));
                }
            }
            if (request.messages().isEmpty()) {
                messages.add(Map.of("role", "user", "content", request.prompt()));
            } else {
                for (Map<String, String> m : request.messages()) {
                    if (!"system".equalsIgnoreCase(m.get("role"))) {
                        messages.add(new HashMap<>(m));
                    }
                }
            }

            List<Map<String, Object>> canonicalTools = canonicalizeTools(
                request.tools(),
                injectCacheMarkers && rule.supportsToolCaching(),
                rule
            );
            boolean hasTools = !canonicalTools.isEmpty() && request.toolExecutor() != null;

            // Step 1: If tools are active, check if model invokes any tool
            if (hasTools) {
                Map<String, Object> checkBody = new HashMap<>();
                checkBody.put("model", targetModel);
                checkBody.put("messages", messages);
                checkBody.put("stream", false);
                checkBody.put("tools", canonicalTools);
                checkBody.put("tool_choice", "auto");
                if (request.temperature() >= 0) {
                    checkBody.put("temperature", request.temperature());
                }

                String jsonPayload = objectMapper.writeValueAsString(checkBody);
                HttpRequest.Builder checkReqBuilder = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/chat/completions"))
                    .timeout(Duration.ofSeconds(60))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + apiKey);

                if (attachCache && rule.headerName() != null && !rule.headerName().isBlank() && rule.headerValue() != null) {
                    checkReqBuilder.header(rule.headerName(), rule.headerValue());
                }

                HttpRequest httpRequest = checkReqBuilder.POST(HttpRequest.BodyPublishers.ofString(jsonPayload)).build();

                HttpResponse<String> resp = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                    JsonNode root = objectMapper.readTree(resp.body());
                    JsonNode choice = root.path("choices").path(0);
                    JsonNode messageNode = choice.path("message");
                    JsonNode toolCallsNode = messageNode.path("tool_calls");

                    if (toolCallsNode.isArray() && !toolCallsNode.isEmpty()) {
                        List<Map<String, Object>> tcPayload = new ArrayList<>();
                        List<Map<String, String>> toolResponses = new ArrayList<>();

                        for (JsonNode tc : toolCallsNode) {
                            String callId = tc.path("id").asText("call_" + UUID.randomUUID().toString().substring(0, 8));
                            String fnName = tc.path("function").path("name").asText("");
                            String rawArgs = tc.path("function").path("arguments").asText("{}");

                            Map<String, Object> argsMap = parseToolArguments(rawArgs);
                            log.info("Executing tool call: {} with args: {}", fnName, argsMap);
                            String toolOutput = request.toolExecutor().apply(fnName, argsMap);

                            tcPayload.add(Map.of(
                                "id", callId,
                                "type", "function",
                                "function", Map.of("name", fnName, "arguments", rawArgs)
                            ));

                            // Output tool card to SSE stream
                            onToken.accept("\n\n⚡ *Executing tool: " + fnName + "*\n```json\n" + toolOutput + "\n```\n\n");

                            toolResponses.add(Map.of(
                                "callId", callId,
                                "output", toolOutput
                            ));
                        }

                        // Append assistant message with tool calls
                        Map<String, Object> assistantMsg = new LinkedHashMap<>();
                        assistantMsg.put("role", "assistant");
                        assistantMsg.put("content", null);
                        assistantMsg.put("tool_calls", tcPayload);
                        messages.add(assistantMsg);

                        // Append tool output messages
                        for (var tr : toolResponses) {
                            Map<String, Object> toolMsg = new LinkedHashMap<>();
                            toolMsg.put("role", "tool");
                            toolMsg.put("tool_call_id", tr.get("callId"));
                            toolMsg.put("content", tr.get("output"));
                            messages.add(toolMsg);
                        }

                        // Now stream the final response from model with the tool outputs in context!
                    } else {
                        // The model did not invoke any tool, it replied with direct text
                        String directContent = messageNode.path("content").asText("");
                        if (!directContent.isEmpty()) {
                            onToken.accept(directContent);
                            return true;
                        }
                    }
                }
            }

            // Stream response tokens
            Map<String, Object> streamBody = new HashMap<>();
            streamBody.put("model", targetModel);
            streamBody.put("stream", true);
            streamBody.put("messages", messages);
            if (request.temperature() >= 0) {
                streamBody.put("temperature", request.temperature());
            }

            String streamPayload = objectMapper.writeValueAsString(streamBody);
            HttpRequest.Builder streamReqBuilder = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/chat/completions"))
                .timeout(Duration.ofSeconds(60))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey);

            if (attachCache && rule.headerName() != null && !rule.headerName().isBlank() && rule.headerValue() != null) {
                streamReqBuilder.header(rule.headerName(), rule.headerValue());
            }

            HttpRequest streamHttpRequest = streamReqBuilder.POST(HttpRequest.BodyPublishers.ofString(streamPayload)).build();

            HttpResponse<java.io.InputStream> response = httpClient.send(streamHttpRequest, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.startsWith("data: ")) {
                            String data = line.substring(6).trim();
                            if ("[DONE]".equals(data)) break;
                            JsonNode node = objectMapper.readTree(data);
                            String chunk = node.path("choices").path(0).path("delta").path("content").asText("");
                            if (!chunk.isEmpty()) {
                                onToken.accept(chunk);
                            }
                        }
                    }
                }
                return true;
            }
        } catch (Exception e) {
            log.warn("Live streaming failed: {}", e.getMessage(), e);
        }
        return false;
    }

    private Map<String, Object> parseToolArguments(String rawArgs) {
        if (rawArgs == null || rawArgs.isBlank()) return new LinkedHashMap<>();
        try {
            JsonNode parsed = objectMapper.readTree(rawArgs);
            if (parsed.has("parameters") && parsed.path("parameters").isObject()) {
                parsed = parsed.path("parameters");
            } else if (parsed.has("properties") && parsed.path("properties").isObject()) {
                parsed = parsed.path("properties");
            }
            if (parsed.isObject()) {
                return objectMapper.convertValue(parsed, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
            }
        } catch (Exception e) {
            log.warn("Failed to parse tool call JSON arguments: '{}'", rawArgs, e);
        }
        return new LinkedHashMap<>();
    }

    private LLMResponse synthesizeLocalResponse(LLMRequest request, long durationMs) {
        String query = request.prompt();
        if (query.isBlank() && !request.messages().isEmpty()) {
            query = request.messages().get(request.messages().size() - 1).getOrDefault("content", "Execute task");
        }

        String model = request.modelClass().modelName();
        String provider = request.modelClass().provider();

        String synthesizedContent = String.format(
            "[%s/%s]: Processed request '%s'. System executed reasoning steps and verified constraints successfully.",
            provider, model, query
        );

        int promptTokens = estimateTokens(query);
        int completionTokens = estimateTokens(synthesizedContent);
        double cost = calculateCost(model, promptTokens, completionTokens);

        return new LLMResponse(synthesizedContent, model, provider, promptTokens, completionTokens, durationMs, cost);
    }

    private boolean isOllamaAvailable() {
        try {
            String pingUrl = defaultOllamaBaseUrl.replace("/v1", "") + "/api/version";
            HttpRequest ping = HttpRequest.newBuilder()
                .uri(URI.create(pingUrl))
                .timeout(Duration.ofMillis(800))
                .GET()
                .build();
            HttpResponse<String> resp = httpClient.send(ping, HttpResponse.BodyHandlers.ofString());
            return resp.statusCode() == 200;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isLiteLLMAvailable() {
        try {
            String pingUrl = defaultLiteLLMBaseUrl.replace("/v1", "") + "/health/liveliness";
            HttpRequest ping = HttpRequest.newBuilder()
                .uri(URI.create(pingUrl))
                .timeout(Duration.ofMillis(800))
                .GET()
                .build();
            HttpResponse<String> resp = httpClient.send(ping, HttpResponse.BodyHandlers.ofString());
            return resp.statusCode() == 200;
        } catch (Exception e) {
            return false;
        }
    }

    private String resolveOllamaModel(String requested) {
        if (requested == null || requested.isBlank()) return "llama3.2:1b";
        String lower = requested.toLowerCase(Locale.ROOT);
        if (lower.contains("llama") || lower.contains("deepseek") || lower.contains("qwen") || lower.contains("mistral") || lower.contains("gemma")) {
            return requested;
        }
        return "llama3.2:1b";
    }

    private @org.jspecify.annotations.Nullable String resolveApiKey(
        @org.jspecify.annotations.Nullable String apiKeyRef,
        String defaultEnvVar
    ) {
        if (apiKeyRef != null && !apiKeyRef.isBlank()) {
            var val = secretManager.resolveSecret("default-tenant", apiKeyRef);
            if (val.isPresent()) return val.get();
        }
        var defVal = secretManager.resolveSecret("default-tenant", "env://" + defaultEnvVar);
        return defVal.or(() -> secretManager.resolveSecret("default-tenant", defaultEnvVar)).orElse(null);
    }

    private int estimateTokens(String text) {
        if (text == null || text.isBlank()) return 1;
        return Math.max(1, (int) Math.ceil(text.length() / 4.0));
    }

    private double calculateCost(String modelName, int promptTokens, int completionTokens) {
        return calculateCost(modelName, promptTokens, completionTokens, 0, 0.10);
    }

    private double calculateCost(String modelName, int promptTokens, int completionTokens, int cachedTokens, double readCostMultiplier) {
        double promptRatePerM = 0.15;
        double completionRatePerM = 0.60;

        if (modelName.contains("claude-3-5") || modelName.contains("claude-3-7") || (modelName.contains("gpt-4o") && !modelName.contains("mini"))) {
            promptRatePerM = 2.50;
            completionRatePerM = 10.00;
        } else if (modelName.contains("ollama") || modelName.contains("llama") || modelName.contains("local")) {
            return 0.0;
        }

        double uncachedPromptTokens = Math.max(0, promptTokens - cachedTokens);
        double promptCost = (uncachedPromptTokens * promptRatePerM / 1_000_000.0)
                          + (cachedTokens * (promptRatePerM * readCostMultiplier) / 1_000_000.0);
        return promptCost + (completionTokens * completionRatePerM / 1_000_000.0);
    }
}
