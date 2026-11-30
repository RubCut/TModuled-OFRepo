#!/usr/bin/env python3
"""Import the three selected standard packages built from the repository's source snapshot.

Optional --original-project preserves an existing ZIP byte-for-byte only after
all its uncompressed entries match the freshly built source-snapshot package.
No Gradle commands, network access, installation or device operations are run.
"""
import argparse
from datetime import datetime, timezone
import hashlib
from pathlib import Path
import sys
import zipfile
from import_module import import_module
from repository import ValidationError, decode_json, inspect_archive, json_bytes, require


def entries(path):
    inspect_archive(path)
    with zipfile.ZipFile(path) as archive:
        return {name: archive.read(name) for name in archive.namelist()}


def import_standard(root, original=None):
    config = decode_json((root / "standard-modules.json").read_bytes())
    require(config["schemaVersion"] == 1, "Unsupported standard modules schema")
    name = config["sourceSnapshot"]
    require(isinstance(name, str) and name not in (".", "..") and "/" not in name and "\\" not in name,
            "Invalid source snapshot name")
    snapshot = root / "sources" / name
    inventory = decode_json((snapshot / "source-files.json").read_bytes())
    # Check copied source files still match the captured snapshot, excluding generated build products.
    for relative, expected in inventory["sha256"].items():
        require(hashlib.sha256((snapshot / relative).read_bytes()).hexdigest() == expected,
                f"Source snapshot changed: {relative}")
    candidates = []
    for module in config["modules"]:
        project = module["project"]
        require(project in {"region-module", "always-on-banner-module", "ad-block-module"},
                "Unknown or excluded standard project")
        built = snapshot / project / "build/outputs/module-package" / f"{project}.zip"
        manifest, digest = inspect_archive(built)
        require(manifest["id"] == module["id"], f"Mismatched standard module ID: {project}")
        source_manifest = decode_json((snapshot / project / "src/main/module/module.json").read_bytes())
        require(manifest == source_manifest, f"Built manifest differs from sources: {project}")
        archive = built
        if original:
            previous = original / project / "build/outputs/module-package" / f"{project}.zip"
            if previous.is_file() and entries(previous) == entries(built):
                archive = previous
                _, digest = inspect_archive(archive)
        candidates.append((module, manifest, archive, digest))
    require(len(candidates) == 3 and len({item[0]["id"] for item in candidates}) == 3,
            "Exactly three distinct standard modules are required; Sample/Clipboard/In-app manager are excluded")
    timestamp = datetime.now(timezone.utc).isoformat().replace("+00:00", "Z")
    for module, manifest, archive, digest in candidates:
        project, mid = module["project"], manifest["id"]
        listing = {key: module[key] for key in ("summary", "type", "tags")}
        listing.update({"authorName": "TikTok Moduled contributors", "authorUrl": "https://github.com/RubCut",
                        "sourceUrl": f"https://github.com/RubCut/TModuled-OFRepo/tree/main/sources/{name}/{project}",
                        "updatedAt": timestamp})
        destination = root / "modules" / mid / str(manifest["versionCode"])
        if (destination / "module.zip").exists():
            _, existing = inspect_archive(destination / "module.zip")
            require(existing == digest, f"Refusing to overwrite {mid}: same versionCode, different ZIP")
            print(f"Unchanged {mid}; SHA-256 {digest}")
            continue
        import_module(root, archive, listing)
        (destination / "provenance.json").write_bytes(json_bytes({
            "sourceSnapshot": f"sources/{name}", "project": project,
            "archiveSha256": digest,
            "sourceInventorySha256": hashlib.sha256((snapshot / "source-files.json").read_bytes()).hexdigest(),
            "verification": "Package entries compared to a fresh build of the included sources; no new device test."
        }))
        print(f"Imported {mid} {manifest['version']}; {archive.stat().st_size} bytes; SHA-256 {digest}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--original-project", type=Path)
    args = parser.parse_args()
    try:
        import_standard(Path(__file__).resolve().parents[1], args.original_project)
    except (ValidationError, OSError) as error:
        print(f"Standard import failed: {error}", file=sys.stderr)
        sys.exit(1)
