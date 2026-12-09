import shlex
import subprocess
import sys


def su_run(args, timeout=15):
    cmd = ["su", "-c", " ".join(shlex.quote(a) for a in args)]
    return subprocess.run(cmd, capture_output=True, text=True, timeout=timeout)


def main():
    # WHY: am start without root throws SecurityException, so launch via su.
    try:
        result = su_run(["am", "start", "-n", "com.tencent.mm/com.tencent.mm.ui.LauncherUI"])
    except FileNotFoundError:
        print("未找到 su：需要 root（Magisk / KernelSU 授权后重试）", file=sys.stderr)
        raise SystemExit(2)
    if result.returncode != 0:
        print((result.stderr or result.stdout).strip())
        raise SystemExit(1)
    print("WeChat launched.")
