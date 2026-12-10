"""Fetch and validate approved external module descriptors as inert data."""
import hashlib
import ipaddress
import json
from pathlib import Path
import re
import socket
import tempfile
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener
import zipfile

from repository import (MAX_ARCHIVE, MAX_DESCRIPTOR, MANIFEST_FIELDS, ValidationError,
                        decode_json, https_url, inspect_archive, module_id, require,
                        module_category, string_list, text, validate_manifest)

RAW_HOSTS = {"raw.githubusercontent.com"}
ASSET_HOSTS = {"github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com",
               "github-releases.githubusercontent.com"}
DESCRIPTOR_DISPLAY = {"summary", "type", "tags", "license", "testingAndLimitations"}
# "compatibility" stays optional so legacy descriptors keep refreshing, but it is never
# published: the catalog must not bind modules to specific TikTok or Android versions.
DESCRIPTOR_OPTIONAL = DESCRIPTOR_DISPLAY | {"iconUrl", "screenshots", "authorName", "authorUrl", "sourceUrl",
                       "authorKeyFingerprint", "signature", "compatibility", "changelog"}
DESCRIPTOR_REQUIRED = MANIFEST_FIELDS | DESCRIPTOR_DISPLAY | {"downloadUrl", "archiveSha256", "authorName", "sourceUrl"}


def validate_descriptor_url(url, initial=True):
    https_url(url)
    parts = urlsplit(url)
    require(parts.hostname in RAW_HOSTS and parts.query == "" and
            re.fullmatch(r"/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+/(?:[A-Za-z0-9_.-]+/)*module\.json", parts.path),
            "Module JSON URL must be a raw.githubusercontent.com .../module.json URL")
    return url


def validate_archive_url(url, initial=False):
    https_url(url)
    parts = urlsplit(url)
    require(parts.hostname in ASSET_HOSTS, "Only public GitHub release/attachment archive hosts are accepted")
    if initial:
        require(parts.hostname == "github.com" and not parts.query and
                re.fullmatch(r"/(?:[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+/releases/download/[^/]+/[^/]+|user-attachments/files/[0-9]+/[^/]+)\.zip", parts.path),
                "downloadUrl must be a direct GitHub Release or issue attachment .zip URL")
    return url


def _check_public_host(url, allowed_hosts):
    https_url(url)
    host = urlsplit(url).hostname.lower()
    require(host in allowed_hosts, f"Unsupported download host: {host}")
    try:
        addresses = {item[4][0] for item in socket.getaddrinfo(host, 443, type=socket.SOCK_STREAM)}
        require(bool(addresses) and all(ipaddress.ip_address(address).is_global for address in addresses),
                f"Download host does not resolve exclusively to public IP addresses: {host}")
    except (OSError, ValueError) as error:
        raise ValidationError(f"Could not verify public download host: {host}") from error


class _CheckedRedirects(HTTPRedirectHandler):
    def __init__(self, allowed_hosts):
        super().__init__()
        self.allowed_hosts = allowed_hosts
        self.max_redirections = 5
        self.max_repeats = 2

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        _check_public_host(newurl, self.allowed_hosts)
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def fetch_bytes(url, limit, allowed_hosts):
    _check_public_host(url, allowed_hosts)
    request = Request(url, headers={"User-Agent": "TModuled-OFRepo-catalog-refresh",
                                    "Accept": "application/octet-stream, application/json"})
    with build_opener(_CheckedRedirects(allowed_hosts)).open(request, timeout=30) as response:
        _check_public_host(response.url, allowed_hosts)
        data = response.read(limit + 1)
    require(len(data) <= limit, "Remote response exceeds configured size limit")
    return data


def validate_external_descriptor(value):
    require(isinstance(value, dict) and not set(value) - (DESCRIPTOR_REQUIRED | DESCRIPTOR_OPTIONAL),
            "module.json contains unsupported descriptor fields")
    require(DESCRIPTOR_REQUIRED <= set(value), "module.json is missing required fields")
    manifest = {key: value[key] for key in MANIFEST_FIELDS}
    validate_manifest(manifest)
    for field in ("summary", "type", "license", "testingAndLimitations", "authorName", "sourceUrl"):
        text(value[field], field, 8192 if field in {"license", "testingAndLimitations"} else 1000)
    module_category(value["type"])
    string_list(value["tags"], "tags", 16)
    validate_archive_url(value["downloadUrl"], initial=True)
    digest = value["archiveSha256"]
    require(isinstance(digest, str) and re.fullmatch(r"[a-fA-F0-9]{64}", digest)
            and not re.fullmatch(r"0{64}", digest), "archiveSha256 must be a non-zero SHA-256 hex value")
    for field in ("authorName",):
        if field in value:
            text(value[field], field, 512)
    for field in ("authorUrl", "sourceUrl", "iconUrl"):
        if field in value:
            https_url(value[field])
    if "screenshots" in value:
        require(isinstance(value["screenshots"], list) and len(value["screenshots"]) <= 8,
                "screenshots must be a list of at most eight HTTPS URLs")
        for url in value["screenshots"]:
            https_url(url)
    if "compatibility" in value:
        compatibility = value["compatibility"]
        require(isinstance(compatibility, dict) and not set(compatibility) - {"android", "versions"},
                "compatibility supports only android and versions")
        for field, values in compatibility.items():
            string_list(values, f"compatibility.{field}", 64)
    if "changelog" in value:
        text(value["changelog"], "changelog", 8192, empty=True)
    if "authorKeyFingerprint" in value:
        require(isinstance(value["authorKeyFingerprint"], str)
                and re.fullmatch(r"[a-fA-F0-9]{64}", value["authorKeyFingerprint"]),
                "authorKeyFingerprint must be a SHA-256 hex value")
    if "signature" in value:
        text(value["signature"], "signature", 4096, empty=True)
    return manifest


def validate_external_package(descriptor, archive, expected_id=None):
    manifest, digest = inspect_archive(archive)
    require(digest == descriptor["archiveSha256"].lower(),
            "Downloaded ZIP does not match module.json archiveSha256")
    require(manifest == {key: descriptor[key] for key in MANIFEST_FIELDS},
            "Downloaded ZIP module.json differs from the external descriptor")
    require(manifest["targetPackages"] == ["com.zhiliaoapp.musically"],
            "External module must target TikTok only")
    if expected_id is not None:
        require(manifest["id"] == expected_id, "Module ID differs from the registered source")
    return manifest, digest


def load_registry(root):
    registry = decode_json((root / "module-sources.json").read_bytes())
    require(isinstance(registry, dict) and set(registry) == {"schemaVersion", "modules"}
            and type(registry["schemaVersion"]) is int and registry["schemaVersion"] == 1
            and isinstance(registry["modules"], list) and len(registry["modules"]) <= 500,
            "Invalid module-sources.json")
    seen_ids, seen_urls = set(), set()
    for source in registry["modules"]:
        required = {"id", "descriptorUrl", "issue", "submittedBy"}
        require(isinstance(source, dict) and set(source) == required,
                "Each module source must contain the reviewed source and provenance fields")
        module_id(source["id"])
        validate_descriptor_url(source["descriptorUrl"])
        for field in ("issue", "submittedBy"):
            text(source[field], field, 8192)
        require(source["id"] not in seen_ids and source["descriptorUrl"] not in seen_urls,
                "Duplicate module ID or module JSON URL in module-sources.json")
        seen_ids.add(source["id"])
        seen_urls.add(source["descriptorUrl"])
    return registry["modules"]


def inspect_source(source, descriptor_bytes, archive_bytes):
    validate_descriptor_url(source["descriptorUrl"])
    descriptor = decode_json(descriptor_bytes)
    manifest = validate_external_descriptor(descriptor)
    require(manifest["id"] == source["id"], "module.json ID differs from the registered source")
    with tempfile.TemporaryDirectory(prefix="tmoduled-external-") as temporary:
        archive = Path(temporary) / "module.zip"
        archive.write_bytes(archive_bytes)
        manifest, digest = validate_external_package(descriptor, archive, source["id"])
    return {"source": source, "descriptor": descriptor, "manifest": manifest, "sha256": digest}


def fetch_source(source):
    descriptor_url = validate_descriptor_url(source["descriptorUrl"])
    descriptor = decode_json(fetch_bytes(descriptor_url, MAX_DESCRIPTOR, RAW_HOSTS))
    manifest = validate_external_descriptor(descriptor)
    require(manifest["id"] == source["id"], "module.json ID differs from the registered source")
    archive_url = validate_archive_url(descriptor["downloadUrl"], initial=True)
    archive_bytes = fetch_bytes(archive_url, MAX_ARCHIVE, ASSET_HOSTS)
    with tempfile.TemporaryDirectory(prefix="tmoduled-external-") as temporary:
        archive = Path(temporary) / "module.zip"
        archive.write_bytes(archive_bytes)
        manifest, digest = validate_external_package(descriptor, archive, source["id"])
    return {"source": source, "descriptor": descriptor, "manifest": manifest,
            "sha256": digest, "archiveBytes": len(archive_bytes)}
