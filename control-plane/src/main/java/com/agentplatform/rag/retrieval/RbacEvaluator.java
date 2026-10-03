package com.agentplatform.rag.retrieval;

import com.agentplatform.rag.model.ChunkAcl;
import com.agentplatform.rag.model.RAGChunk;
import com.agentplatform.security.rbac.RBACManager;

/**
 * Reusable pre-filter evaluator for chunk-level RBAC access control.
 */
public final class RbacEvaluator {

    private RbacEvaluator() {}

    public static boolean isAccessible(RAGChunk chunk, RBACManager.UserPrincipal principal, String tenantId) {
        if (!chunk.tenantId().equalsIgnoreCase(tenantId)) {
            return false;
        }

        if (principal.isSystemAdmin()) {
            return true;
        }

        ChunkAcl acl = chunk.acl();
        if (acl.classificationLevel() == ChunkAcl.ClassificationLevel.PUBLIC) {
            return true;
        }

        // Check explicit user permission
        if (acl.allowedUsers().contains(principal.userId())) {
            return true;
        }

        // Check group membership
        if (acl.ownerGroup() != null && principal.groups().contains(acl.ownerGroup())) {
            return true;
        }
        for (String group : principal.groups()) {
            if (acl.allowedGroups().contains(group)) {
                return true;
            }
        }

        return false;
    }
}
