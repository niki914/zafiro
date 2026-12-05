"""Unit tests for mcp_stdio.py — pure-stdlib MCP stdio host (approach A).

FIFO open blocks until the peer end opens, so server, request-writer and
response-reader must all be started concurrently (mirrors the Java launcher).
"""

import json
import os
import sys
import tempfile
import threading
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "..", "main", "python"))
import mcp_stdio

STARTED = object()


class McpStdioHostTest(unittest.TestCase):

    def setUp(self):
        self.dir = tempfile.mkdtemp(prefix="mcpstdio_")
        os.mkfifo(os.path.join(self.dir, "in"))
        os.mkfifo(os.path.join(self.dir, "out"))
        self.addCleanup(lambda: mcp_stdio.stop_stdio_server(self.dir))

    def _roundtrip(self, requests, module="zafiro_demo_mcp", timeout=5.0):
        """Start server + both client ends concurrently; return (start_status, responses)."""
        start = {}
        responses = []
        done = threading.Event()

        def run_server():
            start["v"] = mcp_stdio.start_stdio_server(self.dir, module)

        def run_client():
            # FIFO 打开需两端并发；顺序：先写端(in)、再读端(out)。
            with open(os.path.join(self.dir, "in"), "w", encoding="utf-8") as wf, \
                    open(os.path.join(self.dir, "out"), "r", encoding="utf-8") as rf:
                for req in requests:
                    wf.write(json.dumps(req) + "\n")
                    wf.flush()
                    if "id" in req:
                        line = rf.readline()
                        if line:
                            responses.append(json.loads(line))
            done.set()

        ts = threading.Thread(target=run_server, daemon=True)
        tc = threading.Thread(target=run_client, daemon=True)
        ts.start()
        tc.start()
        done.wait(timeout)
        ts.join(timeout)
        return start.get("v"), responses

    def test_initialize_list_and_call(self):
        status, responses = self._roundtrip([
            {"jsonrpc": "2.0", "id": 1, "method": "initialize",
             "params": {"protocolVersion": "2025-06-18", "clientInfo": {"name": "c"}}},
            {"jsonrpc": "2.0", "method": "notifications/initialized"},
            {"jsonrpc": "2.0", "id": 2, "method": "tools/list"},
            {"jsonrpc": "2.0", "id": 3, "method": "tools/call",
             "params": {"name": "echo", "arguments": {"text": "hi"}}},
        ])
        self.assertEqual("started", status["status"])
        self.assertEqual("2025-06-18", responses[0]["result"]["protocolVersion"])
        self.assertEqual(["echo"], [t["name"] for t in responses[1]["result"]["tools"]])
        self.assertEqual([{"type": "text", "text": "hi"}], responses[2]["result"]["content"])

    def test_unknown_method_returns_jsonrpc_error(self):
        _status, responses = self._roundtrip([
            {"jsonrpc": "2.0", "id": 9, "method": "bogus/method"},
        ])
        self.assertEqual(-32601, responses[0]["error"]["code"])

    def test_import_error_is_reported(self):
        # Import failure happens after FIFOs open, so still need a client peer.
        status, _ = self._roundtrip([], module="no_such_module_xyz")
        self.assertEqual("import_error", status["status"])


if __name__ == "__main__":
    unittest.main()
