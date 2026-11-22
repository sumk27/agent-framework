package com.agentplatform.security.resource;

import java.util.List;
import java.util.Optional;

/**
 * Enterprise Universal Resource Registry.
 * Persists, indexes, and queries {@link ResourceObject} instances across tenants.
 */
public interface ResourceRegistry {

    /**
     * Registers or updates a resource object.
     */
    void register(ResourceObject object);

    /**
     * Retrieves a resource object by its ARN.
     */
    Optional<ResourceObject> get(ResourceArn arn);

    /**
     * Convenience method to retrieve a resource by canonical ARN string.
     */
    default Optional<ResourceObject> get(String arnString) {
        return get(ResourceArn.parse(arnString));
    }

    /**
     * Lists all registered resources for a tenant.
     */
    List<ResourceObject> listByTenant(String tenantId);

    /**
     * Lists resources filtered by tenant and type.
     */
    List<ResourceObject> listByType(String tenantId, ResourceType type);

    /**
     * Lists direct children of a given parent ARN.
     */
    List<ResourceObject> listByParent(ResourceArn parentArn);

    /**
     * Updates only the ACL of an existing resource.
     */
    void updateAcl(ResourceArn arn, ResourceAcl newAcl);

    /**
     * Deletes a resource object by ARN.
     */
    void delete(ResourceArn arn);
}
