package com.agentplatform;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Architecture-as-Code Quality Enforcement (Java 25 LTS).
 * Implements strict rulesets from archunit-rules, pmd-checkstyle-quality,
 * jspecify-skill, and java25-pipeline-architecture:
 *
 * 1. Zero-Suppression Policy: No @SuppressWarnings annotations allowed.
 * 2. JSpecify NullMarked Coverage: All application packages must declare @NullMarked.
 * 3. Domain Model Purity: Spec & CIR domain models must not import framework web or servlet classes.
 * 4. Unidirectional Layering: Lower layers (spec, repository, orchestration) must never depend on API/controller layer.
 * 5. Acyclic Package Graph: Module and package dependencies must form a strict DAG with no circular dependencies.
 */
class ArchitectureTest {

    private static final Path SRC_MAIN = Path.of("src/main/java/com/agentplatform");

    @Test
    @DisplayName("pmd-checkstyle-quality: Zero-Suppression Policy (No @SuppressWarnings)")
    void enforceZeroSuppressWarnings() throws IOException {
        List<String> violations = new ArrayList<>();
        try (var stream = Files.walk(SRC_MAIN)) {
            stream.filter(p -> p.toString().endsWith(".java")).forEach(file -> {
                try {
                    String content = Files.readString(file);
                    if (content.contains("@SuppressWarnings")) {
                        violations.add(file.toString());
                    }
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            });
        }

        assertThat(violations)
            .as("pmd-checkstyle-quality bans @SuppressWarnings - fix warnings at source instead of suppressing them")
            .isEmpty();
    }

    @Test
    @DisplayName("jspecify-skill: All packages must have package-info.java with @NullMarked")
    void enforceJSpecifyNullMarked() throws IOException {
        List<String> missingNullMarked = new ArrayList<>();
        try (var stream = Files.walk(SRC_MAIN)) {
            Set<Path> packageDirs = new HashSet<>();
            stream.filter(p -> p.toString().endsWith(".java"))
                  .forEach(p -> packageDirs.add(p.getParent()));

            for (Path dir : packageDirs) {
                Path pkgInfo = dir.resolve("package-info.java");
                if (!Files.exists(pkgInfo)) {
                    missingNullMarked.add("Missing package-info.java in: " + dir);
                } else {
                    String content = Files.readString(pkgInfo);
                    if (!content.contains("@org.jspecify.annotations.NullMarked") &&
                        !content.contains("@NullMarked")) {
                        missingNullMarked.add("package-info.java in " + dir + " lacks @NullMarked");
                    }
                }
            }
        }

        assertThat(missingNullMarked)
            .as("jspecify-skill requires @NullMarked on every package-info.java")
            .isEmpty();
    }

    @Test
    @DisplayName("archunit-rules: Domain Model Purity (Zero Web/Servlet dependencies in spec.model)")
    void enforceDomainModelPurity() throws IOException {
        Path specModelDir = SRC_MAIN.resolve("spec/model");
        List<String> violations = new ArrayList<>();

        try (var stream = Files.walk(specModelDir)) {
            stream.filter(p -> p.toString().endsWith(".java")).forEach(file -> {
                try {
                    List<String> lines = Files.readAllLines(file);
                    for (String line : lines) {
                        if (line.trim().startsWith("import") &&
                            (line.contains("org.springframework.web") || line.contains("jakarta.servlet"))) {
                            violations.add(file.getFileName() + " imports web framework: " + line);
                        }
                    }
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            });
        }

        assertThat(violations)
            .as("Spec domain model records must remain completely decoupled from web framework classes")
            .isEmpty();
    }

    @Test
    @DisplayName("archunit-rules: Unidirectional Layering (Underlying layers must not depend on API layer)")
    void enforceUnidirectionalLayering() throws IOException {
        List<String> forbiddenPackages = List.of("spec", "cir", "security", "repository", "orchestration", "lifecycle");
        List<String> violations = new ArrayList<>();

        for (String sub : forbiddenPackages) {
            Path dir = SRC_MAIN.resolve(sub);
            if (!Files.exists(dir)) continue;

            try (var stream = Files.walk(dir)) {
                stream.filter(p -> p.toString().endsWith(".java")).forEach(file -> {
                    try {
                        List<String> lines = Files.readAllLines(file);
                        for (String line : lines) {
                            if (line.trim().startsWith("import com.agentplatform.api.")) {
                                violations.add(file.getFileName() + " in [" + sub + "] imports API layer: " + line);
                            }
                        }
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                });
            }
        }

        assertThat(violations)
            .as("Lower architectural layers must never depend on the API / Controller layer")
            .isEmpty();
    }

    @Test
    @DisplayName("archunit-rules: Slices Free of Cycles (Package DAG Verification)")
    void enforceAcyclicPackageGraph() throws IOException {
        Map<String, Set<String>> packageGraph = new HashMap<>();
        Pattern importPattern = Pattern.compile("^import\\s+(com\\.agentplatform\\.([a-zA-Z0-9_]+))\\..*");

        try (var stream = Files.walk(SRC_MAIN)) {
            stream.filter(p -> p.toString().endsWith(".java") && !p.endsWith("package-info.java")).forEach(file -> {
                try {
                    String rel = SRC_MAIN.relativize(file).toString();
                    String currentSubPkg = rel.contains("/") ? rel.substring(0, rel.indexOf('/')) : "root";
                    packageGraph.putIfAbsent(currentSubPkg, new HashSet<>());

                    List<String> lines = Files.readAllLines(file);
                    for (String line : lines) {
                        Matcher m = importPattern.matcher(line.trim());
                        if (m.matches()) {
                            String targetSubPkg = m.group(2);
                            if (!targetSubPkg.equals(currentSubPkg)) {
                                packageGraph.get(currentSubPkg).add(targetSubPkg);
                            }
                        }
                    }
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            });
        }

        // Cycle detection via DFS
        Set<String> visited = new HashSet<>();
        Set<String> recStack = new HashSet<>();
        List<String> detectedCycles = new ArrayList<>();

        for (String node : packageGraph.keySet()) {
            detectCycleDfs(node, packageGraph, visited, recStack, new ArrayList<>(), detectedCycles);
        }

        assertThat(detectedCycles)
            .as("Package dependency graph must be completely free of cyclic dependencies")
            .isEmpty();
    }

    private void detectCycleDfs(
        String current,
        Map<String, Set<String>> graph,
        Set<String> visited,
        Set<String> recStack,
        List<String> path,
        List<String> detectedCycles
    ) {
        if (recStack.contains(current)) {
            detectedCycles.add(String.join(" -> ", path) + " -> " + current);
            return;
        }
        if (visited.contains(current)) {
            return;
        }

        visited.add(current);
        recStack.add(current);
        path.add(current);

        for (String neighbor : graph.getOrDefault(current, Set.of())) {
            detectCycleDfs(neighbor, graph, visited, recStack, path, detectedCycles);
        }

        recStack.remove(current);
        path.remove(path.size() - 1);
    }
}
