package com.agentplatform.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;
import java.util.Map;

/**
 * Strongly-typed immutable configuration properties for Agent Platform.
 * Follows Java 25 record conventions with default values aligned to
 * application.yml.
 */
@ConfigurationProperties(prefix = "agentplatform")
public record PlatformProperties(
        @DefaultValue Cluster cluster,
        @DefaultValue Ephemeral ephemeral,
        @DefaultValue Messaging messaging,
        @DefaultValue Security security,
        @DefaultValue Storage storage,
        @DefaultValue Worker worker,
        @DefaultValue Orchestration orchestration,
        @DefaultValue Rag rag,
        @DefaultValue Git git,
        @DefaultValue Analytics analytics,
        @DefaultValue Auth auth) {
    public record Cluster(
            @DefaultValue("control-node-local") String nodeId,
            @DefaultValue("dev") String environment,
            @DefaultValue("dynamodb") String configStore) {
    }

    public record Ephemeral(
            @DefaultValue("redis") String store,
            @DefaultValue("redis://localhost:6379") String redisUri) {
    }

    public record Messaging(
            @DefaultValue("localhost:9092") String kafkaBootstrapServers,
            @DefaultValue("agent-run-results-v1") String topic) {
    }

    public record Security(
            @DefaultValue("dynamodb") String store,
            @DefaultValue("") String dynamodbEndpoint) {
    }

    public record Storage(
            @DefaultValue("") String s3Endpoint) {
    }

    public record Worker(
            @DefaultValue("http://localhost:8000") String endpoints) {
    }

    public record Orchestration(
            @DefaultValue("localhost:7233") String temporalTarget) {
    }

    public record Rag(
            @DefaultValue("http://localhost:6333") String qdrantUrl,
            @DefaultValue("agent_knowledge_base") String collection) {
    }

    public record Git(
            @DefaultValue("agents") String agentsPath,
            @DefaultValue("dev") String devBranch,
            @DefaultValue("main") String prodBranch) {
    }

    public record Analytics(
            @DefaultValue("http://localhost:8123") String clickhouseUrl,
            @DefaultValue("agent_execution_metrics") String table) {
    }

    public record Auth(
            @DefaultValue("platform-super-secret-jwt-signing-key-minimum-32-chars!") String jwtSecret,
            @DefaultValue("86400") long jwtExpirationSeconds,
            @DefaultValue GoogleAuth google,
            @DefaultValue StaticAuth staticAuth,
            Map<String, GenericAuthProvider> providers) {
        public Auth {
            providers = providers != null ? Map.copyOf(providers) : Map.of();
            staticAuth = staticAuth != null ? staticAuth
                    : new StaticAuth(
                            true,
                            new StaticUser("admin", "admin123", "admin@company.com", "System Admin",
                                    List.of("platform-admin", "admins"), true),
                            new StaticUser("writer", "write123", "writer@company.com", "Spec Author",
                                    List.of("engineering", "spec-writer", "operator"), false),
                            new StaticUser("reader", "read123", "reader@company.com", "Platform Viewer",
                                    List.of("viewer", "reader"), false),
                            new StaticUser("executor", "exec123", "executor@company.com", "Workflow Operator",
                                    List.of("operator", "executor"), false));
        }
    }

    public record StaticAuth(
            @DefaultValue("true") boolean enabled,
            @DefaultValue StaticUser admin,
            @DefaultValue StaticUser write,
            @DefaultValue StaticUser read,
            @DefaultValue StaticUser execute) {
        public StaticAuth {
            admin = (admin != null && admin.username() != null && !admin.username().isBlank()) ? admin : defaultAdmin();
            write = (write != null && write.username() != null && !write.username().isBlank()) ? write : defaultWrite();
            read = (read != null && read.username() != null && !read.username().isBlank()) ? read : defaultRead();
            execute = (execute != null && execute.username() != null && !execute.username().isBlank()) ? execute
                    : defaultExecute();
        }

        public static StaticUser defaultAdmin() {
            return new StaticUser("admin", "admin123", "admin@company.com", "System Admin",
                    List.of("platform-admin", "admins"), true);
        }

        public static StaticUser defaultWrite() {
            return new StaticUser("writer", "write123", "writer@company.com", "Spec Author",
                    List.of("engineering", "spec-writer", "operator"), false);
        }

        public static StaticUser defaultRead() {
            return new StaticUser("reader", "read123", "reader@company.com", "Platform Viewer",
                    List.of("viewer", "reader"), false);
        }

        public static StaticUser defaultExecute() {
            return new StaticUser("executor", "exec123", "executor@company.com", "Workflow Operator",
                    List.of("operator", "executor"), false);
        }
    }

    public record StaticUser(
            @DefaultValue("") String username,
            @DefaultValue("") String password,
            @DefaultValue("") String email,
            @DefaultValue("") String name,
            List<String> groups,
            @DefaultValue("false") boolean isSystemAdmin) {
        public StaticUser {
            username = username != null ? username : "";
            password = password != null ? password : "";
            email = email != null ? email : "";
            name = name != null ? name : "";
            if (groups != null && !groups.isEmpty()) {
                groups = List.copyOf(groups);
            } else {
                groups = defaultGroupsFor(username);
            }
        }

        private static List<String> defaultGroupsFor(String username) {
            String u = username.toLowerCase(java.util.Locale.ROOT);
            if (u.contains("admin")) return List.of("platform-admin", "admins");
            if (u.contains("writ")) return List.of("engineering", "spec-writer", "operator");
            if (u.contains("exec")) return List.of("operator", "executor");
            if (u.contains("read")) return List.of("viewer", "reader");
            return List.of();
        }
    }

    public record GoogleAuth(
            @DefaultValue("") String clientId,
            @DefaultValue("") String clientSecret,
            @DefaultValue("http://localhost:5173/auth/callback/google") String redirectUri,
            List<String> allowedDomains,
            List<String> adminEmails,
            List<String> defaultGroups) {
        public GoogleAuth {
            allowedDomains = allowedDomains != null ? List.copyOf(allowedDomains) : List.of();
            adminEmails = adminEmails != null ? List.copyOf(adminEmails) : List.of();
            defaultGroups = defaultGroups != null ? List.copyOf(defaultGroups) : List.of("operator");
        }
    }

    public record GenericAuthProvider(
            String clientId,
            String clientSecret,
            String authorizationEndpoint,
            String tokenEndpoint,
            String userinfoEndpoint,
            List<String> defaultGroups) {
        public GenericAuthProvider {
            defaultGroups = defaultGroups != null ? List.copyOf(defaultGroups) : List.of("operator");
        }
    }
}
