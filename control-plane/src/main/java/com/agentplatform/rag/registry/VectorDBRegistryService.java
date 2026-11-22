package com.agentplatform.rag.registry;

import com.agentplatform.security.rbac.HierarchicalRbacEvaluator;
import com.agentplatform.security.rbac.HierarchicalRbacEvaluator.AgentPrincipal;
import com.agentplatform.security.rbac.HierarchicalRbacEvaluator.EvaluationResult;
import com.agentplatform.security.rbac.HierarchicalRbacEvaluator.UserPrincipal;
import com.agentplatform.security.resource.ResourceAcl;
import com.agentplatform.security.resource.ResourceArn;
import com.agentplatform.security.resource.ResourceObject;
import com.agentplatform.security.resource.ResourceRegistry;
import com.agentplatform.security.resource.ResourceType;
import org.jspecify.annotations.Nullable;

import java.util.*;

/**
 * Enterprise Vector Database Governance Service.
 * Governs Vector Clusters, Databases, and Collections as first-class hierarchical resources
 * with permission inheritance, sub-group access rules, and fine-grained vector operations.
 */
public class VectorDBRegistryService {

    private final ResourceRegistry resourceRegistry;
    private final HierarchicalRbacEvaluator rbacEvaluator;

    public VectorDBRegistryService(
        ResourceRegistry resourceRegistry,
        HierarchicalRbacEvaluator rbacEvaluator
    ) {
        this.resourceRegistry = Objects.requireNonNull(resourceRegistry, "resourceRegistry must not be null");
        this.rbacEvaluator = Objects.requireNonNull(rbacEvaluator, "rbacEvaluator must not be null");
    }

    /**
     * Registers a Vector Cluster.
     * ARN: arn:agentplatform:&lt;tenantId&gt;:vectordb:cluster/&lt;clusterName&gt;
     */
    public ResourceObject registerCluster(String tenantId, VectorClusterDef def, ResourceAcl acl) {
        ResourceArn arn = ResourceArn.of(tenantId, "vectordb", "cluster", def.clusterName());
        Map<String, Object> spec = new HashMap<>();
        spec.put("clusterName", def.clusterName());
        spec.put("engineType", def.engineType());
        spec.put("endpoint", def.endpoint());
        spec.putAll(def.connectionConfig());

        ResourceObject obj = ResourceObject.create(
            arn,
            ResourceType.VECTOR_CLUSTER,
            def.clusterName(),
            null,
            acl,
            spec,
            Map.of("engine", def.engineType())
        );
        resourceRegistry.register(obj);
        return obj;
    }

    /**
     * Creates and registers a logical Database under a Cluster.
     * Checks if caller is authorized on the cluster for "vectordb:create_database".
     * ARN: arn:agentplatform:&lt;tenantId&gt;:vectordb:database/&lt;clusterName&gt;/&lt;dbName&gt;
     */
    public ResourceObject createDatabase(
        String tenantId,
        VectorDatabaseDef def,
        ResourceAcl acl,
        UserPrincipal caller
    ) {
        ResourceArn clusterArn = ResourceArn.of(tenantId, "vectordb", "cluster", def.clusterName());
        ResourceObject cluster = resourceRegistry.get(clusterArn)
            .orElseThrow(() -> new IllegalArgumentException("Vector Cluster not found: " + clusterArn));

        EvaluationResult eval = rbacEvaluator.evaluate(caller, null, "vectordb:create_database", cluster, resourceRegistry::get);
        if (!eval.allowed()) {
            throw new SecurityException("Caller unauthorized to create database on cluster: " + eval.reason());
        }

        String dbPath = def.clusterName() + "/" + def.databaseName();
        ResourceArn dbArn = ResourceArn.of(tenantId, "vectordb", "database", dbPath);

        Map<String, Object> spec = new HashMap<>();
        spec.put("clusterName", def.clusterName());
        spec.put("databaseName", def.databaseName());
        spec.putAll(def.config());

        ResourceObject dbObj = ResourceObject.create(
            dbArn,
            ResourceType.VECTOR_DB,
            def.databaseName(),
            clusterArn,
            acl,
            spec,
            Map.of("cluster", def.clusterName())
        );
        resourceRegistry.register(dbObj);
        return dbObj;
    }

    /**
     * Creates and registers a Collection inside a Database.
     * Checks if caller is authorized on the Database for "vectordb:create_collection".
     * ARN: arn:agentplatform:&lt;tenantId&gt;:vectordb:collection/&lt;clusterName&gt;/&lt;dbName&gt;/&lt;collectionName&gt;
     */
    public ResourceObject createCollection(
        String tenantId,
        VectorCollectionDef def,
        ResourceAcl acl,
        UserPrincipal caller
    ) {
        String dbPath = def.clusterName() + "/" + def.databaseName();
        ResourceArn dbArn = ResourceArn.of(tenantId, "vectordb", "database", dbPath);
        ResourceObject dbObj = resourceRegistry.get(dbArn)
            .orElseThrow(() -> new IllegalArgumentException("Vector Database not found: " + dbArn));

        EvaluationResult eval = rbacEvaluator.evaluate(caller, null, "vectordb:create_collection", dbObj, resourceRegistry::get);
        if (!eval.allowed()) {
            throw new SecurityException("Caller unauthorized to create collection in database: " + eval.reason());
        }

        String collPath = def.clusterName() + "/" + def.databaseName() + "/" + def.collectionName();
        ResourceArn collArn = ResourceArn.of(tenantId, "vectordb", "collection", collPath);

        Map<String, Object> spec = new HashMap<>();
        spec.put("clusterName", def.clusterName());
        spec.put("databaseName", def.databaseName());
        spec.put("collectionName", def.collectionName());
        spec.put("dimension", def.dimension());
        spec.put("distanceMetric", def.distanceMetric());
        spec.putAll(def.indexConfig());

        ResourceObject collObj = ResourceObject.create(
            collArn,
            ResourceType.VECTOR_COLLECTION,
            def.collectionName(),
            dbArn,
            acl,
            spec,
            Map.of("dimension", String.valueOf(def.dimension()), "metric", def.distanceMetric())
        );
        resourceRegistry.register(collObj);
        return collObj;
    }

    /**
     * Evaluates whether a caller (and optional agent) is authorized for a vector operation
     * (e.g. "vectordb:read", "vectordb:write", "vectordb:drop_collection").
     */
    public EvaluationResult authorizeOperation(
        ResourceArn resourceArn,
        UserPrincipal caller,
        @Nullable AgentPrincipal agent,
        String action
    ) {
        ResourceObject resource = resourceRegistry.get(resourceArn)
            .orElseThrow(() -> new IllegalArgumentException("Vector resource not found: " + resourceArn));

        return rbacEvaluator.evaluate(
            caller,
            agent,
            action,
            resource,
            resourceRegistry::get
        );
    }

    public List<ResourceObject> listClusters(String tenantId) {
        return resourceRegistry.listByType(tenantId, ResourceType.VECTOR_CLUSTER);
    }

    public List<ResourceObject> listDatabases(ResourceArn clusterArn) {
        return resourceRegistry.listByParent(clusterArn);
    }

    public List<ResourceObject> listCollections(ResourceArn databaseArn) {
        return resourceRegistry.listByParent(databaseArn);
    }
}
