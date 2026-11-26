package com.agentplatform.skills.compiler;

import com.agentplatform.skills.model.AgentCompilationOptions;
import com.agentplatform.skills.model.SkillDef;
import com.agentplatform.skills.parser.SkillParser;
import com.agentplatform.spec.model.*;
import org.jspecify.annotations.Nullable;

import java.util.*;

/**
 * Bidirectional Compiler between Open Standard Skills (SKILL.md) and platform Agent Specifications (AgentSpec).
 * Enables:
 * 1. Materializing any open-standard Skill into a fully autonomous, production AgentSpec (Mode 2).
 * 2. Exporting any platform AgentSpec into an open-standard SKILL.md archive for portability.
 */
public class SkillAgentCompiler {

    /**
     * Promotes an open-standard SkillDef into a complete, executable AgentSpec.
     */
    public AgentSpec compileToAgent(SkillDef skill, @Nullable AgentCompilationOptions options) {
        AgentCompilationOptions opts = options != null ? options : AgentCompilationOptions.defaults();

        MetadataDef metadata = new MetadataDef(
            skill.name(),
            skill.version(),
            null,
            opts.environment() != null ? opts.environment() : "prod",
            skill.author() != null ? skill.author() : (opts.ownerGroup() != null ? opts.ownerGroup() : "system"),
            skill.description(),
            skill.tags(),
            VersionMigrationPolicy.PIN_TO_OLD
        );

        StringBuilder instructionsBuilder = new StringBuilder(skill.instructions().trim());
        if (!skill.references().isEmpty()) {
            instructionsBuilder.append("\n\n## References & Rulebooks\n");
            for (Map.Entry<String, String> ref : skill.references().entrySet()) {
                instructionsBuilder.append("\n### ").append(ref.getKey()).append("\n")
                    .append(ref.getValue().trim()).append("\n");
            }
        }

        String provider = opts.modelProvider() != null ? opts.modelProvider() : "openai";
        String modelName = opts.modelName() != null ? opts.modelName() : "gpt-4o-mini";
        double temp = opts.temperature() != null ? opts.temperature() : 0.1;
        int maxTokens = opts.maxTokens() != null ? opts.maxTokens() : 2500;

        ModelClassDef defaultModel = new ModelClassDef(provider, modelName, temp, 1.0, maxTokens, List.of(), null);
        Map<String, ModelClassDef> modelClasses = Map.of("DEFAULT", defaultModel);

        List<LocalToolDef> localTools = new ArrayList<>();
        for (Map.Entry<String, String> script : skill.scripts().entrySet()) {
            String scriptName = script.getKey().replace(".", "_");
            localTools.add(new LocalToolDef(
                scriptName,
                null,
                script.getValue(),
                "Helper script from skill " + skill.name() + ": " + script.getKey(),
                Map.of(),
                false,
                60,
                null
            ));
        }

        ToolCollectionDef tools = new ToolCollectionDef(
            localTools,
            List.of(),
            List.of(),
            skill.tools()
        );

        String stepId = "execute_" + skill.name().replace("-", "_");
        List<String> stepToolNames = new ArrayList<>(skill.tools());
        for (LocalToolDef lt : localTools) {
            stepToolNames.add(lt.name());
        }

        StepDef mainStep = StepDef.builder(stepId)
            .modelClass("DEFAULT")
            .systemPrompt(instructionsBuilder.toString())
            .tools(stepToolNames)
            .timeoutSeconds(120)
            .build();

        List<TriggerDef> mergedTriggers = new ArrayList<>(skill.triggers());
        mergedTriggers.addAll(opts.additionalTriggers());

        List<SinkDef> sinks = new ArrayList<>(opts.additionalSinks());

        return AgentSpec.builder(metadata)
            .instructions(instructionsBuilder.toString())
            .rbac(new RBACConfig(opts.ownerGroup(), List.of(opts.ownerGroup() != null ? opts.ownerGroup() : "developers"), List.of(), false))
            .modelClasses(modelClasses)
            .steps(List.of(mainStep))
            .tools(tools)
            .triggers(mergedTriggers)
            .sinks(sinks)
            .skills(List.of(skill.name()))
            .executionMode(opts.executionMode() != null ? opts.executionMode() : "tool_calling")
            .build();
    }

    /**
     * Exports a platform AgentSpec into an open-standard SkillDef.
     */
    public SkillDef exportToSkill(AgentSpec agentSpec) {
        Set<String> allTools = new LinkedHashSet<>();
        if (agentSpec.tools() != null) {
            agentSpec.tools().local().forEach(t -> allTools.add(t.name()));
            agentSpec.tools().mcp().forEach(m -> allTools.add(m.name()));
            allTools.addAll(agentSpec.tools().catalog());
        }
        if (agentSpec.steps() != null) {
            for (StepDef s : agentSpec.steps()) {
                allTools.addAll(s.tools());
            }
        }

        Map<String, String> scripts = new LinkedHashMap<>();
        if (agentSpec.tools() != null) {
            for (LocalToolDef lt : agentSpec.tools().local()) {
                if (lt.inlineCode() != null && !lt.inlineCode().isBlank()) {
                    scripts.put(lt.name() + ".py", lt.inlineCode());
                }
            }
        }

        return SkillDef.builder(agentSpec.metadata().name())
            .description(agentSpec.metadata().description())
            .instructions(agentSpec.instructions() != null ? agentSpec.instructions() : "")
            .tools(new ArrayList<>(allTools))
            .triggers(agentSpec.triggers() != null ? agentSpec.triggers() : List.of())
            .tags(agentSpec.metadata().tags())
            .version(agentSpec.metadata().version())
            .author(agentSpec.metadata().author())
            .scripts(scripts)
            .build();
    }

    /**
     * Renders an AgentSpec directly into standard SKILL.md Markdown format.
     */
    public String exportToSkillMarkdown(AgentSpec agentSpec) {
        SkillDef skill = exportToSkill(agentSpec);
        return SkillParser.renderSkillMarkdown(skill);
    }
}
