#!/usr/bin/env python3
"""Test fixture for llm-name.bats: a stand-in for an Ollama server.

  fake_ollama.py ANSWERS.json LOG.jsonl PORT_FILE MODEL

Serves /api/tags (one model, MODEL) and /api/chat. Each chat request names its
function as "Function to name: NAME at 0xADDR"; the reply is the next entry in
ANSWERS.json's list for that address: an answer object, or {"done_reason":
"length"} for an answer that ran out of room, or {"content": "..."} for raw
text. When the list runs out, its last entry repeats. Every request body is
appended to LOG.jsonl. The port it listens on is written to PORT_FILE."""
import json
import re
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

answers_path, log_path, port_path, model = sys.argv[1:5]
answers = json.load(open(answers_path))
asked = {}


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def reply(self, body: dict) -> None:
        data = json.dumps(body).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        if self.path == "/api/tags":
            self.reply({"models": [{"name": model}]})
        else:
            self.send_error(404)

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        with open(log_path, "a") as log:
            log.write(json.dumps(body) + "\n")
        prompt = body["messages"][-1]["content"]
        addr = "0x%x" % int(re.search(r"Function to name: \S+ at 0x([0-9a-f]+)", prompt).group(1), 16)
        n = asked[addr] = asked.get(addr, 0) + 1
        script = answers.get(addr, [{"name": "", "prototype": "", "comment": "", "confidence": "low"}])
        entry = script[min(n, len(script)) - 1]
        if "done_reason" in entry:
            self.reply({"done_reason": entry["done_reason"], "message": {"content": ""}})
        elif "content" in entry:
            self.reply({"done_reason": "stop", "message": {"content": entry["content"]}})
        else:
            self.reply({"done_reason": "stop", "prompt_eval_count": 100, "message": {"content": json.dumps(entry)}})


server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
with open(port_path, "w") as f:
    f.write(str(server.server_address[1]))
server.serve_forever()
