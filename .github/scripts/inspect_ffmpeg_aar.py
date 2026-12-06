"""Produce bounded license/build evidence from the exact Gradle-resolved AAR."""
from io import BytesIO
import hashlib
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import zipfile
from xml.etree import ElementTree

aar, pom = map(Path, sys.argv[1:])
for path in (aar, pom):
    with path.open("rb") as stream:
        print(f"{path.name} sha256={hashlib.file_digest(stream, 'sha256').hexdigest()}")

root = ElementTree.parse(pom).getroot()
ns = {"m": "http://maven.apache.org/POM/4.0.0"}
for license_node in root.findall("m:licenses/m:license", ns):
    print("POM license:", license_node.findtext("m:name", namespaces=ns),
          license_node.findtext("m:url", namespaces=ns))
deps = root.findall("m:dependencies/m:dependency", ns)
if not deps:
    print("POM dependencies: none declared")
for dep in deps:
    print("POM dependency:", ":".join(dep.findtext(f"m:{key}", default="", namespaces=ns)
                                      for key in ("groupId", "artifactId", "version")))

with zipfile.ZipFile(aar) as archive:
    native = sorted(name for name in archive.namelist() if name.endswith(".so"))
    if not native:
        sys.exit("FFmpegKit AAR contains no native libraries")
    for name in native:
        print(f"Native: {name}")
    notice_pattern = re.compile(r"(license|notice|copying|copyright)", re.I)
    notices = [name for name in archive.namelist() if notice_pattern.search(name)]
    for jar in (name for name in archive.namelist() if name.endswith(".jar")):
        with zipfile.ZipFile(BytesIO(archive.read(jar))) as inner:
            notices.extend(f"{jar}!/{name}" for name in inner.namelist()
                           if notice_pattern.search(name))
    for name in sorted(notices):
        print(f"AAR notice: {name}")
    if not notices:
        print("AAR notice: no matching filenames in archive or nested JARs")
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
