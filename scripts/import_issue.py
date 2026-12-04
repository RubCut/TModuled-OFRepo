#!/usr/bin/env python3
"""Review a public module.json and register its URL; never execute module code."""
import argparse
from pathlib import Path
import re
import sys
from external_modules import (RAW_HOSTS, ASSET_HOSTS, fetch_bytes, inspect_source,
                              load_registry, validate_archive_url, validate_descriptor_url,
                              validate_external_descriptor)
from repository import (MAX_ARCHIVE, MAX_DESCRIPTOR, CategoryValidationError, ValidationError, decode_json,
                        json_bytes, module_category, require, text)

REPOSITORY = "RubCut/TModuled-OFRepo"
FIELDS = {"Module JSON URL", "Module category", "Confirmations"}


def descriptor_url(url):
    return validate_descriptor_url(url)


def parse_submission(issue):
    require(isinstance(issue, dict), "Expected issue JSON")
    number = issue.get("number")
    require(type(number) is int and number > 0, "Invalid issue number")
    require(issue.get("url") == f"https://github.com/{REPOSITORY}/issues/{number}",
            "Issue must belong to this repository")
    require(issue.get("state") == "OPEN", "Submission issue must be open")
    require("module-submission" in {label["name"] for label in issue.get("labels", [])},
            "Not a module submission issue")
    body = text(issue.get("body"), "issue body", 60000).replace("\r\n", "\n")
    sections = re.split(r"^### ([^\n]+)\n", body, flags=re.MULTILINE)
    require(not sections[0].strip() and len(sections) % 2 == 1, "Use the module issue form")
    fields = {}
    for index in range(1, len(sections), 2):
        label, value = sections[index].strip(), sections[index + 1].strip()
        require(label in FIELDS and label not in fields, "Unknown or duplicate issue form field")
        fields[label] = "" if value == "_No response_" else value
    if "Module category" not in fields:
        raise CategoryValidationError("В заявке не выбрана категория. Добавьте поле Module category из актуальной формы заявки.")
    require(set(fields) == FIELDS, "Incomplete issue form")
    module_category(fields["Module category"])
    for label in FIELDS - {"Confirmations"}:
        text(fields[label], label)
    descriptor_url(fields["Module JSON URL"])
    checks = fields["Confirmations"].splitlines()
    require(len(checks) == 3 and all(re.fullmatch(r"- \[[xX]\] .+", line) for line in checks),
            "All three confirmations must be checked")
    return fields


def import_submission(root, issue, *, descriptor_fetcher=None,
                      archive_fetcher=None):
    fields = parse_submission(issue)
    descriptor_fetcher = descriptor_fetcher or (lambda url: fetch_bytes(url, MAX_DESCRIPTOR, RAW_HOSTS))
    archive_fetcher = archive_fetcher or (lambda url: fetch_bytes(url, MAX_ARCHIVE, ASSET_HOSTS))
    descriptor_bytes = descriptor_fetcher(fields["Module JSON URL"])
    descriptor = decode_json(descriptor_bytes)
    validate_external_descriptor(descriptor)
    selected_category = module_category(fields["Module category"])
    descriptor_category = module_category(descriptor["type"])
    if selected_category["id"] != descriptor_category["id"]:
        raise CategoryValidationError(f"Категория заявки «{selected_category['label']}» не совпадает с type в module.json "
                                      f"(«{descriptor_category['label']}»). Выберите одинаковую подходящую категорию "
                                      "в заявке и descriptor; описание категорий есть в инструкции для авторов.")
    archive_url = descriptor.get("downloadUrl") if isinstance(descriptor, dict) else None
    require(isinstance(archive_url, str), "module.json must include downloadUrl")
    validate_archive_url(archive_url, initial=True)
    archive_bytes = archive_fetcher(archive_url)
    checked = inspect_source({"id": descriptor.get("id"), "descriptorUrl": fields["Module JSON URL"]},
                             descriptor_bytes, archive_bytes)
    registry = load_registry(root)
    mid = checked["manifest"]["id"]
    require(not any(source["id"] == mid or source["descriptorUrl"] == fields["Module JSON URL"]
                    for source in registry), "Module ID or module.json URL is already registered")
    source = {
        "id": mid,
        "descriptorUrl": fields["Module JSON URL"],
        "issue": issue["url"],
        "submittedBy": issue.get("author", {}).get("login", "unknown"),
    }
    source["submittedBy"] = text(source["submittedBy"], "submittedBy", 256)
    sources_path = root / "module-sources.json"
    sources_path.write_bytes(json_bytes({"schemaVersion": 1,
                                        "modules": sorted([*registry, source], key=lambda item: item["id"])}))
    return {"id": mid, "versionCode": checked["manifest"]["versionCode"],
            "sha256": checked["sha256"], "issue": issue["number"],
            "version": checked["manifest"]["version"],
            "descriptorUrl": fields["Module JSON URL"],
            "sourceUrl": descriptor["sourceUrl"],
            "license": descriptor["license"],
            "category": descriptor_category["label"],
            "testingAndLimitations": descriptor["testingAndLimitations"]}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--issue-json", type=Path, required=True)
    parser.add_argument("--report", type=Path, required=True)
    args = parser.parse_args()
    try:
        result = import_submission(Path(__file__).resolve().parents[1],
                                   decode_json(args.issue_json.read_bytes()))
        args.report.write_bytes(json_bytes(result))
        print(f"Registered descriptor for issue #{result['issue']}: {result['id']}, "
              f"versionCode {result['versionCode']}, SHA-256 {result['sha256']}")
    except (ValidationError, OSError, ValueError) as error:
        print(f"Issue import failed: {error}", file=sys.stderr)
        sys.exit(1)
