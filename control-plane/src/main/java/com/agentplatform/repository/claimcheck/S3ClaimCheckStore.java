package com.agentplatform.repository.claimcheck;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * S3 Claim-Check Pattern Manager.
 * Prevents DynamoDB 400KB item limit violations by automatically offloading
 * state snapshots and tool payloads > 256 KB to S3 and returning a pointer.
 */
public class S3ClaimCheckStore {

    public static final int THRESHOLD_BYTES = 256 * 1024; // 256 KB

    public record PayloadReference(
        boolean isClaimCheck,
        String inlineContent,
        String s3Uri,
        long byteSize
    ) {}

    private final Map<String, String> simulatedS3Bucket = new ConcurrentHashMap<>();

    /**
     * Stores content using the Claim-Check pattern if size exceeds 256 KB.
     */
    public PayloadReference storePayload(String key, String content) {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= THRESHOLD_BYTES) {
            return new PayloadReference(false, content, null, bytes.length);
        }

        // Offload to S3
        String s3Uri = "s3://agent-platform-payloads/" + key + ".json";
        simulatedS3Bucket.put(s3Uri, content);
        return new PayloadReference(true, null, s3Uri, bytes.length);
    }

    /**
     * Resolves payload content whether stored inline or retrieved via S3 claim-check pointer.
     */
    public String resolvePayload(PayloadReference reference) {
        if (!reference.isClaimCheck()) {
            return reference.inlineContent();
        }

        String content = simulatedS3Bucket.get(reference.s3Uri());
        if (content == null) {
            throw new IllegalStateException("S3 claim-check object not found for URI: " + reference.s3Uri());
        }
        return content;
    }
}
