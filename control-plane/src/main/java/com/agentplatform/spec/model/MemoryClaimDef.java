package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

/**
 * Declaration of a claim to an external shared memory space.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record MemoryClaimDef(
    @JsonProperty("key")
    String key,

    @JsonProperty("accessMode")
    String accessMode
) {
    public MemoryClaimDef {
        key = key == null ? "" : key.trim();
        accessMode = (accessMode == null || accessMode.isBlank()) ? "READ_ONLY" : accessMode.toUpperCase();
    }

    public enum AccessMode {
        READ_ONLY,
        READ_WRITE
    }

    public MemoryClaimDef(String key, AccessMode mode) {
        this(key, mode.name());
    }

    @JsonIgnore
    public boolean isReadOnly() {
        return "READ_ONLY".equalsIgnoreCase(accessMode);
    }

    @JsonIgnore
    public boolean isReadWrite() {
        return "READ_WRITE".equalsIgnoreCase(accessMode);
    }
}
