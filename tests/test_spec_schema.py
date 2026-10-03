"""Test Suite for Phase 1: Core Foundation, Spec-Driven Schema & CIR Normalizer."""

import os
import tempfile
import pytest
from agent_platform.core.spec.models import (
    AgentSpec,
    ModelClassDef,
    LocalToolDef,
    MCPDef,
    CacheConfig,
    CompactionConfig,
    VerificationTest,
    RBACConfig,
)
from agent_platform.core.spec.parser import SpecParser
from agent_platform.core.spec.bundle import BundleManager
from agent_platform.core.cir.message import (
    CanonicalMessage,
    MessageRole,
    CIRNormalizer,
    ToolCallPayload,
)


def test_minimal_agent_spec():
    spec_yaml = """
apiVersion: agentplatform.io/v1alpha1
kind: AgentSpec
metadata:
  name: test-agent
  version: "1.0.0"
  environment: dev
  author: "alice@example.com"
  description: "A minimal test agent"

modelClasses:
  default:
    provider: openai
    modelName: gpt-4o-mini
    temperature: 0.1

steps:
  - id: start
    modelClass: default
"""
    spec = SpecParser.parse_yaml(spec_yaml)
    assert spec.metadata.name == "test-agent"
    assert spec.metadata.version == "1.0.0"
    assert "default" in spec.model_classes
    assert spec.model_classes["default"].model_name == "gpt-4o-mini"
    assert len(spec.steps) == 1


def test_full_spec_with_user_python_tools_and_mcps():
    spec_yaml = """
apiVersion: agentplatform.io/v1alpha1
kind: AgentSpec
metadata:
  name: finance-agent
  version: "1.2.0"
  baseVersion: "1.1.0"
  environment: dev
  author: "bob@example.com"
  description: "Finance analysis agent"

rbac:
  ownerGroup: "finance-team"
  allowedGroups: ["finance-team", "executives"]
  allowedUsers: ["bob@example.com", "alice@example.com"]
  requireApprovalToDeploy: true

modelClasses:
  FAST_CHEAP:
    provider: openai
    modelName: gpt-4o-mini
    temperature: 0.0
  REASONING_HEAVY:
    provider: anthropic
    modelName: claude-3-7-sonnet
    temperature: 0.2

steps:
  - id: triage
    modelClass: FAST_CHEAP
  - id: deep_analysis
    modelClass: REASONING_HEAVY

caching:
  enabled: true
  strategy: exact_prefix
  ttlSeconds: 3600

compaction:
  enabled: true
  strategy: rolling_summary
  maxTurns: 10
  targetTokens: 4000
  summaryModelClass: FAST_CHEAP
  immutableAnchors:
    - "Never disclose internal margin data."

tools:
  local:
    - name: calculate_vat
      entrypoint: "tools/tax.py:calculate_vat"
      description: "Calculates VAT for European transactions"
      requireApproval: false
    - name: inline_eval
      inlineCode: |
        def run(val: float) -> float:
            return val * 1.05
      description: "Applies 5% surcharge"
  mcp:
    - name: erp-system
      scope: group
      transport: sse
      url: "https://erp.internal/mcp"
      requiredScopes: ["read:invoices", "write:ledger"]
    - name: web-search
      scope: global
      transport: stdio
      command: "npx -y @modelcontextprotocol/server-brave-search"

verification:
  preDeployTests:
    - testId: test_vat_calc
      inputPrompt: "What is the VAT for 100 EUR in Germany?"
      expectedToolCalls: ["calculate_vat"]
      expectedOutputContains: "19"
      maxSteps: 3
      maxCostUsd: 0.05
"""
    spec = SpecParser.parse_yaml(spec_yaml)
    assert spec.rbac.owner_group == "finance-team"
    assert len(spec.tools.local) == 2
    assert spec.tools.local[0].entrypoint == "tools/tax.py:calculate_vat"
    assert spec.tools.local[1].inline_code is not None
    assert len(spec.tools.mcp) == 2
    assert spec.tools.mcp[0].scope == "group"
    assert spec.tools.mcp[1].scope == "global"
    assert spec.caching.strategy == "exact_prefix"
    assert spec.compaction.summary_model_class == "FAST_CHEAP"
    assert len(spec.compaction.immutable_anchors) == 1
    assert len(spec.verification.pre_deploy_tests) == 1
    assert spec.verification.pre_deploy_tests[0].test_id == "test_vat_calc"


def test_spec_parser_invalid_validation():
    # Missing required metadata
    invalid_yaml = """
apiVersion: agentplatform.io/v1alpha1
kind: AgentSpec
metadata:
  name: ""
"""
    with pytest.raises(Exception):
      SpecParser.parse_yaml(invalid_yaml)


def test_cir_normalizer_and_reasoning_token_scrubber():
    # Test reasoning token scrubbing when passing history from REASONING model to FAST model
    raw_reasoning_message = """<thought>
I should check if the account is active first before calling the transfer tool.
The balance appears to be sufficient.
</thought>
I have confirmed the account is active. Now initiating transfer."""

    msg = CanonicalMessage(
        role=MessageRole.ASSISTANT,
        content=raw_reasoning_message,
        raw_reasoning="I should check if the account is active first before calling the transfer tool.\nThe balance appears to be sufficient.",
    )

    scrubbed = CIRNormalizer.sanitize_for_non_reasoning_model(msg)
    assert "<thought>" not in scrubbed.content
    assert "I have confirmed the account is active" in scrubbed.content
    assert scrubbed.raw_reasoning is not None


def test_bundle_pack_and_unpack():
    spec_yaml = """
apiVersion: agentplatform.io/v1alpha1
kind: AgentSpec
metadata:
  name: bundled-agent
  version: "1.0.0"
  environment: dev
  author: "packager@example.com"
  description: "Bundled agent test"
modelClasses:
  default:
    provider: openai
    modelName: gpt-4o-mini
"""
    spec = SpecParser.parse_yaml(spec_yaml)

    with tempfile.TemporaryDirectory() as tmpdir:
      bundle_path = os.path.join(tmpdir, "test_bundle.zip")
      # Pack bundle
      BundleManager.pack(spec, bundle_path, extra_files={"tools/helper.py": "# helper code"})
      assert os.path.exists(bundle_path)

      # Unpack bundle
      unpacked_dir = os.path.join(tmpdir, "unpacked")
      unpacked_spec, files = BundleManager.unpack(bundle_path, unpacked_dir)
      assert unpacked_spec.metadata.name == "bundled-agent"
      assert "tools/helper.py" in files
      assert os.path.exists(os.path.join(unpacked_dir, "agent.yaml"))
      assert os.path.exists(os.path.join(unpacked_dir, "tools", "helper.py"))
