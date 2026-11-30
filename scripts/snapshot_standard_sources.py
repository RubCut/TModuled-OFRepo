#!/usr/bin/env python3
"""Create a self-contained, source-only build of the three selected standard modules.

Reads the original project without changing it. Never copies APKs, build outputs,
local.properties, credentials or device state. Refuses to overwrite a snapshot.
"""
import argparse
import hashlib
from pathlib import Path
import shutil
import sys
from repository import ValidationError, json_bytes, require

PROJECTS = ("region-module", "always-on-banner-module", "ad-block-module", "module-api", "core")

BUILD = '''// Source-only distribution of the standard modules. No manager, patcher or runtime build.
ext {
    compileSdkVersion = 35
    minSdkVersion = 28
    junitVersion = '4.13.2'
}
apply from: 'gradle/android-jar.gradle'
subprojects {
    tasks.withType(Test).configureEach {
        maxHeapSize = '512m'
        maxParallelForks = 1
        jvmArgs '-XX:MaxMetaspaceSize=256m', '-XX:ActiveProcessorCount=2'
    }
    tasks.withType(JavaExec).configureEach {
        maxHeapSize = '512m'
        jvmArgs '-XX:MaxMetaspaceSize=256m', '-XX:ActiveProcessorCount=2'
    }
}
'''


def snapshot(source, target):
    require(not target.exists(), f"Snapshot already exists: {target}")
    files = [source / name for name in ("gradlew", "gradlew.bat", "gradle.properties", "LICENSE")]
    files.extend(path for path in (source / "gradle").rglob("*") if path.is_file())
    for project in PROJECTS:
        files.append(source / project / "build.gradle")
        files.extend(path for path in (source / project / "src").rglob("*") if path.is_file())
    for name in ("docs/AD_BLOCK_MODULE.md", "docs/ALWAYS_ON_BANNER_MODULE.md", "docs/REGION_MODULE.md",
                 "docs/MODULE_AUTHORING.md"):
        files.append(source / name)
    for path in files:
        require(path.is_file() and not path.is_symlink(), f"Missing or symlink source: {path}")
    hashes = {}
    for path in sorted(set(files)):
        relative = path.relative_to(source)
        destination = target / relative
        destination.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(path, destination)
        hashes[relative.as_posix()] = hashlib.sha256(destination.read_bytes()).hexdigest()
    (target / "build.gradle").write_text(BUILD)
    settings = '''dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = 'moduled-standard-modules'
'''
    settings += "\n".join(f"include ':{project}'" for project in PROJECTS) + "\n"
    (target / "settings.gradle").write_text(settings)
    (target / "source-files.json").write_bytes(json_bytes({
        "upstream": "https://github.com/RubCut/TIkTok-Moduled",
        "note": "Snapshot includes local, not-yet-committed upstream work. build.gradle and settings.gradle are source-only build adapters; copied source files are unchanged.",
        "sha256": hashes
    }))
    return len(hashes)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("name", help="New immutable directory name below sources/")
    args = parser.parse_args()
    require(args.name and args.name not in (".", "..") and "/" not in args.name and "\\" not in args.name,
            "Expected a single snapshot directory name")
    root = Path(__file__).resolve().parents[1]
    count = snapshot(args.source.resolve(), root / "sources" / args.name)
    print(f"Copied {count} source/build files into sources/{args.name}; original project was not changed.")


if __name__ == "__main__":
    try:
        main()
    except (ValidationError, OSError) as error:
        print(f"Snapshot failed: {error}", file=sys.stderr)
        sys.exit(1)
