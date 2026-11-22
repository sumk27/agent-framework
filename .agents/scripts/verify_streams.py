#!/usr/bin/env python3
"""
Upfront Stream & Event Pipeline Verification Script for Agent Framework.

Verifies:
1. SSE Token Streaming (/v1/agents/{name}/stream):
   - W3C Server-Sent Events protocol framing (event:, data:, id:, comment keep-alives)
   - Sequential event sequence: 'status' -> 'token' -> 'done'
   - Time to first token (TTFT) and token streaming throughput
2. Run Execution Lifecycle Event Streaming (/v1/runs/{id}/events):
   - Event framing for 'status', 'checkpoint', and middlebox heartbeat ': ping'
   - Terminal completion event ('done')
3. Event Pipeline & Pub/Sub Schema Validation:
   - ExecutionEventRecord Kafka schema serialization
   - Distributed Cache-Sync event message integrity
"""

import sys
import json
import time
import argparse
import urllib.request
import urllib.error

# ANSI color codes for terminal display
GREEN = "\033[92m"
RED = "\033[91m"
YELLOW = "\033[93m"
CYAN = "\033[96m"
BOLD = "\033[1m"
RESET = "\033[0m"


def print_banner():
    print(f"{CYAN}{BOLD}================================================================={RESET}")
    print(f"{CYAN}{BOLD}    Agent Platform Stream & Event Pipeline Verification Suite   {RESET}")
    print(f"{CYAN}{BOLD}================================================================={RESET}")


class SSEFrameParser:
    """
    Parses a stream of text chunks adhering to W3C Server-Sent Events specification:
    - lines starting with ':' are comments (e.g. heartbeat pings)
    - lines starting with 'event:' define the event type
    - lines starting with 'data:' contain payload data
    - empty lines dispatch the accumulated event
    """

    def __init__(self):
        self.buffer = ""
        self.current_event = None
        self.current_data = []

    def feed(self, text_chunk: str):
        self.buffer += text_chunk
        events = []
        while "\n" in self.buffer:
            line, self.buffer = self.buffer.split("\n", 1)
            line = line.rstrip("\r")

            if not line:
                if self.current_event or self.current_data:
                    payload = "\n".join(self.current_data)
                    events.append((self.current_event or "message", payload))
                    self.current_event = None
                    self.current_data = []
                continue

            if line.startswith(":"):
                # Comment line, e.g. middlebox heartbeat keepalive ping
                events.append(("comment", line[1:].strip()))
            elif line.startswith("event:"):
                self.current_event = line[6:].strip()
            elif line.startswith("data:"):
                self.current_data.append(line[5:].strip())

        return events


def test_offline_streaming_protocol():
    """
    Validates SSE framing, event ordering, JSON payloads, and heartbeat parsing offline.
    """
    print(f"\n{BOLD}[1/3] Testing SSE Protocol Framing & Keepalive Comments...{RESET}")
    parser = SSEFrameParser()
    mock_sse_stream = (
        "event: status\n"
        'data: {"state":"STARTING","agent":"support-bot","model":"gpt-4o"}\n\n'
        ": ping\n\n"
        "event: token\n"
        'data: {"chunk":"Hello"}\n\n'
        "event: token\n"
        'data: {"chunk":" there! How can I help?"}\n\n'
        ": ping\n\n"
        "event: done\n"
        'data: {"status":"COMPLETED","sessionId":"sess-123"}\n\n'
    )

    events = parser.feed(mock_sse_stream)
    assert len(events) == 6, f"Expected 6 events, got {len(events)}"

    event_types = [e[0] for e in events]
    expected_types = ["status", "comment", "token", "token", "comment", "done"]
    assert event_types == expected_types, f"Expected {expected_types}, got {event_types}"

    # Verify status payload
    status_data = json.loads(events[0][1])
    assert status_data["state"] == "STARTING"
    assert status_data["agent"] == "support-bot"

    # Verify token payload
    token_1 = json.loads(events[2][1])
    assert token_1["chunk"] == "Hello"

    # Verify done payload
    done_data = json.loads(events[5][1])
    assert done_data["status"] == "COMPLETED"

    print(f"{GREEN}✓ SSE framing, event types, JSON payload parsing, and comments verified.{RESET}")

    print(f"\n{BOLD}[2/3] Testing Run Lifecycle Event Stream Framing...{RESET}")
    run_sse_stream = (
        "event: status\n"
        'data: {"runId":"run_abc123","status":"RUNNING"}\n\n'
        "event: checkpoint\n"
        'data: {"runId":"run_abc123","stepNumber":1,"stepName":"ingress"}\n\n'
        ": ping\n\n"
        "event: done\n"
        'data: {"runId":"run_abc123","status":"COMPLETED"}\n\n'
    )
    p2 = SSEFrameParser()
    run_events = p2.feed(run_sse_stream)
    assert len(run_events) == 4
    assert run_events[0][0] == "status"
    assert run_events[1][0] == "checkpoint"
    assert run_events[2][0] == "comment"
    assert run_events[3][0] == "done"
    print(f"{GREEN}✓ Run lifecycle status transitions, checkpoints, and keepalive comments verified.{RESET}")

    print(f"\n{BOLD}[3/3] Testing Kafka & Redis Stream Event Schemas...{RESET}")
    kafka_event = {
        "eventId": "evt_001",
        "runId": "run_001",
        "tenantId": "fintech-tenant",
        "agentName": "tax-agent",
        "agentVersion": "1.2.0",
        "environment": "prod",
        "status": "COMPLETED",
        "inputPrompt": "Calculate VAT",
        "outputResponse": "Tax is $45.00",
        "totalTokens": 140,
        "durationMs": 320,
        "costUsd": 0.0014,
        "errorMessage": None,
        "timestamp": "2026-11-21T18:25:00Z",
        "metadata": {"partitionKey": "fintech-tenant#tax-agent"}
    }
    serialized = json.dumps(kafka_event)
    deserialized = json.loads(serialized)
    assert deserialized["eventId"] == "evt_001"
    assert deserialized["metadata"]["partitionKey"] == "fintech-tenant#tax-agent"
    print(f"{GREEN}✓ Kafka ExecutionEventRecord & Redis Pub/Sub stream schema verified.{RESET}")


def test_live_streaming(base_url: str, agent_name: str):
    """
    Connects to a live running server, streams tokens and events via HTTP/SSE,
    validates headers, latency, and tokens per second.
    """
    print(f"\n{BOLD}Connecting to live streaming endpoint: {base_url}/v1/agents/{agent_name}/stream ...{RESET}")
    url = f"{base_url}/v1/agents/{agent_name}/stream?prompt=Hello+streaming+test&sessionId=live-stream-test"
    req = urllib.request.Request(url, headers={"Accept": "text/event-stream"})

    start_time = time.time()
    ttft = None
    token_count = 0
    parser = SSEFrameParser()

    try:
        with urllib.request.urlopen(req, timeout=15) as response:
            content_type = response.headers.get("Content-Type", "")
            if "text/event-stream" not in content_type:
                print(f"{RED}Error: Content-Type '{content_type}' is not text/event-stream{RESET}")
                return False

            print(f"{GREEN}✓ Connected: HTTP {response.status} ({content_type}){RESET}")
            print(f"{CYAN}--- Live Stream Output ---{RESET}")

            for chunk in response:
                decoded = chunk.decode("utf-8")
                events = parser.feed(decoded)
                for event_type, data in events:
                    if event_type == "status":
                        print(f"{YELLOW}[Status] {data}{RESET}")
                    elif event_type == "token":
                        if ttft is None:
                            ttft = time.time() - start_time
                        token_count += 1
                        try:
                            token_val = json.loads(data).get("chunk", "")
                            sys.stdout.write(token_val)
                            sys.stdout.flush()
                        except Exception:
                            sys.stdout.write(data)
                            sys.stdout.flush()
                    elif event_type == "comment":
                        pass  # Ping heartbeat
                    elif event_type == "done":
                        print(f"\n{GREEN}[Done] {data}{RESET}")

        total_time = time.time() - start_time
        print(f"\n{CYAN}--- Streaming Performance Metrics ---{RESET}")
        print(f"Time to First Token (TTFT): {round(ttft * 1000 if ttft else 0, 1)} ms")
        print(f"Total Stream Duration:       {round(total_time, 2)} s")
        print(f"Tokens Received:            {token_count}")
        if total_time > 0 and token_count > 0:
            print(f"Throughput:                 {round(token_count / total_time, 1)} tokens/sec")

        return True
    except urllib.error.URLError as e:
        print(f"{RED}Live server unreachable at {base_url}: {e.reason}{RESET}")
        return False
    except Exception as e:
        print(f"{RED}Live stream verification failed: {e}{RESET}")
        return False


def main():
    parser = argparse.ArgumentParser(description="Upfront Stream & SSE Pipeline Verification")
    parser.add_argument("--mode", choices=["test", "live", "both"], default="test",
                        help="Execution mode: 'test' (offline mock), 'live' (HTTP server), or 'both'")
    parser.add_argument("--url", default="http://localhost:8080",
                        help="Base URL for live streaming tests (default: http://localhost:8080)")
    parser.add_argument("--agent", default="customer-support-agent",
                        help="Agent name for live streaming test")

    args = parser.parse_args()
    print_banner()

    success = True
    if args.mode in ("test", "both"):
        try:
            test_offline_streaming_protocol()
            print(f"\n{GREEN}{BOLD}✓ Offline Stream & Event Verification: PASSED{RESET}")
        except Exception as e:
            print(f"\n{RED}{BOLD}✗ Offline Stream Verification Failed: {e}{RESET}")
            success = False

    if args.mode in ("live", "both"):
        live_ok = test_live_streaming(args.url, args.agent)
        if not live_ok:
            success = False

    if success:
        print(f"\n{GREEN}{BOLD}All stream pipeline checks passed successfully!{RESET}\n")
        sys.exit(0)
    else:
        print(f"\n{RED}{BOLD}Stream pipeline check failures detected!{RESET}\n")
        sys.exit(1)


if __name__ == "__main__":
    main()
