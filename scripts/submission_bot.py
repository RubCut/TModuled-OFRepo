#!/usr/bin/env python3
"""Prepare module PRs and maintain one status comment. No submitted code is executed."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys

from import_issue import REPOSITORY, import_submission
from repository import CategoryValidationError, ValidationError, decode_json, json_bytes, require

MARKER = "<!-- tmoduled-submission-bot -->"
BOT_LOGINS = {"github-actions[bot]", "app/github-actions"}


def safe_metadata(value):
    return "".join(f"&#{ord(char)};" if char in "<>&`@" else char for char in str(value))


def snapshot(issue):
    # Comments change updatedAt too; they must not invalidate an otherwise identical issue.
    content = {key: issue.get(key) for key in ("number", "url", "title", "body", "state", "author")}
    content["labels"] = sorted(label["name"] for label in issue.get("labels", []))
    return hashlib.sha256(json.dumps(content, sort_keys=True, ensure_ascii=True).encode()).hexdigest()


def prepare(root, issue):
    number = issue.get("number")
    require(type(number) is int and number > 0, "Invalid issue number")
    require(issue.get("url") == f"https://github.com/{REPOSITORY}/issues/{number}", "Unexpected issue repository")
    result = {"issue": number, "snapshot": snapshot(issue)}
    if issue.get("state") != "OPEN" or not any(label["name"] == "module-submission" for label in issue.get("labels", [])):
        return {**result, "status": "withdrawn"}
    try:
        module = import_submission(root, issue)
        return {**result, "status": "ready", "module": module}
    except CategoryValidationError as error:
        return {**result, "status": "invalid", "reason": "category", "error": str(error)[:2000]}
    except (ValidationError, OSError, ValueError) as error:
        return {**result, "status": "invalid", "error": str(error)[:2000]}


def run(*args, input=None):
    return subprocess.run(args, input=input, text=True, check=True, capture_output=True).stdout.strip()


def api(endpoint, method="GET", payload=None):
    args = ["gh", "api", f"repos/{REPOSITORY}/{endpoint}", "--method", method]
    if payload is not None:
        args += ["--input", "-"]
    output = run(*args, input=json.dumps(payload) if payload is not None else None)
    return json.loads(output) if output else None


def pages(endpoint):
    # REST data is passed as JSON/argv, never interpolated into shell commands.
    output = run("gh", "api", f"repos/{REPOSITORY}/{endpoint}", "--paginate", "--slurp")
    return [item for page in json.loads(output) for item in page]


def read_issue(number):
    return json.loads(run("gh", "issue", "view", str(number), "--repo", REPOSITORY,
                          "--json", "number,title,body,url,author,updatedAt,labels,state"))


def owned_pull(pr, number):
    return (pr.get("user", {}).get("login") in BOT_LOGINS
            and (pr.get("head", {}).get("repo") or {}).get("full_name") == REPOSITORY
            and re.fullmatch(rf"submission/issue-{number}-[0-9]+-[0-9]+", pr.get("head", {}).get("ref", "")) is not None
            and MARKER in (pr.get("body") or ""))


def update_comment(number, body):
    body = f"{MARKER}\n{body}"
    comments = pages(f"issues/{number}/comments?per_page=100")
    previous = next((comment for comment in comments if comment["user"]["login"] in BOT_LOGINS
                     and (comment.get("body") or "").startswith(MARKER)), None)
    if previous:
        if previous["body"] != body:
            api(f"issues/comments/{previous['id']}", "PATCH", {"body": body})
    else:
        api(f"issues/{number}/comments", "POST", {"body": body})


def publish(root, report, checks_passed):
    number = report["issue"]
    require(type(number) is int and number > 0, "Invalid report issue")
    current = read_issue(number)
    pulls = [pr for pr in pages("pulls?state=open&per_page=100") if owned_pull(pr, number)]
    revision = f"<!-- issue-snapshot:{report['snapshot']} -->"
    if snapshot(current) != report["snapshot"]:
        # A queued edit will prepare the current revision. Do not publish this stale one.
        for pr in pulls:
            api(f"pulls/{pr['number']}", "PATCH", {"state": "closed"})
        print("Issue changed during validation; skipped stale result")
        return
    ready = report["status"] == "ready" and checks_passed
    matching = next((pr for pr in pulls if revision in (pr.get("body") or "")), None) if ready else None
    # Invalid/withdrawn/changed submissions must not leave an older PR open for merging.
    for pr in pulls:
        if not matching or pr["number"] != matching["number"]:
            api(f"pulls/{pr['number']}", "PATCH", {"state": "closed"})
    if report["status"] == "withdrawn":
        if pulls:
            update_comment(number, "Заявка закрыта или снята с публикации. Открытые PR бота закрыты.")
        return
    if not ready:
        error = report.get("error", "Проверки каталога или сайта завершились ошибкой. Подробности — в GitHub Actions.")
        # Quote arbitrary error text, including backticks/mentions/HTML, as inert Markdown text.
        safe_error = "".join(f"&#{ord(char)};" if char in "<>&`@" else char for char in error)
        quoted = "\n".join(f"> {line}" for line in safe_error.splitlines())
        title = "Заявка отклонена: категория не прошла проверку." if report.get("reason") == "category" else "Не удалось подготовить модуль:"
        update_comment(number, f"{title}\n\n{quoted}\n\nИсправьте описание issue и при необходимости type в module.json — затем сохраните issue, чтобы бот повторил проверку. Код модуля не запускался.")
        return
    if not matching:
        module = report["module"]
        branch = f"submission/issue-{number}-{os.environ['GITHUB_RUN_ID']}-{os.environ.get('GITHUB_RUN_ATTEMPT', '1')}"
        require(re.fullmatch(r"submission/issue-[0-9]+-[0-9]+-[0-9]+", branch), "Invalid bot branch")
        run("git", "switch", "-c", branch)
        run("git", "add", "--", "module-sources.json")
        run("git", "diff", "--cached", "--check")
        run("git", "-c", "user.name=github-actions[bot]", "-c", "user.email=41898282+github-actions[bot]@users.noreply.github.com",
            "commit", "-m", f"Prepare module submission #{number}")
        run("git", "-c", "credential.helper=", "-c", "credential.helper=!gh auth git-credential", "push", "origin", branch)
        body = (f"{MARKER}\n{revision}\nModule submission: #{number}\n\n"
                f"Module: `{safe_metadata(module['id'])}`, version `{safe_metadata(module['version'])}` "
                f"(versionCode `{module['versionCode']}`)\n\n"
                f"module.json: {safe_metadata(module['descriptorUrl'])}\n\n"
                f"Source: {safe_metadata(module['sourceUrl'])}\n\n"
                f"License: {safe_metadata(module['license'])}\n\n"
                f"Category: {safe_metadata(module['category'])}\n\n"
                f"Testing and limitations: {safe_metadata(module['testingAndLimitations'])}\n\n"
                f"Verified ZIP SHA-256: `{module['sha256']}`\n\n"
                 "The public module.json and declared archive hash, package format, TikTok target, tests and site build were checked. "
                 "The ZIP is not copied into this repository and module code was not executed. Maintainer review of source, license, authorship, "
                 "data access and limitations is required before merging. After approval, the descriptor is rechecked hourly and its newer versions are published automatically.\n\n"
                f"Closes #{number}\n")
        matching = api("pulls", "POST", {"title": f"Publish module from issue #{number}", "head": branch, "base": "main", "body": body})
    update_comment(number, f"Пакет проверен, создан PR: {matching['html_url']}\n\n"
                   f"SHA-256: `{report['module']['sha256']}`\n\n"
                    "Теперь сопровождающий проверяет исходники и одобряет ссылку на module.json. После слияния PR "
                    "источник появится в реестре; каталог будет автоматически проверять и публиковать его обновления каждый час. "
                    "Код модуля не запускался.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=("prepare", "publish"))
    parser.add_argument("--issue-json", type=Path)
    parser.add_argument("--report", type=Path, required=True)
    parser.add_argument("--checks-passed", action="store_true")
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[1]
    if args.mode == "prepare":
        report = prepare(root, decode_json(args.issue_json.read_bytes()))
        args.report.write_bytes(json_bytes(report))
        with open(os.environ["GITHUB_OUTPUT"], "a") as output:
            output.write(f"status={report['status']}\n")
    else:
        publish(root, decode_json(args.report.read_bytes()), args.checks_passed)


if __name__ == "__main__":
    try:
        main()
    except (ValidationError, OSError, ValueError, subprocess.CalledProcessError) as error:
        print(f"Submission bot failed: {error}", file=sys.stderr)
        sys.exit(1)
