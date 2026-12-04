#!/usr/bin/env python3
"""Rebuild the catalog from approved module.json URLs and their verified ZIPs."""
from datetime import datetime, timezone
from pathlib import Path
import sys
from urllib.parse import urljoin

from external_modules import fetch_bytes, fetch_source, load_registry
from repository import (MAX_CATALOG, CategoryValidationError, ValidationError, config_for,
                        decode_json, json_bytes, module_category, require)
from build import build


def read_previous(base_url, sources):
    if not sources:
        return {}
    url = urljoin(base_url, "data/catalog.json")
    data = decode_json(fetch_bytes(url, MAX_CATALOG, {"rubcut.github.io"}))
    require(isinstance(data, dict) and isinstance(data.get("modules"), list),
            "Previously published catalog is unavailable or invalid; refusing unverified update")
    return {module["id"]: module for module in data["modules"]
            if isinstance(module, dict) and isinstance(module.get("id"), str)}


def check_previous_package(mid, manifest, digest, previous):
    old_code = previous.get("versionCode")
    old_hash = previous.get("archiveSha256")
    require(type(old_code) is int and isinstance(old_hash, str),
            f"Previously published version metadata is invalid for {mid}")
    require(manifest["versionCode"] >= old_code,
            f"Refusing version rollback for {mid}: {manifest['versionCode']} < {old_code}")
    require(manifest["versionCode"] != old_code or digest == old_hash,
            f"Refusing changed package bytes without increasing versionCode for {mid}")


def refresh(root, *, source_fetcher=fetch_source, previous=None):
    root = Path(root).resolve()
    config = config_for(root)
    sources = load_registry(root)
    if previous is None:
        previous = read_previous(config["baseUrl"], sources)
    fetched = [source_fetcher(source) for source in sources]
    index = build(root)
    web_path = root / "dist/data/catalog.json"
    web = decode_json(web_path.read_bytes())
    local_modules = {module["id"]: module for module in web["modules"]}
    generated = datetime.now(timezone.utc).isoformat().replace("+00:00", "Z")
    for item in fetched:
        source, descriptor, manifest = item["source"], item["descriptor"], item["manifest"]
        category_label = module_category(descriptor["type"])["label"]
        mid = manifest["id"]
        local = local_modules.get(mid)
        prior = previous.get(mid, local)
        # An approved external source may take over a locally hosted listing.
        # Check both baselines, keeping local archives and their old URLs intact.
        for baseline in (local, prior):
            if baseline is not None:
                check_previous_package(mid, manifest, item["sha256"], baseline)
        if prior:
            old_code = prior.get("versionCode")
            old_hash = prior.get("archiveSha256")
            same_package = manifest["versionCode"] == old_code and item["sha256"] == old_hash
            previous_author = prior.get("author", {}) if isinstance(prior.get("author"), dict) else {}
            try:
                previous_category = module_category(prior.get("type"))["label"]
            except CategoryValidationError:
                previous_category = None
            metadata_changed = any((
                prior.get("summary") != descriptor["summary"],
                previous_category != category_label,
                prior.get("tags") != descriptor["tags"],
                prior.get("license") != descriptor["license"],
                prior.get("testingAndLimitations") != descriptor["testingAndLimitations"],
                prior.get("changelog") != descriptor.get("changelog"),
                prior.get("repository") != descriptor.get("sourceUrl", ""),
                previous_author.get("name") != descriptor.get("authorName", source["submittedBy"]),
                previous_author.get("url") != descriptor.get("authorUrl"),
                prior.get("compatibility", {}) != descriptor.get("compatibility", {}),
                prior.get("iconUrl") != descriptor.get("iconUrl"),
                prior.get("screenshots") != descriptor.get("screenshots"),
            ))
            updated_at = prior.get("updatedAt", generated) if same_package and not metadata_changed else generated
        else:
            updated_at = generated
        descriptor_url = source["descriptorUrl"]
        index["modules"] = [entry for entry in index["modules"] if entry["id"] != mid]
        web["modules"] = [module for module in web["modules"] if module["id"] != mid]
        index["modules"].append({"id": mid, "name": manifest["name"],
                                  "description": descriptor["summary"],
                                  "manifestUrl": descriptor_url})
        author = {"name": descriptor.get("authorName", source["submittedBy"])}
        if "authorUrl" in descriptor:
            author["url"] = descriptor["authorUrl"]
        module = {
            **manifest,
            "downloadUrl": descriptor["downloadUrl"],
            "archiveSha256": item["sha256"],
            "manifestUrl": descriptor_url,
            "summary": descriptor["summary"],
            "type": category_label,
            "tags": descriptor["tags"],
            "author": author,
            "repository": descriptor.get("sourceUrl", ""),
            "updatedAt": updated_at,
            "compatibility": descriptor.get("compatibility", {}),
            "status": "listed",
            "license": descriptor["license"],
            "testingAndLimitations": descriptor["testingAndLimitations"],
        }
        if "changelog" in descriptor:
            module["changelog"] = descriptor["changelog"]
        for field in ("authorName", "authorUrl", "sourceUrl", "iconUrl", "screenshots"):
            if field in descriptor:
                module[field] = descriptor[field]
        web["modules"].append(module)
    index["updatedAt"] = generated
    web["generatedAt"] = generated
    require(len(json_bytes(index)) <= MAX_CATALOG and len(json_bytes(web)) <= MAX_CATALOG,
            "Generated catalog exceeds 2 MiB")
    (root / "dist/catalog.json").write_bytes(json_bytes(index))
    web_path.write_bytes(json_bytes(web))
    return {"modules": len(fetched), "catalog": index}


if __name__ == "__main__":
    try:
        result = refresh(Path(__file__).resolve().parents[1])
        print(f"Refreshed {result['modules']} external module(s); catalog has "
              f"{len(result['catalog']['modules'])} module(s)")
    except (ValidationError, OSError, ValueError) as error:
        print(f"Catalog refresh failed: {error}", file=sys.stderr)
        sys.exit(1)
