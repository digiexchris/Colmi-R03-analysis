#!/usr/bin/env python3
"""mcp_probe.py TOOL ARGS_JSON -- BRIDGE_CMD...

Starts an MCP server over stdio, initialises it, calls one tool and prints the
text of its result. Exits non-zero if the server never offers the tool or the
call fails. Used by dev.bats to prove the GhidraMCP bridge reaches Ghidra.
"""
import json
import subprocess
import sys
import time

tool, args = sys.argv[1], json.loads(sys.argv[2])
cmd = sys.argv[sys.argv.index("--") + 1:]
proc = subprocess.Popen(cmd, stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
next_id = 0


def request(method, params):
    global next_id
    next_id += 1
    proc.stdin.write(json.dumps({"jsonrpc": "2.0", "id": next_id, "method": method, "params": params}) + "\n")
    proc.stdin.flush()
    while True:
        line = proc.stdout.readline()
        if not line:
            sys.exit("mcp_probe: server closed stdout")
        msg = json.loads(line)
        if msg.get("id") == next_id:
            if "error" in msg:
                sys.exit(f"mcp_probe: {method}: {msg['error']}")
            return msg["result"]


try:
    request("initialize", {"protocolVersion": "2025-06-18", "capabilities": {},
                           "clientInfo": {"name": "mcp_probe", "version": "1"}})
    proc.stdin.write(json.dumps({"jsonrpc": "2.0", "method": "notifications/initialized"}) + "\n")
    proc.stdin.flush()
    # The bridge registers Ghidra's tools once it finds a running instance.
    for _ in range(30):
        names = {t["name"] for t in request("tools/list", {})["tools"]}
        if tool in names:
            break
        time.sleep(1)
    else:
        sys.exit(f"mcp_probe: tool {tool!r} never offered; got {sorted(names)}")
    result = request("tools/call", {"name": tool, "arguments": args})
    print("\n".join(c.get("text", "") for c in result.get("content", [])))
    sys.exit(1 if result.get("isError") else 0)
finally:
    proc.terminate()
