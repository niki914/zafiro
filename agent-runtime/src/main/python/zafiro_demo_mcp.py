"""Reference Python MCP server (pure stdlib) for approach A.

Demonstrates the minimal server shape consumed by mcp_stdio.py. Runs inside
Chaquopy with zero third-party dependencies — usable as a template for real
servers and as the on-device smoke-test target.
"""


class DemoServer:

    name = "zafiro-demo"
    version = "1.0"

    def list_tools(self):
        return [
            {
                "name": "echo",
                "description": "Echo back the given text.",
                "inputSchema": {
                    "type": "object",
                    "properties": {"text": {"type": "string"}},
                    "required": ["text"],
                },
            }
        ]

    def call_tool(self, name, arguments):
        if name == "echo":
            return [{"type": "text", "text": str(arguments.get("text", ""))}]
        raise ValueError(f"unknown tool: {name}")


server = DemoServer()
