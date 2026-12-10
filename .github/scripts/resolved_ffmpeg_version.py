"""Select the FFmpegKit version from the actual release runtime report."""
from pathlib import Path
import re
import sys

MODULE = r"^[+\\]--- dev\.ffmpegkit-maintained:ffmpeg-kit-full:"
VERSION = r"([0-9]+\.[0-9]+\.[0-9]+)"
RECORD = re.compile(MODULE + VERSION + r"(?: -> " + VERSION + r")?(?: \(\*\))?$")


def resolved_version(report):
    lines = report.splitlines()
    if sum(line.startswith("releaseRuntimeClasspath - ") for line in lines) != 1:
        raise ValueError("Expected exactly one releaseRuntimeClasspath report")
    records = [line for line in lines if re.match(MODULE, line)]
    if len(records) != 1:
        raise ValueError("Expected exactly one direct FFmpegKit Full dependency")
    match = RECORD.fullmatch(records[0])
    if not match:
        raise ValueError("FFmpegKit Full dependency is unresolved or has an unsupported version")
    return match.group(2) or match.group(1)


if __name__ == "__main__":
    try:
        if len(sys.argv) != 2:
            raise ValueError("Usage: resolved_ffmpeg_version.py RELEASE_RUNTIME_REPORT")
        print(resolved_version(Path(sys.argv[1]).read_text()))
    except (ValueError, OSError) as failure:
        sys.exit(f"Dependency evidence: {failure}")
