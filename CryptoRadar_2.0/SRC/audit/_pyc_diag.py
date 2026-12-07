from pathlib import Path
import subprocess

ROOT = "D:/crypto"
def git(*args):
    return subprocess.run(["git", "-C", ROOT] + list(args),
                          capture_output=True, text=True, encoding="utf-8", errors="replace")

gi = Path(ROOT) / ".gitignore"
raw = gi.read_bytes()
print("--- tail bytes ---")
print(raw[-260:])
print("--- check-ignore ---")
print(git("check-ignore", "-v", "CryptoRadar_2.0/SRC/audit/__pycache__/attribution.cpython-312.pyc").stdout.strip() or "(not ignored)")
print("--- gitignore --list ---")
print(git("config", "--get", "core.excludesfile").stdout.strip() or "(no global excludes)")

# rewrite the file cleanly with LF, keeping all existing rules
lines = [l for l in raw.decode("utf-8", "replace").replace("\r\n", "\n").split("\n")]
clean = [l for l in lines if l.strip() and l.strip() != "__pycache__/" and l.strip() not in ("*.pyc", "*.pyo")]
clean += ["", "# Python bytecode caches (never commit)", "__pycache__/", "*.pyc", "*.pyo", ""]
gi.write_text("\n".join(clean), encoding="utf-8", newline="\n")
print("--- after rewrite, check-ignore ---")
print(git("check-ignore", "-v", "CryptoRadar_2.0/SRC/audit/__pycache__/attribution.cpython-312.pyc").stdout.strip() or "(still not ignored)")
