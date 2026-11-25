package com.agentplatform.llm.cache;

import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * 3-Tier Cascading Resolver for Prompt Cache Rules:
 * EffectiveRule = GlobalDefault ⊕ ProviderDefaults[provider] ⊕ ModelOverrides[model]
 */
@Component
public class PromptCacheRuleResolver {

    private final PromptCacheProperties properties;

    public PromptCacheRuleResolver(PromptCacheProperties properties) {
        this.properties = properties;
    }

    public PromptCacheRule resolve(String provider, String modelName) {
        if (!properties.isEnabled()) {
            return PromptCacheRule.unsupported();
        }

        // 1. Tier 1: Global Platform Default
        PromptCacheRule resolved = properties.getDefaultRule();

        // 2. Tier 2: Provider Defaults Overlay
        String pKey = provider.toLowerCase(Locale.ROOT).trim();
        if (properties.getProviders().containsKey(pKey)) {
            resolved = resolved.mergeWith(properties.getProviders().get(pKey));
        }

        // 3. Tier 3: Model-Specific Overlay
        String mKey = modelName.toLowerCase(Locale.ROOT).trim();
        for (var entry : properties.getModels().entrySet()) {
            if (mKey.contains(entry.getKey().toLowerCase(Locale.ROOT).trim())) {
                resolved = resolved.mergeWith(entry.getValue());
                break;
            }
        }

        return resolved;
    }
}
