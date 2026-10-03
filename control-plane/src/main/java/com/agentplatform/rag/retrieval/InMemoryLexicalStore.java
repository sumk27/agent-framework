package com.agentplatform.rag.retrieval;

import com.agentplatform.rag.model.RAGChunk;
import com.agentplatform.rag.model.RAGSearchResult;
import com.agentplatform.security.rbac.RBACManager;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory thread-safe BM25-style lexical search engine with strict RBAC pre-filtering.
 */
public class InMemoryLexicalStore implements LexicalStore {

    private final Map<String, RAGChunk> store = new ConcurrentHashMap<>();

    @Override
    public void upsert(List<RAGChunk> chunks) {
        for (RAGChunk chunk : chunks) {
            store.put(chunk.chunkId(), chunk);
        }
    }

    @Override
    public void delete(String tenantId, List<String> chunkIds) {
        for (String id : chunkIds) {
            RAGChunk c = store.get(id);
            if (c != null && c.tenantId().equalsIgnoreCase(tenantId)) {
                store.remove(id);
            }
        }
    }

    @Override
    public List<RAGSearchResult> search(
        String queryText,
        int topK,
        RBACManager.UserPrincipal principal,
        String tenantId
    ) {
        List<RAGSearchResult> results = new ArrayList<>();
        Set<String> queryTokens = tokenize(queryText);
        if (queryTokens.isEmpty()) {
            return results;
        }

        for (RAGChunk chunk : store.values()) {
            // STRICT PRE-FILTER: Discard unauthorized chunks before computing lexical rank
            if (!RbacEvaluator.isAccessible(chunk, principal, tenantId)) {
                continue;
            }

            Set<String> chunkTokens = tokenize(chunk.content());
            int matches = 0;
            for (String qt : queryTokens) {
                if (chunkTokens.contains(qt)) {
                    matches++;
                }
            }

            if (matches > 0) {
                // BM25-like overlap score
                double score = (double) matches / Math.sqrt(chunkTokens.size() + 1);
                results.add(new RAGSearchResult(chunk, score, RAGSearchResult.MatchSource.LEXICAL_BM25));
            }
        }

        results.sort(Comparator.comparingDouble(RAGSearchResult::score).reversed());
        return results.stream().limit(topK).toList();
    }

    @Override
    public int count(String tenantId) {
        return (int) store.values().stream()
            .filter(c -> c.tenantId().equalsIgnoreCase(tenantId))
            .count();
    }

    private Set<String> tokenize(String text) {
        Set<String> tokens = new HashSet<>();
        for (String word : text.toLowerCase().split("[^a-zA-Z0-9_]+")) {
            if (word.length() > 1) {
                tokens.add(word);
            }
        }
        return tokens;
    }
}
