package com.agentplatform.rag.pipeline;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic, normalized pseudo-embedding generator for fast testing and local zero-dependency development.
 */
public class DeterministicEmbeddingGenerator implements EmbeddingGenerator {

    private final int dimension;

    public DeterministicEmbeddingGenerator() {
        this(64);
    }

    public DeterministicEmbeddingGenerator(int dimension) {
        this.dimension = dimension;
    }

    @Override
    public int vectorDimension() {
        return dimension;
    }

    @Override
    public List<Float> generateEmbedding(String text) {
        List<Float> vector = new ArrayList<>(dimension);
        byte[] bytes = text.toLowerCase().getBytes(StandardCharsets.UTF_8);

        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(bytes);

            float norm = 0.0f;
            for (int i = 0; i < dimension; i++) {
                int b = hash[i % hash.length] & 0xFF;
                float val = (float) (b - 128) / 128.0f;
                vector.add(val);
                norm += val * val;
            }

            // Normalize vector to unit length
            norm = (float) Math.sqrt(norm);
            if (norm > 0) {
                for (int i = 0; i < dimension; i++) {
                    vector.set(i, vector.get(i) / norm);
                }
            }
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }

        return vector;
    }
}
