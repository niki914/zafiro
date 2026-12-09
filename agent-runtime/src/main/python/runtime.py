import io
import os
import sys
import threading
import uuid

# WHY: worker writes output to cacheDir/py_output so OS can reclaim stale files and Java avoids Binder payload limits.


class _ThreadRouter:
    # WHY: concurrent Binder threads call exec_code, so stdout/stderr routing is thread-local with fallback to original streams.

    def __init__(self, fallback):
        self._fallback = fallback
        self._local = threading.local()

    def bind(self, writer):
        self._local.writer = writer

    def unbind(self):
        self._local.writer = None

    def _writer(self):
        return getattr(self._local, "writer", None) or self._fallback

    def write(self, s: str) -> int:
        return self._writer().write(s)

    def flush(self):
        self._writer().flush()

    def isatty(self) -> bool:
        return False


class _InlineBuffer:
    MAX_BYTES = 1024 * 1024

    def __init__(self):
        self._buf = io.StringIO()
        self._tail = ""

    def write(self, s: str) -> int:
        self._buf.write(s)
        self._tail = (self._tail + s).encode("utf-8")[-self.MAX_BYTES:].decode(
            "utf-8", errors="ignore"
        )
        return len(s)

    def flush(self):
        pass

    def getvalue(self) -> str:
        return self._buf.getvalue()

    def get_tail(self) -> str:
        return self._tail


_real_stdout = sys.stdout
_real_stderr = sys.stderr
sys.stdout = _ThreadRouter(_real_stdout)
sys.stderr = _ThreadRouter(_real_stderr)


def _new_output_file() -> str:
    out_dir = os.path.join(os.environ.get("ZAFIRO_CACHE_DIR", "/tmp"), "py_output")
    os.makedirs(out_dir, exist_ok=True)
    return os.path.join(out_dir, uuid.uuid4().hex + ".log")


def _combine(out: str, err: str) -> str:
    return out + ("\n--- stderr ---\n" + err if err else "")


def _exec_result(status: str, file_path: str = "", inline_text: str = "") -> dict:
    return {"status": status, "file_path": file_path, "inline_text": inline_text}


def exec_code(code: str, timeout: float = 30.0) -> dict:
    out_path = None
    out_f = err_f = None
    inline_out = inline_err = None
    try:
        out_path = _new_output_file()
        out_f = open(out_path, "w", encoding="utf-8")
        err_f = open(out_path, "a", encoding="utf-8")
    except OSError:
        # WHY: fall back to a 1MB tail-clipped inline buffer when cacheDir is unwritable.
        inline_out = _InlineBuffer()
        inline_err = _InlineBuffer()

    def run():
        sys.stdout.bind(inline_out if inline_out is not None else out_f)
        sys.stderr.bind(inline_err if inline_err is not None else err_f)
        try:
            exec(code, {"__builtins__": __builtins__})
        except Exception as e:
            print(f"{type(e).__name__}: {e}", file=sys.stderr)
        finally:
            for f in (out_f, err_f):
                if f is not None:
                    try:
                        f.flush()
                    except Exception:
                        pass
            sys.stdout.unbind()
            sys.stderr.unbind()

    t = threading.Thread(target=run)
    t.daemon = True
    t.start()
    t.join(timeout=timeout)

    if out_f is not None:
        # WHY: flush without closing because a timed-out worker thread may still be writing.
        for f in (out_f, err_f):
            try:
                f.flush()
            except Exception:
                pass

    if t.is_alive():
        return _exec_result("timeout", file_path=out_path or "")

    if out_path is not None:
        return _exec_result("ok", file_path=out_path)

    return _exec_result(
        "ok", inline_text=_combine(inline_out.get_tail(), inline_err.get_tail())
    )
