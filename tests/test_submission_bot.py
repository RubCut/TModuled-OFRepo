from pathlib import Path
import sys
import unittest
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
import submission_bot as bot
from repository import CategoryValidationError, ValidationError


class SubmissionBotTest(unittest.TestCase):
    def setUp(self):
        self.issue = {"number": 42, "url": f"https://github.com/{bot.REPOSITORY}/issues/42",
                      "title": "Module", "body": "Form data", "state": "OPEN", "author": {"login": "author"},
                      "labels": [{"name": "module-submission"}], "updatedAt": "2026-11-30T00:00:00Z"}
        self.module = {"id": "dev.author.module", "version": "1.0.0", "versionCode": 1,
                       "sha256": "a" * 64, "issue": 42,
                       "descriptorUrl": "https://raw.githubusercontent.com/author/module/main/module.json",
                       "sourceUrl": "https://github.com/author/module", "license": "AGPL-3.0",
                       "testingAndLimitations": "JVM only; no device tests", "category": "Загрузки"}
        self.report = {"issue": 42, "snapshot": bot.snapshot(self.issue), "status": "ready", "module": self.module}
        self.pr = {"number": 9, "html_url": "https://github.com/RubCut/TModuled-OFRepo/pull/9",
                   "user": {"login": "github-actions[bot]"},
                   "head": {"ref": "submission/issue-42-100-1", "repo": {"full_name": bot.REPOSITORY}},
                   "body": f"{bot.MARKER}\n<!-- issue-snapshot:{self.report['snapshot']} -->"}

    def test_comment_updates_do_not_invalidate_issue_but_edits_do(self):
        self.assertEqual(bot.snapshot(self.issue), bot.snapshot({**self.issue, "updatedAt": "tomorrow"}))
        for field, value in (("body", "changed"), ("state", "CLOSED"), ("author", {"login": "other"}), ("labels", [])):
            with self.subTest(field=field):
                self.assertNotEqual(bot.snapshot(self.issue), bot.snapshot({**self.issue, field: value}))

    def test_prepare_imports_data_and_returns_validation_error_without_failing_workflow(self):
        with patch.object(bot, "import_submission", return_value=self.module) as importer:
            self.assertEqual("ready", bot.prepare(ROOT, self.issue)["status"])
            importer.assert_called_once_with(ROOT, self.issue)
        with patch.object(bot, "import_submission", side_effect=ValidationError("Wrong ZIP hash")):
            result = bot.prepare(ROOT, self.issue)
            self.assertEqual("invalid", result["status"])
            self.assertEqual("Wrong ZIP hash", result["error"])

    def test_category_rejection_closes_previous_pr_and_explains_retry_without_creating_a_branch(self):
        with patch.object(bot, "import_submission", side_effect=CategoryValidationError("Неизвестная категория")):
            report = bot.prepare(ROOT, self.issue)
        self.assertEqual("invalid", report["status"])
        self.assertEqual("category", report["reason"])
        with patch.object(bot, "read_issue", return_value=self.issue), patch.object(bot, "pages", return_value=[self.pr]), \
             patch.object(bot, "api") as api, patch.object(bot, "run") as run, patch.object(bot, "update_comment") as comment:
            bot.publish(ROOT, report, False)
            api.assert_called_once_with("pulls/9", "PATCH", {"state": "closed"})
            run.assert_not_called()
            self.assertIn("Заявка отклонена", comment.call_args.args[1])
            self.assertIn("Неизвестная категория", comment.call_args.args[1])
            self.assertIn("сохраните issue", comment.call_args.args[1])

    def test_withdrawn_issues_are_not_downloaded(self):
        with patch.object(bot, "import_submission") as importer:
            for change in ({"state": "CLOSED"}, {"labels": []}):
                self.assertEqual("withdrawn", bot.prepare(ROOT, {**self.issue, **change})["status"])
            importer.assert_not_called()

    def test_duplicate_event_reuses_same_pr_and_never_pushes_again(self):
        with patch.object(bot, "read_issue", return_value=self.issue), patch.object(bot, "pages", return_value=[self.pr]), \
             patch.object(bot, "api") as api, patch.object(bot, "run") as run, patch.object(bot, "update_comment") as comment:
            bot.publish(ROOT, self.report, True)
            api.assert_not_called()
            run.assert_not_called()
            self.assertIn(self.pr["html_url"], comment.call_args.args[1])

    def test_ready_submission_creates_branch_and_review_pr_without_merge(self):
        with patch.dict("os.environ", {"GITHUB_RUN_ID": "101", "GITHUB_RUN_ATTEMPT": "2"}), \
             patch.object(bot, "read_issue", return_value=self.issue), patch.object(bot, "pages", return_value=[]), \
             patch.object(bot, "api", return_value=self.pr) as api, patch.object(bot, "run") as run, \
             patch.object(bot, "update_comment") as comment:
            bot.publish(ROOT, self.report, True)
            api.assert_called_once()
            endpoint, method, payload = api.call_args.args
            self.assertEqual(("pulls", "POST"), (endpoint, method))
            self.assertEqual("submission/issue-42-101-2", payload["head"])
            self.assertEqual("main", payload["base"])
            self.assertIn("Closes #42", payload["body"])
            self.assertIn("Maintainer review", payload["body"])
            self.assertIn(self.module["sha256"], payload["body"])
            self.assertIn("Category: Загрузки", payload["body"])
            self.assertTrue(any(call.args[:3] == ("git", "add", "--") for call in run.call_args_list))
            self.assertFalse(any("--force" in call.args or "merge" in call.args for call in run.call_args_list))
            self.assertIn("сопровождающий", comment.call_args.args[1])

    def test_issue_edit_during_validation_discards_stale_pr_and_does_not_post_old_result(self):
        with patch.object(bot, "read_issue", return_value={**self.issue, "body": "Edited"}), \
             patch.object(bot, "pages", return_value=[self.pr]), patch.object(bot, "api") as api, \
             patch.object(bot, "run") as run, patch.object(bot, "update_comment") as comment:
            bot.publish(ROOT, self.report, True)
            api.assert_called_once_with("pulls/9", "PATCH", {"state": "closed"})
            run.assert_not_called()
            comment.assert_not_called()

    def test_invalid_submission_closes_old_pr_and_reports_inert_error(self):
        report = {**self.report, "status": "invalid", "error": "Bad <url> @everyone `command`"}
        with patch.object(bot, "read_issue", return_value=self.issue), patch.object(bot, "pages", return_value=[self.pr]), \
             patch.object(bot, "api") as api, patch.object(bot, "run") as run, patch.object(bot, "update_comment") as comment:
            bot.publish(ROOT, report, False)
            api.assert_called_once_with("pulls/9", "PATCH", {"state": "closed"})
            run.assert_not_called()
            text = comment.call_args.args[1]
            self.assertNotIn("@everyone", text)
            self.assertNotIn("<url>", text)
            self.assertNotIn("`command`", text)
            self.assertIn("Исправьте", text)

    def test_changed_submission_closes_old_pr_and_creates_one_for_new_revision(self):
        old = {**self.pr, "body": bot.MARKER + "\n<!-- issue-snapshot:old -->"}
        with patch.dict("os.environ", {"GITHUB_RUN_ID": "102", "GITHUB_RUN_ATTEMPT": "1"}), \
             patch.object(bot, "read_issue", return_value=self.issue), patch.object(bot, "pages", return_value=[old]), \
             patch.object(bot, "api", return_value=self.pr) as api, patch.object(bot, "run"), patch.object(bot, "update_comment"):
            bot.publish(ROOT, self.report, True)
            self.assertEqual(2, api.call_count)
            self.assertEqual(("pulls/9", "PATCH", {"state": "closed"}), api.call_args_list[0].args)
            self.assertEqual(("pulls", "POST"), api.call_args_list[1].args[:2])

    def test_closed_issue_closes_open_bot_pr_without_importing_or_creating_another(self):
        closed = {**self.issue, "state": "CLOSED"}
        report = {"issue": 42, "status": "withdrawn", "snapshot": bot.snapshot(closed)}
        with patch.object(bot, "read_issue", return_value=closed), patch.object(bot, "pages", return_value=[self.pr]), \
             patch.object(bot, "api") as api, patch.object(bot, "run") as run, patch.object(bot, "update_comment") as comment:
            bot.publish(ROOT, report, False)
            api.assert_called_once_with("pulls/9", "PATCH", {"state": "closed"})
            run.assert_not_called()
            self.assertIn("снята с публикации", comment.call_args.args[1])

    def test_failed_site_checks_never_create_pr(self):
        with patch.object(bot, "read_issue", return_value=self.issue), patch.object(bot, "pages", return_value=[]), \
             patch.object(bot, "api") as api, patch.object(bot, "run") as run, patch.object(bot, "update_comment") as comment:
            bot.publish(ROOT, self.report, False)
            api.assert_not_called()
            run.assert_not_called()
            self.assertIn("GitHub Actions", comment.call_args.args[1])

    def test_foreign_and_human_prs_are_never_managed(self):
        self.assertTrue(bot.owned_pull(self.pr, 42))
        for mutation in ({"user": {"login": "human"}}, {"body": "Not owned"},
                         {"head": {"ref": "submission/issue-43-100-1", "repo": {"full_name": bot.REPOSITORY}}},
                         {"head": {"ref": "submission/issue-42-100-1", "repo": None}}):
            with self.subTest(mutation=mutation):
                self.assertFalse(bot.owned_pull({**self.pr, **mutation}, 42))

    def test_status_comment_is_edited_instead_of_duplicated(self):
        old = {"id": 10, "user": {"login": "github-actions[bot]"}, "body": bot.MARKER + "\nOld status"}
        with patch.object(bot, "pages", return_value=[old]), patch.object(bot, "api") as api:
            bot.update_comment(42, "New status")
            api.assert_called_once_with("issues/comments/10", "PATCH", {"body": bot.MARKER + "\nNew status"})
        with patch.object(bot, "pages", return_value=[old]), patch.object(bot, "api") as api:
            bot.update_comment(42, "Old status")
            api.assert_not_called()


if __name__ == "__main__":
    unittest.main()
