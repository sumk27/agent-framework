package com.agentplatform.api;

import com.agentplatform.repository.AgentRepository;
import com.agentplatform.skills.compiler.SkillAgentCompiler;
import com.agentplatform.skills.model.AgentCompilationOptions;
import com.agentplatform.skills.model.SkillDef;
import com.agentplatform.skills.parser.SkillParser;
import com.agentplatform.skills.registry.SkillRegistry;
import com.agentplatform.spec.model.AgentSpec;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * REST API for Open Standard Skills & Plugin Management.
 * Supports:
 * - Querying and searching registered skills (Mode 1: Dynamic Discovery)
 * - Inspecting raw SKILL.md playbooks
 * - Importing open-standard SKILL.md playbooks
 * - Promoting a Skill directly into an autonomous Agent (Mode 2: Skill as Agent)
 * - Exporting an existing AgentSpec into an open-standard SKILL.md archive
 */
@RestController
@RequestMapping("/v1/skills")
public class SkillController {

    private final SkillRegistry skillRegistry;
    private final SkillAgentCompiler compiler;
    private final AgentRepository agentRepository;

    public SkillController(
        SkillRegistry skillRegistry,
        SkillAgentCompiler compiler,
        AgentRepository agentRepository
    ) {
        this.skillRegistry = skillRegistry;
        this.compiler = compiler;
        this.agentRepository = agentRepository;
    }

    @GetMapping
    public List<SkillDef> listSkills(@RequestParam(value = "q", required = false) @Nullable String query) {
        return skillRegistry.searchSkills(query);
    }

    @GetMapping("/{name}")
    public ResponseEntity<SkillDef> getSkill(@PathVariable("name") String name) {
        return skillRegistry.getSkill(name)
            .map(ResponseEntity::ok)
            .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping(value = "/{name}/raw", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> getSkillMarkdown(@PathVariable("name") String name) {
        return skillRegistry.getSkill(name)
            .map(s -> ResponseEntity.ok(SkillParser.renderSkillMarkdown(s)))
            .orElseGet(() -> ResponseEntity.notFound().build());
    }

    public record ImportSkillRequest(String content, @Nullable String name, @Nullable String pluginName) {}

    @PostMapping("/import")
    public ResponseEntity<SkillDef> importSkill(@RequestBody ImportSkillRequest request) {
        SkillDef parsed = SkillParser.parseSkillMarkdown(request.content(), request.name());
        if (request.pluginName() != null) {
            parsed = parsed.toBuilder().pluginName(request.pluginName()).build();
        }
        skillRegistry.registerSkill(parsed);
        return ResponseEntity.ok(parsed);
    }

    @PostMapping("/{name}/promote")
    public ResponseEntity<AgentSpec> promoteSkillToAgent(
        @PathVariable("name") String name,
        @RequestParam(value = "tenant", defaultValue = "default-tenant") String tenant,
        @RequestBody(required = false) @Nullable AgentCompilationOptions options
    ) {
        var optSkill = skillRegistry.getSkill(name);
        if (optSkill.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        SkillDef skill = optSkill.get();
        AgentSpec compiledAgent = compiler.compileToAgent(skill, options);
        agentRepository.saveSpec(tenant, compiledAgent);
        return ResponseEntity.ok(compiledAgent);
    }

    @GetMapping(value = "/export-agent/{agentName}", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> exportAgentToSkill(
        @PathVariable("agentName") String agentName,
        @RequestParam(value = "tenant", defaultValue = "default-tenant") String tenant,
        @RequestParam(value = "version", defaultValue = "1.0.0") String version
    ) {
        var optSpec = agentRepository.getSpec(tenant, agentName, version);
        if (optSpec.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        String skillMd = compiler.exportToSkillMarkdown(optSpec.get());
        return ResponseEntity.ok(skillMd);
    }
}
