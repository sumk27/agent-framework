package com.agentplatform.orchestration.compaction;

import com.agentplatform.ephemeral.InMemoryEphemeralStateStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class ToolOutputVirtualizerTest {

    @Test
    @DisplayName("Small tool outputs below threshold are preserved inline verbatim without truncation")
    void testSmallOutputInline() {
        InMemoryEphemeralStateStore store = new InMemoryEphemeralStateStore();
        ToolOutputVirtualizer virtualizer = new ToolOutputVirtualizer(store, 1024, 10, 5);

        String smallPayload = "Order #12345 found with status: SHIPPED\nTotal: $49.99";
        ToolOutputVirtualizer.VirtualizedOutput result = virtualizer.virtualize("lookup_order", "run-1", smallPayload);

        assertThat(result.wasTruncated()).isFalse();
        assertThat(result.displayedOutput()).isEqualTo(smallPayload);
        assertThat(result.scratchRef()).isNull();
        assertThat(result.totalLines()).isEqualTo(2);
    }

    @Test
    @DisplayName("Large tool outputs are virtualized with head/tail windows and spilled to scratch storage")
    void testLargeOutputVirtualizationAndScratchPaging() {
        InMemoryEphemeralStateStore store = new InMemoryEphemeralStateStore();
        ToolOutputVirtualizer virtualizer = new ToolOutputVirtualizer(store, 500, 5, 3);

        // Build 50 lines of logs exceeding 500 characters
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 50; i++) {
            sb.append("Log line ").append(i).append(": Transaction status checkpoint verified successfully\n");
        }
        String largeOutput = sb.toString();

        ToolOutputVirtualizer.VirtualizedOutput result = virtualizer.virtualize("fetch_system_logs", "run-99", largeOutput);

        assertThat(result.wasTruncated()).isTrue();
        assertThat(result.totalLines()).isGreaterThanOrEqualTo(50);
        assertThat(result.scratchRef()).isNotNull();
        assertThat(result.scratchRef()).startsWith("scratch://runs/run-99/tools/fetch_system_logs/");

        // Verify head and tail windows in displayed text
        assertThat(result.displayedOutput()).contains("Log line 0:");
        assertThat(result.displayedOutput()).contains("Log line 4:");
        assertThat(result.displayedOutput()).contains("... [TOOL OUTPUT TRUNCATED:");
        assertThat(result.displayedOutput()).contains("Log line 49:");

        // Verify full payload was spilled to EphemeralStateStore and readable via slice
        String scratchRef = result.scratchRef();
        assertThat(scratchRef).isNotNull();
        Optional<String> slice = virtualizer.readScratchSlice(scratchRef, 10, 3);
        assertThat(slice).isPresent();
        assertThat(slice.get()).contains("Log line 10:");
        assertThat(slice.get()).contains("Log line 11:");
        assertThat(slice.get()).contains("Log line 12:");
        assertThat(slice.get()).doesNotContain("Log line 13:");
    }
}
