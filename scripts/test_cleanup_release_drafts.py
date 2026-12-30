import unittest
from cleanup_release_drafts import failed_drafts, matching_draft


class DraftCleanupTest(unittest.TestCase):
    def test_only_failed_desktop_drafts(self):
        releases = [{"tag_name": f"v1.0.1-build.{n}", "draft": d} for n, d in
                    [(12, True), (13, False), (14, True), (15, True), (16, True)]]
        releases.append({"tag_name": "another-draft", "draft": True})
        runs = [{"run_number": n, "status": s, "conclusion": c} for n, s, c in
                [(12, "completed", "failure"), (13, "completed", "failure"),
                 (14, "completed", "success"), (15, "in_progress", None),
                 (16, "completed", "cancelled")]]
        self.assertEqual([releases[0], releases[4]], failed_drafts(releases, runs))

    def test_current_run_cannot_remove_published_or_other_tag(self):
        releases = [{"tag_name": "v1.0.1-build.15", "draft": False},
                    {"tag_name": "v1.0.1-build.16", "draft": True}]
        self.assertEqual([], matching_draft(releases, "v1.0.1-build.15", 15))
        self.assertEqual([releases[1]], matching_draft(releases, "v1.0.1-build.16", 16))
        with self.assertRaises(ValueError):
            matching_draft(releases, "v1.0.1-build.16", 15)


if __name__ == "__main__":
    unittest.main()
