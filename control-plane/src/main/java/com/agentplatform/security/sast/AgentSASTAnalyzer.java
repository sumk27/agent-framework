package com.agentplatform.security.sast;

import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.LocalToolDef;
import com.agentplatform.spec.model.MCPDef;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Static Application Security Testing (SAST) Analyzer for Agent Specifications and Tool Code.
 * Validates specifications against secret leaks, dangerous Python AST patterns, SSRF,
 * and missing approval guardrails before deployment.
 */
public class AgentSASTAnalyzer {

    // Regex patterns for detecting hardcoded API keys and secrets
    private static final List<Pattern> SECRET_PATTERNS = List.of(
        Pattern.compile("sk-[a-zA-Z0-9]{20,}", Pattern.CASE_INSENSITIVE),           // OpenAI
        Pattern.compile("sk-ant-[a-zA-Z0-9]{20,}", Pattern.CASE_INSENSITIVE),       // Anthropic
        Pattern.compile("AKIA[0-9A-Z]{16}", Pattern.CASE_INSENSITIVE),               // AWS Access Key
        Pattern.compile("ghp_[a-zA-Z0-9]{36}", Pattern.CASE_INSENSITIVE),            // GitHub Personal Token
        Pattern.compile("eyJ[a-zA-Z0-9_-]{10,}\\.eyJ[a-zA-Z0-9_-]{10,}", Pattern.CASE_INSENSITIVE) // JWT
    );

    // Insecure Python tool patterns
    private static final List<Pattern> DANGEROUS_PYTHON_PATTERNS = List.of(
        Pattern.compile("\\bexec\\s*\\("),
        Pattern.compile("\\beval\\s*\\("),
        Pattern.compile("os\\.system\\s*\\("),
        Pattern.compile("subprocess\\.[a-zA-Z0-9_]+\\([^)]*shell\\s*=\\s*True"),
        Pattern.compile("__import__\\s*\\(")
    );

    // SSRF forbidden host patterns
    private static final List<Pattern> SSRF_PATTERNS = List.of(
        Pattern.compile("https?://localhost", Pattern.CASE_INSENSITIVE),
        Pattern.compile("https?://127\\.0\\.0\\.1", Pattern.CASE_INSENSITIVE),
        Pattern.compile("https?://169\\.254\\.169\\.254", Pattern.CASE_INSENSITIVE), // AWS Metadata
        Pattern.compile("https?://10\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}", Pattern.CASE_INSENSITIVE),
        Pattern.compile("https?://192\\.168\\.\\d{1,3}\\.\\d{1,3}", Pattern.CASE_INSENSITIVE)
    );

    public record SASTFinding(
        Severity severity,
        String category,
        String message,
        String target
    ) {}

    public enum Severity {
        CRITICAL, HIGH, MEDIUM, LOW
    }

    public record SASTReport(
        boolean passed,
        List<SASTFinding> findings
    ) {
        public boolean hasCriticalOrHigh() {
            return findings.stream().anyMatch(f -> f.severity() == Severity.CRITICAL || f.severity() == Severity.HIGH);
        }

        public boolean isAllowed() {
            return passed;
        }
    }

    /**
     * Analyzes an AgentSpec against security vulnerabilities.
     */
    public SASTReport analyze(AgentSpec spec) {
        return analyze(spec, Map.of());
    }

    /**
     * Analyzes an AgentSpec and optional accompanying Python tool files.
     */
    public SASTReport analyze(AgentSpec spec, Map<String, String> pythonToolSourceFiles) {
        List<SASTFinding> findings = new ArrayList<>();

        // 1. Scan for hardcoded secrets across all model classes and prompts
        for (var entry : spec.modelClasses().entrySet()) {
            if (entry.getValue().apiKeyRef() != null) {
                for (Pattern p : SECRET_PATTERNS) {
                    if (p.matcher(entry.getValue().apiKeyRef()).find()) {
                        findings.add(new SASTFinding(
                            Severity.CRITICAL,
                            "SECRET_LEAK",
                            "Model class '%s' contains a hardcoded raw secret instead of a secret reference".formatted(entry.getKey()),
                            "modelClasses." + entry.getKey()
                        ));
                    }
                }
            }
        }

        // 2. Scan prompts for secret leaks
        for (var step : spec.steps()) {
            if (step.systemPrompt() != null) {
                for (Pattern p : SECRET_PATTERNS) {
                    if (p.matcher(step.systemPrompt()).find()) {
                        findings.add(new SASTFinding(
                            Severity.CRITICAL,
                            "SECRET_LEAK",
                            "Step '%s' system prompt contains an embedded API key or token".formatted(step.id()),
                            "steps." + step.id()
                        ));
                    }
                }
            }
        }

        // 3. Scan local Python tool definitions (inline code and external files)
        for (LocalToolDef tool : spec.tools().local()) {
            if (tool.inlineCode() != null) {
                scanPythonCode(tool.inlineCode(), "localTool." + tool.name(), findings);
            }

            // Check destructive tools missing requireApproval
            String nameLower = tool.name().toLowerCase();
            if ((nameLower.contains("delete") || nameLower.contains("refund") || nameLower.contains("drop") || nameLower.contains("transfer"))
                && !tool.requireApproval()) {
                findings.add(new SASTFinding(
                    Severity.HIGH,
                    "MISSING_HITL_GUARDRAIL",
                    "Destructive tool '%s' does not have 'requireApproval: true' configured".formatted(tool.name()),
                    "tools.local." + tool.name()
                ));
            }
        }

        if (pythonToolSourceFiles != null) {
            for (Map.Entry<String, String> entry : pythonToolSourceFiles.entrySet()) {
                scanPythonCode(entry.getValue(), entry.getKey(), findings);
            }
        }

        // 4. Scan MCP URLs for SSRF risks
        for (MCPDef mcp : spec.tools().mcp()) {
            if (mcp.url() != null) {
                for (Pattern p : SSRF_PATTERNS) {
                    if (p.matcher(mcp.url()).find()) {
                        findings.add(new SASTFinding(
                            Severity.CRITICAL,
                            "SSRF_RISK",
                            "MCP '%s' URL points to a forbidden internal or metadata IP: %s".formatted(mcp.name(), mcp.url()),
                            "tools.mcp." + mcp.name()
                        ));
                    }
                }
            }
        }

        boolean passed = findings.stream().noneMatch(f -> f.severity() == Severity.CRITICAL || f.severity() == Severity.HIGH);
        return new SASTReport(passed, List.copyOf(findings));
    }

    /**
     * Scans an isolated snippet of Python code for security violations.
     */
    public SASTReport scanSinglePythonCode(String code, String sourceName) {
        List<SASTFinding> findings = new ArrayList<>();
        scanPythonCode(code, sourceName, findings);
        for (Pattern p : SSRF_PATTERNS) {
            if (p.matcher(code).find()) {
                findings.add(new SASTFinding(
                    Severity.CRITICAL,
                    "SSRF_RISK",
                    "Python code in '%s' contains forbidden internal or metadata IP: %s".formatted(sourceName, p.pattern()),
                    sourceName
                ));
            }
        }
        boolean passed = findings.stream().noneMatch(f -> f.severity() == Severity.CRITICAL || f.severity() == Severity.HIGH);
        return new SASTReport(passed, List.copyOf(findings));
    }

    private void scanPythonCode(String code, String sourceName, List<SASTFinding> findings) {
        for (Pattern p : DANGEROUS_PYTHON_PATTERNS) {
            if (p.matcher(code).find()) {
                findings.add(new SASTFinding(
                    Severity.CRITICAL,
                    "INSECURE_PYTHON_EXECUTION",
                    "Python code in '%s' invokes a prohibited dangerous function matching %s".formatted(sourceName, p.pattern()),
                    sourceName
                ));
            }
        }
        for (Pattern p : SECRET_PATTERNS) {
            if (p.matcher(code).find()) {
                findings.add(new SASTFinding(
                    Severity.CRITICAL,
                    "SECRET_LEAK",
                    "Python code in '%s' contains a hardcoded API key or credential".formatted(sourceName),
                    sourceName
                ));
            }
        }
    }
}
