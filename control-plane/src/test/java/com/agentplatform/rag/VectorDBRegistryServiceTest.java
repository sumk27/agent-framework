package com.agentplatform.rag;

import com.agentplatform.cluster.InMemoryClusterConfigStore;
import com.agentplatform.rag.registry.*;
import com.agentplatform.security.rbac.HierarchicalRbacEvaluator;
import com.agentplatform.security.rbac.HierarchicalRbacEvaluator.EvaluationResult;
import com.agentplatform.security.rbac.HierarchicalRbacEvaluator.UserPrincipal;
import com.agentplatform.security.resource.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VectorDBRegistryServiceTest {

    private ResourceRegistry resourceRegistry;
    private HierarchicalRbacEvaluator rbacEvaluator;
    private VectorDBRegistryService vectorService;

    @BeforeEach
    void setUp() {
        resourceRegistry = new ClusterConfigResourceRegistry(new InMemoryClusterConfigStore());
        rbacEvaluator = new HierarchicalRbacEvaluator();
        vectorService = new VectorDBRegistryService(resourceRegistry, rbacEvaluator);
    }

    @Test
    @DisplayName("Governs full hierarchy: Cluster -> Database -> Collection with RBAC & inheritance")
    void shouldGovernVectorHierarchy() {
        // 1. Register Vector Cluster
        VectorClusterDef clusterDef = new VectorClusterDef(
            "qdrant-prod",
            "QDRANT",
            "http://qdrant.internal:6334",
            Map.of("apiKeyRef", "qdrant_prod_key")
        );
        ResourceAcl clusterAcl = new ResourceAcl(
            "infra-admin",
            "platform-engineering",
            List.of(
                new ResourceAcl.GroupAccessRule("engineering/**", Set.of("vectordb:create_database"), "DEVELOPER")
            ),
            List.of(),
            false,
            Set.of()
        );
        ResourceObject clusterObj = vectorService.registerCluster("acme", clusterDef, clusterAcl);
        assertThat(clusterObj.arn().toArnString()).isEqualTo("arn:agentplatform:acme:vectordb:cluster/qdrant-prod");

        // 2. Caller in engineering creates Database "finance_kb"
        UserPrincipal devCaller = new UserPrincipal("alice", "acme", List.of("engineering/fintech"), false);
        VectorDatabaseDef dbDef = new VectorDatabaseDef("qdrant-prod", "finance_kb", Map.of("retentionDays", 365));
        ResourceAcl dbAcl = new ResourceAcl(
            "alice",
            "engineering/fintech",
            List.of(
                new ResourceAcl.GroupAccessRule("engineering/fintech/**", Set.of("vectordb:create_collection", "vectordb:read", "vectordb:write"), "MEMBER")
            ),
            List.of(),
            true, // inherit cluster rules
            Set.of()
        );
        ResourceObject dbObj = vectorService.createDatabase("acme", dbDef, dbAcl, devCaller);
        assertThat(dbObj.arn().toArnString()).isEqualTo("arn:agentplatform:acme:vectordb:database/qdrant-prod/finance_kb");

        // 3. Unauthorized caller attempt to create DB fails
        UserPrincipal marketingUser = new UserPrincipal("eve", "acme", List.of("marketing"), false);
        VectorDatabaseDef unauthorizedDb = new VectorDatabaseDef("qdrant-prod", "unauthorized_db", Map.of());
        assertThatThrownBy(() -> vectorService.createDatabase("acme", unauthorizedDb, dbAcl, marketingUser))
            .isInstanceOf(SecurityException.class);

        // 4. Create Collection "invoices" under "finance_kb"
        VectorCollectionDef collDef = new VectorCollectionDef(
            "qdrant-prod",
            "finance_kb",
            "invoices",
            1536,
            "COSINE",
            Map.of("hnsw_m", 16)
        );
        ResourceAcl collAcl = new ResourceAcl(
            "alice",
            null,
            List.of(),
            List.of(),
            true, // inherit from DB
            Set.of("vectordb:drop_collection") // explicit DENY drop
        );
        ResourceObject collObj = vectorService.createCollection("acme", collDef, collAcl, devCaller);
        assertThat(collObj.arn().toArnString()).isEqualTo("arn:agentplatform:acme:vectordb:collection/qdrant-prod/finance_kb/invoices");

        // 5. Verify inheritance of read/write permissions from Database
        UserPrincipal fintechDev = new UserPrincipal("bob", "acme", List.of("engineering/fintech/billing"), false);
        EvaluationResult readEval = vectorService.authorizeOperation(collObj.arn(), fintechDev, null, "vectordb:read");
        assertThat(readEval.allowed()).isTrue();

        EvaluationResult writeEval = vectorService.authorizeOperation(collObj.arn(), fintechDev, null, "vectordb:write");
        assertThat(writeEval.allowed()).isTrue();

        // 6. Explicit DENY on drop_collection blocks even owners/members
        EvaluationResult dropEval = vectorService.authorizeOperation(collObj.arn(), fintechDev, null, "vectordb:drop_collection");
        assertThat(dropEval.allowed()).isFalse();
        assertThat(dropEval.reason()).contains("Explicit DENY matched");
    }
}
