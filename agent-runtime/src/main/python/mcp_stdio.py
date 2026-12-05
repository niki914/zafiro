"""Pure-stdlib Python MCP stdio server host (approach A).

Chaquopy embeds CPython and cannot install the official ``mcp`` SDK (its
``pydantic-core`` dependency is a native wheel), so this module implements the
MCP **stdio transport framing** and JSON-RPC dispatch directly with the
standard library only — no third-party imports.

A server module (named by the transport's ``command``) is imported and must
expose a ``server`` object with the following minimal, stdlib-friendly shape:

    class MyServer:
        def list_tools(self) -> list[dict]:
            # each: {"name": str, "description": str, "inputSchema": dict}
        def call_tool(self, name: str, arguments: dict) -> list[dict]:
            # each MCP content block: {"type": "text", "text": str}
            # may also return {"type": "image", "data": b64, "mimeType": str}

    server = MyServer()

An optional ``initialize(self, protocol_version, client_info) -> dict`` may
return extra ``serverInfo``/``capabilities`` fields.

Wire: newline-delimited JSON-RPC 2.0 (same as the MCP stdio transport). Java
writes requests to ``<dir>/in`` and reads responses from ``<dir>/out``.
"""

import contextlib
import importlib
import json
import os
import re
import sys
import threading
import traceback

_servers = {}
_lock = threading.Lock()

PROTOCOL_VERSION = "2025-06-18"

# 仅允许点分的 Python 标识符，杜绝把任意输入塞进 importlib（避免加载任意代码）。
_MODULE_NAME_RE = re.compile(r"[A-Za-z_][A-Za-z0-9_]*(\.[A-Za-z_][A-Za-z0-9_]*)*")


def _open_fifo(path, for_read):
    flags = os.O_RDONLY if for_read else os.O_WRONLY
    return os.fdopen(os.open(path, flags), "r" if for_read else "w",
                     buffering=1, encoding="utf-8", newline="")


def _open_both(in_path, out_path):
    """Concurrently open the read(in) and write(out) FIFOs.

    FIFO open blocks until the peer opens the other end; opening the two
    directions on separate threads removes any dependency on the Java side's
    open ordering (avoids read↔read / write↔write deadlock).
    """
    opened = {"read": None, "write": None}
    errors = []

    def open_read():
        try:
            opened["read"] = _open_fifo(in_path, True)
        except OSError as e:
            errors.append(e)

    def open_write():
        try:
            opened["write"] = _open_fifo(out_path, False)
        except OSError as e:
            errors.append(e)

    tr = threading.Thread(target=open_read)
    tw = threading.Thread(target=open_write)
    tr.start()
    tw.start()
    tr.join()
    tw.join()
    if errors:
        for f in opened.values():
            if f is not None:
                with contextlib.suppress(OSError):
                    f.close()
        raise errors[0]
    return opened["read"], opened["write"]


def _error(id_, code, message):
    return {"jsonrpc": "2.0", "id": id_, "error": {"code": code, "message": message}}


def _handle(server, request):
    """Dispatch one JSON-RPC request against the server object.

    Returns the response dict, or None for notifications (no id).
    """
    method = request.get("method")
    request_id = request.get("id")
    if request_id is None:
        # Notification (e.g. notifications/initialized): no response.
        return None
    params = request.get("params") or {}
    try:
        if method == "initialize":
            init = getattr(server, "initialize", None)
            extra = init(params.get("protocolVersion"), params.get("clientInfo")) if init else {}
            result = {
                "protocolVersion": PROTOCOL_VERSION,
                "capabilities": {"tools": {"listChanged": False}},
                "serverInfo": {"name": getattr(server, "name", type(server).__name__),
                               "version": getattr(server, "version", "1.0")},
            }
            if isinstance(extra, dict):
                result.update(extra)
            return {"jsonrpc": "2.0", "id": request_id, "result": result}
        if method == "ping":
            return {"jsonrpc": "2.0", "id": request_id, "result": {}}
        if method == "tools/list":
            tools = server.list_tools()
            return {"jsonrpc": "2.0", "id": request_id, "result": {"tools": tools or []}}
        if method == "tools/call":
            name = params.get("name")
            arguments = params.get("arguments") or {}
            blocks = server.call_tool(name, arguments)
            return {"jsonrpc": "2.0", "id": request_id,
                    "result": {"content": blocks or [], "isError": False}}
        return _error(request_id, -32601, f"method not found: {method}")
    except Exception as e:  # noqa: BLE001  # pylint: disable=broad-exception-caught
        # 工具自身可抛出任意异常；这里必须兜住，否则单个坏工具会终结整个 stdio 循环。
        return _error(request_id, -32603, f"{type(e).__name__}: {e}")


def _serve(read_f, write_f, server, holder):
    for line in read_f:
        line = line.strip()
        if not line:
            continue
        try:
            request = json.loads(line)
        except (ValueError, TypeError):
            continue
        response = _handle(server, request)
        if response is None:
            continue
        try:
            write_f.write(json.dumps(response, ensure_ascii=False) + "\n")
            write_f.flush()
        except OSError as e:
            holder["error"] = f"write failed: {e}"
            break


def _load_module(module_name):
    """Import a server module whose name already passed _MODULE_NAME_RE.

    Uses spec lookup limited to ``sys.path`` (the app's own Python dirs). Any
    import that resolves outside those roots is rejected, so a crafted name
    cannot escape to arbitrary code paths.
    """
    spec = importlib.util.find_spec(module_name)
    if spec is None or not _is_within_environ(spec.origin):
        raise ImportError(f"module not found on app path: {module_name}")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def _is_within_environ(origin):
    if not origin:
        return False
    real = os.path.realpath(origin)
    roots = [os.path.realpath(p) for p in sys.path if p]
    return any(real == r or real.startswith(r + os.sep) for r in roots)


def start_stdio_server(server_dir, module_name):
    with _lock:
        if server_dir in _servers:
            return {"status": "already_running", "server_dir": server_dir}

        read_f, write_f = _open_both(os.path.join(server_dir, "in"),
                                     os.path.join(server_dir, "out"))

        if not _MODULE_NAME_RE.fullmatch(module_name or ""):
            for f in (read_f, write_f):
                with contextlib.suppress(OSError):
                    f.close()
            return {
                "status": "import_error",
                "error": f"invalid module name: {module_name!r}",
            }

        try:
            module = _load_module(module_name)
            server = getattr(module, "server", None)
            if server is None:
                raise RuntimeError(f"module '{module_name}' has no 'server' attribute")
        except Exception as e:  # noqa: BLE001  # pylint: disable=broad-exception-caught
            for f in (read_f, write_f):
                with contextlib.suppress(OSError):
                    f.close()
            return {
                "status": "import_error",
                "error": f"{type(e).__name__}: {e}",
                "trace": traceback.format_exc(),
            }

        holder = {"thread": None, "error": None, "read": read_f, "write": write_f}

        def run():
            try:
                _serve(read_f, write_f, server, holder)
            except Exception as e:  # noqa: BLE001  # pylint: disable=broad-exception-caught
                holder["error"] = f"{type(e).__name__}: {e}"

        t = threading.Thread(target=run, name=f"mcp-stdio-{module_name}")
        t.daemon = True
        t.start()
        holder["thread"] = t
        _servers[server_dir] = holder
        return {"status": "started", "module": module_name}


def stop_stdio_server(server_dir):
    with _lock:
        holder = _servers.pop(server_dir, None)
    if holder is None:
        return {"status": "not_running"}
    for key in ("read", "write"):
        f = holder.get(key)
        if f is not None:
            with contextlib.suppress(OSError):
                f.close()
    thread = holder.get("thread")
    if thread is not None:
        thread.join(timeout=2.0)
    return {"status": "stopped", "error": holder.get("error")}


def stdio_server_status(server_dir):
    with _lock:
        holder = _servers.get(server_dir)
    if holder is None:
        return {"running": False}
    thread = holder.get("thread")
    return {"running": bool(thread and thread.is_alive()), "error": holder.get("error")}
