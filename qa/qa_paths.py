"""Local QA paths, independent of the invoking directory or machine account."""
import os
from pathlib import Path

ROOT = Path(__file__).resolve().parent


def sdk_root():
    value = os.environ.get("QA_ANDROID_HOME", "").strip()
    config = ROOT.parent / ".runtime" / "qa-sdk.txt"
    if not value and config.is_file():
        value = config.read_text(encoding="utf-8-sig").strip()
    if not value:
        raise RuntimeError("Set QA_ANDROID_HOME or put the SDK path in .runtime/qa-sdk.txt")
    path = Path(value).expanduser()
    return path.resolve() if path.is_absolute() else (ROOT.parent / path).resolve()


def adb_path():
    path = sdk_root() / "platform-tools" / ("adb.exe" if os.name == "nt" else "adb")
    if not path.is_file():
        raise RuntimeError("ADB is missing from the configured QA Android SDK")
    return str(path)
