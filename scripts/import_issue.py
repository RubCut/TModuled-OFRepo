#!/usr/bin/env python3
"""Turn an issue into repository data for PR review; never execute submitted code.

The workflow fetches issue JSON from this repository with gh. This script gets no
GitHub credentials. Archive requests are limited to public GitHub release/assets
hosts, including each redirect, with byte/timeout/redirect limits and a declared
SHA-256. Source URLs and free text are metadata, never commands or build inputs.
"""
import argparse
from datetime import datetime, timezone
from pathlib import Path
import re
import sys
import tempfile
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener
from import_module import import_module
from repository import (MAX_ARCHIVE, ValidationError, decode_json, https_url,
                        inspect_archive, json_bytes, module_id, require, text)

REPOSITORY = "RubCut/TModuled-OFRepo"
FIELDS = {"Module ID", "Summary", "Category", "Author", "Source URL", "ZIP URL",
          "SHA-256", "License", "Testing and limitations", "Tags", "Confirmations"}
ASSET_HOSTS = {"github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com",
               "github-releases.githubusercontent.com"}


def archive_url(url, initial=False):
    https_url(url)
    parts = urlsplit(url)
    require(parts.hostname in ASSET_HOSTS, "Only public GitHub release/attachment hosts are accepted")
    if initial:
        require(parts.hostname == "github.com" and not parts.query and
                re.fullmatch(r"/(?:[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+/releases/download/[^/]+/[^/]+|user-attachments/files/[0-9]+/[^/]+)\.zip", parts.path),
                "ZIP URL must be a direct GitHub Release or issue attachment .zip URL")
    return url


class AssetRedirects(HTTPRedirectHandler):
    max_redirections = 5
    max_repeats = 2

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        archive_url(newurl)
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def download_archive(url, target):
    archive_url(url, initial=True)
    request = Request(url, headers={"User-Agent": "TModuled-reviewed-submission", "Accept": "application/octet-stream"})
    with build_opener(AssetRedirects()).open(request, timeout=30) as response:
        archive_url(response.url)
        size = 0
        with target.open("wb") as output:
            while chunk := response.read(64 * 1024):
                size += len(chunk)
                require(size <= MAX_ARCHIVE, "Downloaded ZIP exceeds 64 MiB")
                output.write(chunk)
        require(size > 0, "Downloaded ZIP is empty")


def normalize_sha256(value):
    text(value, "SHA-256", 100)
    digest = re.sub(r"^sha256:\s*", "", value.strip(), flags=re.IGNORECASE)
    require(re.fullmatch(r"[a-fA-F0-9]{64}", digest), "SHA-256 must contain 64 hexadecimal characters (optional sha256: prefix)")
    return digest.lower()


def parse_submission(issue, expected_sha256=None):
    require(isinstance(issue, dict), "Expected issue JSON")
    number = issue.get("number")
    require(type(number) is int and number > 0, "Invalid issue number")
    require(issue.get("url") == f"https://github.com/{REPOSITORY}/issues/{number}", "Issue must belong to this repository")
    require(issue.get("state") == "OPEN", "Submission issue must be open")
    require("module-submission" in {label["name"] for label in issue.get("labels", [])}, "Not a module submission issue")
    body = text(issue.get("body"), "issue body", 60000).replace("\r\n", "\n")
    sections = re.split(r"^### ([^\n]+)\n", body, flags=re.MULTILINE)
    require(not sections[0].strip() and len(sections) % 2 == 1, "Use the module issue form")
    fields = {}
    for index in range(1, len(sections), 2):
        label, value = sections[index].strip(), sections[index + 1].strip()
        require(label in FIELDS and label not in fields, "Unknown or duplicate issue form field")
        fields[label] = "" if value == "_No response_" else value
    require(set(fields) >= FIELDS - {"Tags"}, "Incomplete issue form")
    for label in FIELDS - {"Tags"}:
        text(fields[label], label)
    module_id(fields["Module ID"])
    fields["SHA-256"] = normalize_sha256(fields["SHA-256"])
    if expected_sha256 is not None:
        require(fields["SHA-256"] == normalize_sha256(expected_sha256), "Issue hash changed since review")
    archive_url(fields["ZIP URL"], initial=True)
    https_url(fields["Source URL"])
    checks = fields["Confirmations"].splitlines()
    require(len(checks) == 3 and all(re.fullmatch(r"- \[[xX]\] .+", line) for line in checks), "All three confirmations must be checked")
    return fields


def import_submission(root, issue, expected_sha256=None, downloader=download_archive):
    fields = parse_submission(issue, expected_sha256)
    with tempfile.TemporaryDirectory(prefix=".repository-test-issue-", dir=root) as temporary:
        archive = Path(temporary) / "module.zip"
        downloader(fields["ZIP URL"], archive)
        manifest, digest = inspect_archive(archive)
        require(digest == fields["SHA-256"], "Downloaded ZIP differs from reviewed/declared SHA-256")
        require(manifest["id"] == fields["Module ID"],
                f"ZIP ID differs from issue: Module ID in issue = {fields['Module ID']}; module.json id = {manifest['id']}. "
                "Set Module ID to the exact module.json id or upload a matching ZIP.")
        require(manifest["targetPackages"] == ["com.zhiliaoapp.musically"], "Submissions must target TikTok only")
        listing = {
            "summary": fields["Summary"], "type": fields["Category"], "authorName": fields["Author"],
            "sourceUrl": fields["Source URL"],
            "tags": [value.strip() for value in fields.get("Tags", "").split(",") if value.strip()],
            "updatedAt": datetime.now(timezone.utc).isoformat().replace("+00:00", "Z")
        }
        mid, _ = import_module(root, archive, listing)
        provenance = root / "modules" / mid / str(manifest["versionCode"]) / "submission.json"
        provenance.write_bytes(json_bytes({
            "issue": issue["url"], "issueUpdatedAt": issue.get("updatedAt"),
            "submittedBy": issue.get("author", {}).get("login"), "archiveSha256": digest,
            "archiveUrl": fields["ZIP URL"], "sourceUrl": fields["Source URL"],
            "license": fields["License"], "testingAndLimitations": fields["Testing and limitations"],
            "note": "Imported as data from an issue; code was not executed. PR review is required before publication."
        }))
    return {"id": mid, "versionCode": manifest["versionCode"], "sha256": digest, "issue": issue["number"]}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--issue-json", type=Path, required=True)
    parser.add_argument("--expected-sha256", required=True)
    parser.add_argument("--report", type=Path, required=True)
    args = parser.parse_args()
    try:
        result = import_submission(Path(__file__).resolve().parents[1], decode_json(args.issue_json.read_bytes()), args.expected_sha256)
        args.report.write_bytes(json_bytes(result))
        print(f"Imported issue #{result['issue']}: {result['id']}, versionCode {result['versionCode']}, SHA-256 {result['sha256']}")
    except (ValidationError, OSError, ValueError) as error:
        print(f"Issue import failed: {error}", file=sys.stderr)
        sys.exit(1)
