package com.agentplatform.spec.bundle;

import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.parser.SpecParser;
import com.agentplatform.spec.parser.SpecValidationException;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Manages portable Agent Bundles (.agent.zip).
 * Bundles contain the agent.yaml manifest plus any custom user-written Python tool files.
 * Hardened against Zip Slip (CWE-22) and Zip Bomb (CWE-409) attacks.
 */
public final class BundleManager {

    private static final int MAX_ENTRIES = 1_000;
    private static final long MAX_ENTRY_SIZE_BYTES = 25 * 1024 * 1024; // 25 MB
    private static final long MAX_TOTAL_BYTES = 100 * 1024 * 1024;     // 100 MB

    private BundleManager() {}

    /**
     * Packs an AgentSpec and associated tool files into a portable ZIP archive.
     */
    public static void pack(AgentSpec spec, File targetZip, Map<String, String> extraFiles) throws IOException {
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(targetZip))) {
            // 1. Write agent.yaml
            String yaml = SpecParser.toYaml(spec);
            ZipEntry specEntry = new ZipEntry("agent.yaml");
            zos.putNextEntry(specEntry);
            zos.write(yaml.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            // 2. Write extra files (e.g. tools/tax.py)
            if (extraFiles != null) {
                for (Map.Entry<String, String> entry : extraFiles.entrySet()) {
                    String sanitizedName = entry.getKey().replace('\\', '/');
                    if (sanitizedName.contains("..") || sanitizedName.startsWith("/")) {
                        throw new IOException("Invalid entry name in extraFiles: " + entry.getKey());
                    }
                    ZipEntry fileEntry = new ZipEntry(sanitizedName);
                    zos.putNextEntry(fileEntry);
                    zos.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                    zos.closeEntry();
                }
            }
        }
    }

    /**
     * Unpacks an agent bundle ZIP file into target directory and returns parsed AgentSpec.
     */
    public static UnpackedBundle unpack(File bundleZip, File targetDirectory) throws IOException, SpecValidationException {
        Path targetDir = targetDirectory.toPath().toAbsolutePath().normalize();
        if (!Files.exists(targetDir)) {
            Files.createDirectories(targetDir);
        }

        Map<String, String> extractedFiles = new HashMap<>();
        String agentYamlContent = null;
        int entryCount = 0;
        long totalBytesRead = 0;

        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(bundleZip))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entryCount++;
                if (entryCount > MAX_ENTRIES) {
                    throw new IOException("Zip archive exceeds maximum allowed entry count: " + MAX_ENTRIES);
                }

                Path resolvedPath = targetDir.resolve(entry.getName()).normalize();

                // Zip Slip check
                if (!resolvedPath.startsWith(targetDir)) {
                    throw new IOException("Zip entry violates directory traversal bounds: " + entry.getName());
                }

                if (entry.isDirectory()) {
                    Files.createDirectories(resolvedPath);
                } else {
                    if (resolvedPath.getParent() != null) {
                        Files.createDirectories(resolvedPath.getParent());
                    }

                    // Guard against symlink overwriting
                    if (Files.isSymbolicLink(resolvedPath)) {
                        throw new IOException("Zip entry resolves to a symbolic link: " + entry.getName());
                    }

                    ByteArrayOutputStream fileBaos = new ByteArrayOutputStream();
                    try (OutputStream os = Files.newOutputStream(resolvedPath)) {
                        byte[] buffer = new byte[8192];
                        int read;
                        long entryBytes = 0;
                        while ((read = zis.read(buffer)) != -1) {
                            entryBytes += read;
                            totalBytesRead += read;
                            if (entryBytes > MAX_ENTRY_SIZE_BYTES || totalBytesRead > MAX_TOTAL_BYTES) {
                                throw new IOException("Zip decompression exceeds security byte quotas (possible Zip Bomb)");
                            }
                            os.write(buffer, 0, read);
                            fileBaos.write(buffer, 0, read);
                        }
                    }

                    String content = fileBaos.toString(StandardCharsets.UTF_8);
                    extractedFiles.put(entry.getName(), content);

                    if ("agent.yaml".equalsIgnoreCase(entry.getName()) || "agent.yml".equalsIgnoreCase(entry.getName())) {
                        agentYamlContent = content;
                    }
                }
                zis.closeEntry();
            }
        }

        if (agentYamlContent == null) {
            throw new SpecValidationException("Bundle is missing agent.yaml manifest");
        }

        AgentSpec spec = SpecParser.parseYaml(agentYamlContent);
        return new UnpackedBundle(spec, Map.copyOf(extractedFiles), targetDir);
    }

    public record UnpackedBundle(
        AgentSpec spec,
        Map<String, String> files,
        Path directoryPath
    ) {
        public UnpackedBundle {
            files = files == null ? Map.of() : Map.copyOf(files);
        }
    }
}
