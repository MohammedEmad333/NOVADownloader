"""Produce bounded license/build evidence from the exact Gradle-resolved AAR."""
import hashlib
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import zipfile

aar, pom = map(Path, sys.argv[1:])
for path in (aar, pom):
    with path.open("rb") as stream:
        print(f"{path.name} sha256={hashlib.file_digest(stream, 'sha256').hexdigest()}")

with zipfile.ZipFile(aar) as archive:
    native = sorted(name for name in archive.namelist() if name.endswith(".so"))
    if not native:
        sys.exit("FFmpegKit AAR contains no native libraries")
    for name in native:
        print(f"Native: {name}")
    for name in sorted(archive.namelist()):
        if re.search(r"(license|notice|copying|copyright)", name, re.I):
            print(f"AAR notice: {name}")
    with tempfile.TemporaryDirectory() as temp:
        for name in native:
            if not re.fullmatch(r"jni/[^/]+/libavutil\.so", name):
                continue
            elf = Path(temp) / "libavutil.so"
            elf.write_bytes(archive.read(name))
            strings = subprocess.check_output(["strings", "-a", str(elf)], text=True)
            configs = [line.strip() for line in strings.splitlines()
                       if "--enable-" in line and "--arch=" in line]
            if not configs:
                sys.exit(f"Could not identify FFmpeg configure arguments in {name}")
            for config in sorted(set(configs)):
                print(f"Configure {name}: {config}")
