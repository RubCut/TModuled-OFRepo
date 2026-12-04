"""Build static metadata from curated ZIPs. Never import or execute module code."""
from datetime import datetime, timezone
import hashlib
import ipaddress
import json
from pathlib import Path
import re
import shutil
import stat
import struct
import tempfile
from urllib.parse import urljoin, urlsplit
import zipfile

MAX_ARCHIVE = 64 * 1024 * 1024
MAX_DESCRIPTOR = 256 * 1024
MAX_CONFIG = 1024 * 1024
MAX_CATALOG = 2 * 1024 * 1024
MANIFEST_FIELDS = {"id", "name", "description", "version", "versionCode", "apiVersion",
                   "entrypoint", "targetPackages"}
LISTING_FIELDS = {"archive", "summary", "type", "tags", "authorName", "authorUrl", "sourceUrl",
                  "updatedAt", "compatibility", "iconUrl", "screenshots"}


class ValidationError(ValueError):
    pass


class CategoryValidationError(ValidationError):
    pass


def require(condition, message):
    if not condition:
        raise ValidationError(message)


def _pairs(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, f"Duplicate JSON key: {key}")
        result[key] = value
    return result


def decode_json(data):
    require(len(data) <= MAX_DESCRIPTOR, "JSON exceeds 256 KiB")
    try:
        return json.loads(data.decode("utf-8"), object_pairs_hook=_pairs,
                          parse_constant=lambda value: invalid(f"Invalid JSON constant: {value}"))
    except (UnicodeError, json.JSONDecodeError, RecursionError) as error:
        raise ValidationError(f"Invalid UTF-8 JSON: {error}") from error


def invalid(message):
    raise ValidationError(message)


def text(value, field, limit=16384, empty=False):
    require(isinstance(value, str) and (empty or bool(value.strip())) and len(value) <= limit,
            f"Invalid {field}: expected {'a' if empty else 'a non-empty'} string (max {limit})")
    require(not any(0xD800 <= ord(char) <= 0xDFFF for char in value), f"Invalid Unicode in {field}")
    return value


def module_id(value):
    text(value, "id", 128)
    require(re.fullmatch(r"[a-z][a-z0-9._]*", value) and not value.endswith(".") and ".." not in value,
            f"Invalid module id: {value}")
    return value


def https_url(value):
    text(value, "URL", 2048)
    try:
        url = urlsplit(value)
        host = (url.hostname or "").lower()
        require(url.scheme == "https" and bool(host) and url.username is None and url.password is None
                and "#" not in value and not any(char.isspace() or ord(char) < 32 for char in value)
                and "\\" not in value, f"Expected a public HTTPS URL: {value}")
        require(url.port in (None, 443), f"Only the default HTTPS port is supported: {value}")
        require(host != "localhost" and not host.endswith((".localhost", ".local")) and "." in host,
                f"Expected a public host: {host}")
        require(all(re.fullmatch(r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?", label)
                    for label in host.split(".")), "Expected a valid ASCII DNS host")
        try:
            address = ipaddress.ip_address(host)
        except ValueError:
            address = None
        require(address is None or address.is_global, f"Expected a public IP address: {host}")
    except ValueError as error:
        raise ValidationError(f"Invalid URL: {value}") from error
    return value


def string_list(value, field, count=32):
    require(isinstance(value, list) and len(value) <= count, f"Invalid {field} list")
    for item in value:
        text(item, field, 512)
    require(len(value) == len(set(value)), f"Duplicate {field}")
    return value


def module_categories():
    path = Path(__file__).resolve().parents[1] / "site/module-categories.json"
    data = decode_json(path.read_bytes())
    require(isinstance(data, dict) and set(data) == {"schemaVersion", "categories"}
            and type(data["schemaVersion"]) is int and data["schemaVersion"] == 1
            and isinstance(data["categories"], list) and 0 < len(data["categories"]) <= 32,
            "Invalid module category registry")
    names = set()
    for category in data["categories"]:
        require(isinstance(category, dict) and set(category) == {"id", "label", "description", "aliases"},
                "Invalid module category fields")
        require(isinstance(category["id"], str) and re.fullmatch(r"[a-z][a-z-]*", category["id"]),
                "Invalid module category ID")
        text(category["label"], "category label", 100)
        text(category["description"], "category description", 512)
        string_list(category["aliases"], "category aliases", 16)
        for name in (category["id"], category["label"], *category["aliases"]):
            key = " ".join(name.split()).casefold()
            # An ID may also be the English alias of the same category.
            require(key not in names, "Duplicate module category or alias")
        names.update(" ".join(name.split()).casefold()
                     for name in (category["id"], category["label"], *category["aliases"]))
    return data["categories"]


def module_category(value):
    categories = module_categories()
    key = " ".join(value.split()).casefold() if isinstance(value, str) else ""
    for category in categories:
        if key in {" ".join(name.split()).casefold()
                   for name in (category["id"], category["label"], *category["aliases"])}:
            return category
    allowed = ", ".join(category["label"] for category in categories)
    raise CategoryValidationError(f"Неизвестная категория: {str(value)[:100]}. Допустимые категории: {allowed}. "
                                  "Выберите существующую категорию в заявке и укажите её в поле type в module.json.")


def confined_file(directory, relative):
    text(relative, "relative path", 512)
    path = Path(relative)
    require(not path.is_absolute() and ".." not in path.parts and "\\" not in relative,
            f"Invalid relative file path: {relative}")
    directory = directory.resolve()
    current = directory
    for part in path.parts:
        current /= part
        require(not current.is_symlink(), f"Symlinks are not allowed: {current}")
    require(current.resolve().is_relative_to(directory) and current.is_file(),
            f"Missing file or path outside directory: {relative}")
    return current


def validate_manifest(manifest):
    require(isinstance(manifest, dict) and set(manifest) == MANIFEST_FIELDS,
            "module.json must contain exactly the eight supported manifest fields")
    module_id(manifest["id"])
    text(manifest["name"], "name", 512)
    text(manifest["description"], "description", empty=True)
    text(manifest["version"], "version", 128)
    require(type(manifest["versionCode"]) is int and 0 <= manifest["versionCode"] <= 2**63 - 1,
            "versionCode must be a non-negative signed 64-bit integer")
    require(type(manifest["apiVersion"]) is int and manifest["apiVersion"] == 1,
            "Only apiVersion 1 is supported")
    entrypoint = text(manifest["entrypoint"], "entrypoint", 512)
    require(re.fullmatch(r"[A-Za-z_$][A-Za-z0-9_$]*(\.[A-Za-z_$][A-Za-z0-9_$]*)*", entrypoint),
            "Invalid Java entrypoint name")
    packages = string_list(manifest["targetPackages"], "targetPackages", 128)
    require(bool(packages), "targetPackages must not be empty")
    return manifest


def inspect_archive(path):
    require(not path.is_symlink() and path.is_file(), f"Not a regular archive: {path}")
    require(0 < path.stat().st_size <= MAX_ARCHIVE, "Archive must be at most 64 MiB")
    try:
        with zipfile.ZipFile(path) as archive:
            entries = archive.infolist()
            names = [entry.filename for entry in entries]
            require(len(names) == len(set(names)), "Duplicate ZIP entry")
            require(set(names) in ({"module.json", "classes.dex"},
                                   {"module.json", "classes.dex", "default-config.txt"}),
                    "ZIP must contain only module.json, classes.dex and optional default-config.txt at root")
            limits = {"module.json": MAX_DESCRIPTOR, "classes.dex": MAX_ARCHIVE,
                      "default-config.txt": MAX_CONFIG}
            for entry in entries:
                require(entry.orig_filename == entry.filename, "NUL in ZIP entry name")
                require(entry.extract_version <= 20, "ZIP64/newer ZIP formats are not supported")
                require(not entry.flag_bits & 1 and not stat.S_ISLNK(entry.external_attr >> 16),
                        "Encrypted entries and symlinks are not supported")
                require(entry.compress_type in (zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED),
                        "Only stored/deflated ZIP entries are supported")
                require(entry.file_size <= limits[entry.filename], f"Oversized {entry.filename}")
            manifest = validate_manifest(decode_json(archive.read("module.json")))
            with archive.open("classes.dex") as dex:
                header = dex.read(112)
                require(len(header) == 112, "DEX must include its 112-byte header")
                require(header[:8] in [b"dex\n" + version + b"\0"
                                      for version in (b"035", b"037", b"038", b"039", b"040")],
                        "Invalid DEX magic/version")
                uint = lambda offset: struct.unpack_from("<I", header, offset)[0]
                require(uint(36) == 112 and uint(40) == 0x12345678, "Invalid DEX header size/endian tag")
                total = len(header)
                while chunk := dex.read(1024 * 1024):
                    total += len(chunk)
                    require(total <= MAX_ARCHIVE, "DEX exceeds 64 MiB")
                require(total == archive.getinfo("classes.dex").file_size, "DEX ZIP size mismatch")
                require(0 < uint(32) <= total, "Invalid DEX declared file size")
                require(uint(52) == 0 or 112 <= uint(52) < total, "Invalid DEX map offset")
            if "default-config.txt" in names:
                archive.read("default-config.txt").decode("utf-8")
    except (zipfile.BadZipFile, UnicodeError, RuntimeError, NotImplementedError) as error:
        raise ValidationError(f"Invalid module ZIP: {error}") from error
    with path.open("rb") as stream:
        digest = hashlib.file_digest(stream, "sha256").hexdigest()
    return manifest, digest


def config_for(root):
    config = decode_json((root / "repository.json").read_bytes())
    require(isinstance(config, dict) and set(config) == {"schemaVersion", "name", "baseUrl", "sourceUrl"},
            "Invalid repository.json fields")
    require(type(config["schemaVersion"]) is int and config["schemaVersion"] == 1, "Unsupported repository schema")
    text(config["name"], "repository name", 512)
    base = https_url(config["baseUrl"])
    require(base.endswith("/") and not urlsplit(base).query, "baseUrl must end in / and have no query")
    https_url(config["sourceUrl"])
    return config


def validate_listing(listing):
    require(isinstance(listing, dict) and not set(listing) - LISTING_FIELDS, "Unknown listing fields")
    require({"archive", "summary", "type", "tags", "authorName", "sourceUrl", "updatedAt"} <= set(listing),
            "Missing listing fields")
    text(listing["archive"], "archive", 512)
    for field in ("summary", "type", "authorName", "updatedAt"):
        text(listing[field], field, 1000)
    module_category(listing["type"])
    try:
        timestamp = datetime.fromisoformat(listing["updatedAt"].replace("Z", "+00:00"))
        require(timestamp.tzinfo is not None, "updatedAt must include a timezone")
    except ValueError as error:
        raise ValidationError("updatedAt must be an ISO-8601 timestamp") from error
    string_list(listing["tags"], "tags", 16)
    for field in ("sourceUrl", "authorUrl", "iconUrl"):
        if field in listing:
            https_url(listing[field])
    if "screenshots" in listing:
        for url in string_list(listing["screenshots"], "screenshots", 8):
            https_url(url)
    compatibility = listing.get("compatibility", {})
    require(isinstance(compatibility, dict) and not set(compatibility) - {"android", "versions"},
            "Unsupported compatibility fields")
    for field, values in compatibility.items():
        string_list(values, f"compatibility.{field}", 64)
    return listing


def load_listing(path):
    return validate_listing(decode_json(path.read_bytes()))


def json_bytes(value):
    return (json.dumps(value, ensure_ascii=False, indent=2, allow_nan=False) + "\n").encode("utf-8")


def collect(root):
    config = config_for(root)
    entries, modules, artifacts = [], [], []
    require(not (root / "modules").is_symlink(), "modules must not be a symlink")
    if (root / "modules").exists():
        for folder in (root / "modules").iterdir():
            if folder.name == ".gitkeep" and folder.is_file() and not folder.is_symlink():
                continue
            require(not folder.is_symlink() and folder.is_dir() and (folder / "listing.json").is_file(),
                    f"Every module folder needs listing.json: {folder}")
    paths = sorted((root / "modules").glob("*/listing.json"))
    require(len(paths) <= 500, "At most 500 modules are supported")
    ids = set()
    for path in paths:
        require(not path.parent.is_symlink() and not path.is_symlink(), "Listing symlinks are not allowed")
        listing = load_listing(path)
        archive = confined_file(path.parent, listing["archive"])
        manifest, digest = inspect_archive(archive)
        mid = manifest["id"]
        require(path.parent.name == mid and mid not in ids, f"Mismatched/duplicate listing ID: {mid}")
        ids.add(mid)
        require(listing["archive"] == f"{manifest['versionCode']}/module.zip",
                "archive must be <versionCode>/module.zip")
        download_path = f"downloads/{mid}/{manifest['versionCode']}/{digest}.zip"
        descriptor_path = f"descriptors/{mid}.json"
        descriptor = {**manifest, "downloadUrl": urljoin(config["baseUrl"], download_path),
                      "archiveSha256": digest}
        https_url(descriptor["downloadUrl"])
        for field in ("authorName", "authorUrl", "sourceUrl", "iconUrl", "screenshots"):
            if field in listing:
                descriptor[field] = listing[field]
        require(len(json_bytes(descriptor)) <= MAX_DESCRIPTOR, "Generated descriptor is too large")
        manifest_url = urljoin(config["baseUrl"], descriptor_path)
        https_url(manifest_url)
        entries.append({key: manifest[key] for key in ("id", "name", "description")}
                       | {"manifestUrl": manifest_url})
        modules.append({**descriptor, "manifestUrl": manifest_url, "summary": listing["summary"],
                        "type": module_category(listing["type"])["label"], "tags": listing["tags"],
                        "author": {"name": listing["authorName"], **({"url": listing["authorUrl"]}
                                   if "authorUrl" in listing else {})},
                        "repository": listing["sourceUrl"], "updatedAt": listing["updatedAt"],
                        "compatibility": listing.get("compatibility", {}), "status": "listed"})
        artifacts.append((descriptor_path, descriptor, download_path, archive, digest))
        # Keep historical content-addressed URLs alive across updates.
        for version_dir in sorted(path.parent.iterdir()):
            if not version_dir.is_dir():
                continue
            require(not version_dir.is_symlink() and re.fullmatch(r"0|[1-9][0-9]*", version_dir.name),
                    f"Invalid version folder: {version_dir}")
            if version_dir.name == str(manifest["versionCode"]):
                continue
            previous_archive = confined_file(path.parent, f"{version_dir.name}/module.zip")
            previous, previous_digest = inspect_archive(previous_archive)
            require(previous["id"] == mid and str(previous["versionCode"]) == version_dir.name
                    and previous["versionCode"] < manifest["versionCode"], "Invalid historical package")
            artifacts.append((None, None,
                              f"downloads/{mid}/{previous['versionCode']}/{previous_digest}.zip",
                              previous_archive, previous_digest))
    generated = datetime.now(timezone.utc).isoformat().replace("+00:00", "Z")
    index = {"schemaVersion": 1, "name": config["name"], "updatedAt": generated, "modules": entries}
    web = {"schemaVersion": 1, "name": config["name"], "generatedAt": generated,
           "catalogUrl": urljoin(config["baseUrl"], "catalog.json"),
           "repositoryUrl": config["sourceUrl"], "websiteUrl": config["baseUrl"],
           "categories": module_categories(), "modules": modules}
    require(len(json_bytes(index)) <= MAX_CATALOG and len(json_bytes(web)) <= MAX_CATALOG,
            "Generated catalog exceeds 2 MiB")
    return index, web, artifacts


def build(root):
    root = root.resolve()
    index, web, artifacts = collect(root)  # Validate everything before touching a previous build.
    output = root / "dist"
    require(not output.is_symlink(), "dist must not be a symlink")
    for path in (root / "site", *(root / "site").rglob("*")):
        require(not path.is_symlink(), "Static site symlinks are not allowed")
    with tempfile.TemporaryDirectory(prefix=".site-build-", dir=root) as temporary:
        staging = Path(temporary) / "site"
        shutil.copytree(root / "site", staging)
        for path in (staging, *staging.rglob("*")):
            require(not path.is_symlink(), "Static site symlinks are not allowed")
        def write(relative, value):
            target = staging / relative
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(json_bytes(value))
        write("catalog.json", index)
        write("data/catalog.json", web)
        for descriptor_path, descriptor, download_path, archive, digest in artifacts:
            if descriptor_path:
                write(descriptor_path, descriptor)
            target = staging / download_path
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(archive, target)
            with target.open("rb") as stream:
                require(hashlib.file_digest(stream, "sha256").hexdigest() == digest,
                        "Archive changed while building; run the build again")
        # dist is generated and ignored by Git; source files and module ZIPs are never removed.
        if output.exists():
            shutil.rmtree(output)
        staging.rename(output)
    return index
