"""Remove only unpublished Frame Editor desktop releases from failed workflow runs."""
import argparse
import json
import re
import subprocess

TAG = re.compile(r"v\d+\.\d+\.\d+-build\.(\d+)")
FAILED = {"failure", "cancelled", "timed_out", "action_required", "startup_failure", "stale"}


def failed_drafts(releases, runs):
    failed = {run["run_number"] for run in runs
              if run.get("status") == "completed" and run.get("conclusion") in FAILED}
    return [r for r in releases if r.get("draft") is True
            and (tag := TAG.fullmatch(r.get("tag_name", ""))) and int(tag[1]) in failed]


def matching_draft(releases, tag, number):
    match = TAG.fullmatch(tag)
    if not match or int(match[1]) != number:
        raise ValueError("Refusing to touch a release outside the current desktop workflow")
    return [r for r in releases if r.get("draft") is True and r.get("tag_name") == tag]


def gh(*args):
    return subprocess.run(["gh", *args], check=True, capture_output=True, text=True, encoding="utf-8").stdout


def pages(endpoint):
    return json.loads(gh("api", "--paginate", "--slurp", endpoint))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--repo", required=True)
    parser.add_argument("--current-tag")
    parser.add_argument("--run-number", type=int)
    args = parser.parse_args()
    repo = args.repo
    if not re.fullmatch(r"[\w.-]+/[\w.-]+", repo):
        raise ValueError("Invalid repository")
    releases = [r for page in pages(f"repos/{repo}/releases?per_page=100") for r in page]
    if args.current_tag:
        candidates = matching_draft(releases, args.current_tag, args.run_number)
    else:
        runs = [run for page in pages(f"repos/{repo}/actions/workflows/desktop.yml/runs?status=completed&per_page=100")
                for run in page["workflow_runs"]]
        candidates = failed_drafts(releases, runs)
    for release in candidates:
        endpoint = f"repos/{repo}/releases/{int(release['id'])}"
        # Check the actual record again immediately before deletion; never delete a
        # published release, and never delete or rewrite a Git tag.
        live = json.loads(gh("api", endpoint))
        if live.get("draft") is True and live.get("tag_name") == release["tag_name"]:
            gh("api", "--method", "DELETE", endpoint)
            print("Removed failed release draft:", release["tag_name"])


if __name__ == "__main__":
    main()
