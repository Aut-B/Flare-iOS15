"""Synchronize refreshed docs/plugins/index.json updates via a single auto-merge PR."""

from __future__ import annotations

import argparse
import base64
import json
import os
import subprocess
import sys
import tempfile
from pathlib import Path
from typing import Callable, Collection, Dict, List, Optional, Set
from urllib.parse import quote

_SCRIPT_DIR = str(Path(__file__).resolve().parent)
if _SCRIPT_DIR not in sys.path:
    sys.path.insert(0, _SCRIPT_DIR)

from update_plugin_catalog import (  # noqa: E402
    LOCALIZATION_FIELDS,
    MAX_CATALOG_BYTES,
    RELEASE_FIELDS,
    apply_overrides_to_entry,
    load_overrides,
)


PR_TITLE = "chore(plugin): update plugin catalog versions"
COMMIT_MESSAGE = "chore(plugin): update plugin catalog versions"
BOT_NAME = "github-actions[bot]"
BOT_EMAIL = "41898282+github-actions[bot]@users.noreply.github.com"
AUTO_MERGE_NON_FATAL_HINTS = (
    "clean status",
    "auto merge is not allowed",
    "auto-merge is not allowed",
    "auto merge is not enabled",
    "auto-merge is not enabled",
    "already enabled",
)


def _git(
    *args: str,
    cwd: Path,
    env: Optional[Dict[str, str]] = None,
    text: bool = True,
    check: bool = True,
) -> subprocess.CompletedProcess:
    return subprocess.run(
        ["git", *args],
        cwd=cwd,
        env=env,
        text=text,
        capture_output=True,
        check=check,
        timeout=120,
    )


def _default_gh_runner(args: List[str], cwd: Path, env: Dict[str, str]) -> str:
    result = subprocess.run(
        ["gh", *args],
        cwd=cwd,
        env=env,
        text=True,
        capture_output=True,
        check=True,
        timeout=120,
    )
    return result.stdout


def git_auth_env(
    token: Optional[str],
    base_env: Optional[Dict[str, str]] = None,
) -> Dict[str, str]:
    env = dict(os.environ if base_env is None else base_env)
    if not token:
        return env
    count = int(env.get("GIT_CONFIG_COUNT") or "0")
    encoded = base64.b64encode(f"x-access-token:{token}".encode("utf-8")).decode("ascii")
    env["GIT_CONFIG_COUNT"] = str(count + 1)
    env[f"GIT_CONFIG_KEY_{count}"] = "http.https://github.com/.extraheader"
    env[f"GIT_CONFIG_VALUE_{count}"] = f"AUTHORIZATION: basic {encoded}"
    return env


def _fields_snapshot(entry: dict, fields: Collection[str]) -> tuple:
    return tuple(entry.get(field) for field in fields)


def _copy_fields(source: dict, target: dict, fields: Collection[str]) -> None:
    for field in fields:
        if field in source:
            target[field] = source[field]
        else:
            target.pop(field, None)


def _localization_summary(prev: Optional[dict], entry: dict) -> str:
    old_default = prev.get("defaultLocale") if prev else None
    new_default = entry.get("defaultLocale")
    old_locs = (prev.get("localizations") if prev else None) or {}
    new_locs = entry.get("localizations") or {}
    changed_locales = sorted(
        (tag for tag in (set(old_locs) | set(new_locs)) if old_locs.get(tag) != new_locs.get(tag)),
        key=lambda tag: tag.lower(),
    )
    parts: List[str] = []
    if changed_locales:
        locale_list = ", ".join(f"`{tag}`" for tag in changed_locales)
        parts.append(f"updated localizations ({locale_list})")
    if old_default != new_default:
        default_delta = f"`{old_default or 'none'}` -> `{new_default or 'none'}`"
        if parts:
            parts.append(f"defaultLocale {default_delta}")
        else:
            parts.append(f"updated defaultLocale {default_delta}")
    return ", ".join(parts)


def summarize_changes(before: dict, after: dict) -> List[str]:
    before_by_id = {entry["id"]: entry for entry in before.get("plugins", [])}
    changes: List[str] = []
    for entry in after.get("plugins", []):
        prev = before_by_id.get(entry["id"])
        release_changed = prev is None or _fields_snapshot(prev, RELEASE_FIELDS) != _fields_snapshot(entry, RELEASE_FIELDS)
        loc_changed = prev is None or _fields_snapshot(prev, LOCALIZATION_FIELDS) != _fields_snapshot(entry, LOCALIZATION_FIELDS)
        if not release_changed and not loc_changed:
            continue

        loc_summary = _localization_summary(prev, entry) if loc_changed else ""
        if not release_changed:
            changes.append(f"- **{entry['name']}** (`{entry['id']}`): {loc_summary}")
            continue

        old_version = prev.get("version") if prev else None
        new_version = entry.get("version")
        new_updated = entry.get("updatedAt")
        new_sha = entry.get("commitSha")
        updated_label = new_updated or "unknown"
        if old_version != new_version:
            detail = f"`{old_version or 'none'}` -> `{new_version or 'none'}` (updated {updated_label})"
        else:
            short_sha = (new_sha or "")[:7]
            sha_part = f", `{short_sha}`" if short_sha else ""
            detail = f"`{new_version or 'none'}` (updated {updated_label}{sha_part})"
        if loc_summary:
            detail = f"{detail}; {loc_summary}"
        changes.append(f"- **{entry['name']}** (`{entry['id']}`): {detail}")
    return changes


def render_pr_body(changes: List[str], base_branch: str = "master") -> str:
    bullets = "\n".join(changes) if changes else "- Updated plugin catalog release and localization metadata."
    return (
        "Refreshes checked-in plugin catalog release and localization metadata "
        "(`version`, `updatedAt`, `commitSha`, `defaultLocale`, `localizations`) "
        "from each plugin's latest stable tag and configured overrides.\n\n"
        "### Changes\n"
        f"{bullets}\n\n"
        f"Auto-merge is enabled on this pull request; approve once to merge into `{base_branch}`.\n"
    )


def _read_blob_if_present(
    repo: Path,
    ref: str,
    rel_path: str,
    env: Optional[Dict[str, str]] = None,
) -> Optional[bytes]:
    tree_entry = _git("ls-tree", ref, "--", rel_path, cwd=repo, env=env).stdout.strip()
    if not tree_entry:
        return None
    return _git("show", f"{ref}:{rel_path}", cwd=repo, env=env, text=False).stdout


def needs_branch_update(
    repo: Path,
    catalog_path: str,
    base_ref: str,
    remote_branch_ref: str,
    env: Optional[Dict[str, str]] = None,
) -> bool:
    rel_path = Path(catalog_path).as_posix()
    if _git("rev-parse", "--verify", "--quiet", remote_branch_ref, cwd=repo, env=env, check=False).returncode != 0:
        return True

    remote_blob = _read_blob_if_present(repo, remote_branch_ref, rel_path, env=env)
    if remote_blob != (repo / rel_path).read_bytes():
        return True

    merge_base_proc = _git("merge-base", base_ref, remote_branch_ref, cwd=repo, env=env, check=False)
    if merge_base_proc.returncode != 0:
        return True
    merge_base = merge_base_proc.stdout.strip()

    changed_proc = _git("diff", "--name-only", f"{merge_base}..{remote_branch_ref}", cwd=repo, env=env)
    changed_files = [line for line in changed_proc.stdout.splitlines() if line]
    if changed_files != [rel_path]:
        return True

    base_blob = _read_blob_if_present(repo, base_ref, rel_path, env=env)
    merge_base_blob = _read_blob_if_present(repo, merge_base, rel_path, env=env)
    return base_blob != merge_base_blob


def _create_catalog_commit(repo: Path, rel_path: str, head_oid: str) -> str:
    blob_oid = _git("hash-object", "-w", str(repo / rel_path), cwd=repo).stdout.strip()
    ls_tree = _git("ls-tree", head_oid, "--", rel_path, cwd=repo, check=False).stdout.strip()
    mode = ls_tree.split()[0] if ls_tree else "100644"

    with tempfile.TemporaryDirectory() as tmp_dir:
        tmp_index = Path(tmp_dir) / "index"
        index_env = {**os.environ, "GIT_INDEX_FILE": str(tmp_index)}
        _git("read-tree", head_oid, cwd=repo, env=index_env)
        _git("update-index", "--cacheinfo", f"{mode},{blob_oid},{rel_path}", cwd=repo, env=index_env)
        tree_oid = _git("write-tree", cwd=repo, env=index_env).stdout.strip()

    commit_env = {
        **os.environ,
        "GIT_AUTHOR_NAME": BOT_NAME,
        "GIT_AUTHOR_EMAIL": BOT_EMAIL,
        "GIT_COMMITTER_NAME": BOT_NAME,
        "GIT_COMMITTER_EMAIL": BOT_EMAIL,
    }
    return _git(
        "-c",
        "commit.gpgsign=false",
        "commit-tree",
        tree_oid,
        "-p",
        head_oid,
        "-m",
        COMMIT_MESSAGE,
        cwd=repo,
        env=commit_env,
    ).stdout.strip()


def _fetch_remote_branch(repo: Path, pr_branch: str, auth_env: Dict[str, str]) -> Optional[str]:
    ls_remote = _git(
        "ls-remote",
        "--heads",
        "origin",
        f"refs/heads/{pr_branch}",
        cwd=repo,
        env=auth_env,
    )
    if not ls_remote.stdout.strip():
        return None
    remote_ref = f"refs/remotes/origin/{pr_branch}"
    _git(
        "fetch",
        "--quiet",
        "origin",
        f"+refs/heads/{pr_branch}:{remote_ref}",
        cwd=repo,
        env=auth_env,
    )
    return _git("rev-parse", "--verify", "--quiet", remote_ref, cwd=repo).stdout.strip()


def _is_same_repository_pr(pr: dict) -> bool:
    head_repo = ((pr.get("head") or {}).get("repo") or {}).get("full_name")
    base_repo = ((pr.get("base") or {}).get("repo") or {}).get("full_name")
    return bool(head_repo and base_repo and head_repo == base_repo)


def _enable_auto_merge(pr_url: str, gh: Callable[[List[str]], str]) -> None:
    try:
        gh(["pr", "merge", "--auto", "--merge", pr_url])
    except subprocess.CalledProcessError as error:
        raw_details = ((error.stderr or "") + "\n" + (error.output or "")).strip()
        single_line = " ".join(raw_details.splitlines())
        if any(hint in single_line.lower() for hint in AUTO_MERGE_NON_FATAL_HINTS):
            print(f"::warning::Could not enable auto-merge for {pr_url}: {single_line}", file=sys.stderr)
            return
        raise


def _preserve_pending_failed_entries(
    repo: Path,
    rel_path: str,
    head_bytes: bytes,
    current_bytes: bytes,
    remote_oid: str,
    failed_ids: Set[str],
    env: Optional[Dict[str, str]] = None,
    overrides: Optional[Dict[str, dict]] = None,
) -> bytes:
    merge_base_proc = _git("merge-base", "HEAD", remote_oid, cwd=repo, env=env, check=False)
    if merge_base_proc.returncode != 0:
        return current_bytes
    merge_base = merge_base_proc.stdout.strip()

    pr_blob = _read_blob_if_present(repo, remote_oid, rel_path, env=env)
    merge_base_blob = _read_blob_if_present(repo, merge_base, rel_path, env=env)
    if pr_blob is None or merge_base_blob is None:
        return current_bytes

    head_catalog = json.loads(head_bytes.decode("utf-8"))
    current_catalog = json.loads(current_bytes.decode("utf-8"))
    pr_catalog = json.loads(pr_blob.decode("utf-8"))
    merge_base_catalog = json.loads(merge_base_blob.decode("utf-8"))

    head_by_key = {(e["id"], e["repository"]): e for e in head_catalog.get("plugins", [])}
    pr_by_key = {(e["id"], e["repository"]): e for e in pr_catalog.get("plugins", [])}
    merge_base_by_key = {(e["id"], e["repository"]): e for e in merge_base_catalog.get("plugins", [])}

    changed = False
    for entry in current_catalog.get("plugins", []):
        if entry.get("id") not in failed_ids:
            continue
        key = (entry["id"], entry["repository"])
        head_entry = head_by_key.get(key)
        pr_entry = pr_by_key.get(key)
        merge_base_entry = merge_base_by_key.get(key)
        if head_entry is None or pr_entry is None or merge_base_entry is None:
            continue
        entry_changed = False
        for fields in (RELEASE_FIELDS, LOCALIZATION_FIELDS):
            if (
                _fields_snapshot(merge_base_entry, fields) == _fields_snapshot(head_entry, fields)
                and _fields_snapshot(pr_entry, fields) != _fields_snapshot(head_entry, fields)
            ):
                _copy_fields(pr_entry, entry, fields)
                entry_changed = True
        plugin_override = overrides.get(entry["id"]) if overrides else None
        if overrides is not None and (entry_changed or plugin_override is not None):
            before_loc = _fields_snapshot(entry, LOCALIZATION_FIELDS)
            apply_overrides_to_entry(entry, plugin_override)
            if _fields_snapshot(entry, LOCALIZATION_FIELDS) != before_loc:
                entry_changed = True
        if entry_changed:
            changed = True

    if not changed:
        return current_bytes

    serialized = (json.dumps(current_catalog, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
    if len(serialized) > MAX_CATALOG_BYTES:
        raise ValueError("Merged plugin catalog exceeds 1 MiB")
    (repo / rel_path).write_bytes(serialized)
    return serialized


def sync_pr(
    repo: Path,
    catalog_path: str,
    base_branch: str,
    pr_branch: str,
    token: Optional[str],
    gh_runner: Optional[Callable[[List[str], Path, Dict[str, str]], str]] = None,
    failed_plugins: Optional[Collection[str]] = None,
    overrides_path: Optional[str] = None,
) -> str:
    runner = gh_runner or _default_gh_runner
    rel_path = Path(catalog_path).as_posix()
    auth_env = git_auth_env(token)
    gh_env = dict(os.environ)
    if token:
        gh_env["GH_TOKEN"] = token
    failed_ids = set(failed_plugins or ())

    def gh(args: List[str]) -> str:
        return runner(args, repo, gh_env)

    head_oid = _git("rev-parse", "HEAD", cwd=repo).stdout.strip()
    head_bytes = _git("show", f"HEAD:{rel_path}", cwd=repo, text=False).stdout
    current_bytes = (repo / rel_path).read_bytes()

    overrides: Optional[Dict[str, dict]] = None
    if overrides_path:
        resolved_overrides = Path(overrides_path)
        if not resolved_overrides.is_absolute():
            resolved_overrides = repo / resolved_overrides
        current_catalog = json.loads(current_bytes.decode("utf-8"))
        overrides = load_overrides(
            resolved_overrides,
            [entry["id"] for entry in current_catalog.get("plugins", [])],
        )

    endpoint = (
        "repos/{owner}/{repo}/pulls?state=open"
        f"&base={quote(base_branch, safe='')}"
        f"&head={{owner}}:{quote(pr_branch, safe='')}"
    )
    open_prs = json.loads(gh(["api", endpoint]) or "[]")
    existing_pr = next((pr for pr in open_prs if _is_same_repository_pr(pr)), None)

    remote_fetched = False
    remote_oid: Optional[str] = None
    if existing_pr is not None and failed_ids:
        remote_oid = _fetch_remote_branch(repo, pr_branch, auth_env)
        remote_fetched = True
        if remote_oid is not None:
            current_bytes = _preserve_pending_failed_entries(
                repo,
                rel_path,
                head_bytes,
                current_bytes,
                remote_oid,
                failed_ids,
                env=auth_env,
                overrides=overrides,
            )

    if current_bytes == head_bytes:
        if existing_pr is not None:
            if failed_ids:
                failed_list = ", ".join(sorted(failed_ids))
                print(
                    f"::warning::Preserving open catalog PR #{existing_pr['number']} because plugin refresh failed for: {failed_list}",
                    file=sys.stderr,
                )
                return "preserved_pr_on_refresh_failure"
            gh(
                [
                    "pr",
                    "close",
                    str(existing_pr["number"]),
                    "--delete-branch",
                    "--comment",
                    f"Closing obsolete catalog sync PR: `{base_branch}` already contains the latest catalog snapshot.",
                ]
            )
            return "closed_stale_pr"
        return "noop"

    before_catalog = json.loads(head_bytes.decode("utf-8"))
    after_catalog = json.loads(current_bytes.decode("utf-8"))
    body = render_pr_body(summarize_changes(before_catalog, after_catalog), base_branch=base_branch)

    if not remote_fetched:
        remote_oid = _fetch_remote_branch(repo, pr_branch, auth_env)

    if existing_pr is not None and remote_oid is not None and not needs_branch_update(
        repo, rel_path, "HEAD", remote_oid, env=auth_env
    ):
        if not existing_pr.get("auto_merge"):
            _enable_auto_merge(existing_pr["html_url"], gh)
        return "up_to_date_pr"

    commit_oid = _create_catalog_commit(repo, rel_path, head_oid)
    push_args = ["push"]
    if remote_oid:
        push_args.append(f"--force-with-lease=refs/heads/{pr_branch}:{remote_oid}")
    push_args.extend(["origin", f"{commit_oid}:refs/heads/{pr_branch}"])
    _git(*push_args, cwd=repo, env=auth_env)

    if existing_pr is not None:
        gh(["pr", "edit", str(existing_pr["number"]), "--title", PR_TITLE, "--body", body])
        if not existing_pr.get("auto_merge"):
            _enable_auto_merge(existing_pr["html_url"], gh)
        return "updated_pr"

    pr_url = gh(
        [
            "pr",
            "create",
            "--base",
            base_branch,
            "--head",
            pr_branch,
            "--title",
            PR_TITLE,
            "--body",
            body,
        ]
    ).strip()
    _enable_auto_merge(pr_url, gh)
    return "created_pr"


def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--catalog", default="docs/plugins/index.json", help="Path to plugin catalog JSON")
    parser.add_argument("--base", default="master", help="Base branch for the pull request")
    parser.add_argument("--branch", default="chore/update-plugin-catalog", help="Head branch for the pull request")
    parser.add_argument("--repo", default=".", help="Git repository root")
    parser.add_argument("--overrides", help="Optional JSON path with manual plugin localization overrides")
    parser.add_argument("--refresh-report", help="Optional JSON report from update_plugin_catalog.py --report")
    args = parser.parse_args(argv)

    failed_plugins: List[str] = []
    if args.refresh_report:
        report_data = json.loads(Path(args.refresh_report).read_text(encoding="utf-8"))
        failed_plugins = list(report_data.get("failed", []))

    token = os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN")
    try:
        action = sync_pr(
            repo=Path(args.repo).resolve(),
            catalog_path=args.catalog,
            base_branch=args.base,
            pr_branch=args.branch,
            token=token,
            failed_plugins=failed_plugins,
            overrides_path=args.overrides,
        )
    except subprocess.CalledProcessError as error:
        details = error.stderr or error.output or str(error)
        if isinstance(details, bytes):
            details = details.decode("utf-8", errors="replace")
        details = details.strip()
        print(f"Command failed ({error.returncode}): {error.cmd}", file=sys.stderr)
        if details:
            print(details, file=sys.stderr)
        return error.returncode or 1
    print(f"plugin-catalog-pr-sync: {action}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
