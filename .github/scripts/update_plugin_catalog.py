"""Enrich the Pages catalog from the same stable snapshots Flare installs."""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
import tempfile
from datetime import datetime, timezone
from pathlib import Path
from typing import Collection
from urllib.parse import parse_qs, urlsplit
from urllib.request import urlopen


NUMBER = r"(0|[1-9][0-9]*)"
STABLE = re.compile(rf"{NUMBER}\.{NUMBER}\.{NUMBER}(?:\+[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)*)?")
PRERELEASE = r"(?:0|[1-9][0-9]*|[0-9A-Za-z-]*[A-Za-z-][0-9A-Za-z-]*)"
VERSION = re.compile(rf"{NUMBER}\.{NUMBER}\.{NUMBER}(?:-{PRERELEASE}(?:\.{PRERELEASE})*)?(?:\+[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)*)?")
ICONS = {f"assets/icon.{ext}" for ext in ("png", "jpg", "jpeg", "webp", "gif", "ico")}
SETTINGS_TYPES = {"html", "js", "mjs", "css", "json", "png", "jpg", "jpeg", "webp", "gif", "ico", "woff", "woff2", "ttf"}
MAX_CATALOG_BYTES = 1024 * 1024
MAX_LOCALE_FILES = 32
MAX_LOCALE_BYTES = 256 * 1024
MAX_NAME_LENGTH = 128
MAX_DESCRIPTION_LENGTH = 4096
LOCALE_TAG = re.compile(r"[A-Za-z]{2,8}(?:-[A-Za-z0-9]{1,8})*")
RELEASE_FIELDS = ("version", "updatedAt", "commitSha")
LOCALIZATION_FIELDS = ("defaultLocale", "localizations")
REFRESHED_FIELDS = RELEASE_FIELDS + LOCALIZATION_FIELDS


def git(*args, cwd=None):
    return subprocess.check_output(["git", *args], cwd=cwd, timeout=120)


def location(value):
    if len(value) > 2048:
        raise ValueError("Invalid GitHub repository")
    url = urlsplit(value.strip())
    repo = url.path.strip("/").removesuffix(".git")
    if (url.scheme != "https" or url.hostname != "github.com" or url.username is not None
            or url.password is not None or url.port not in (None, 443) or url.fragment
            or not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9-]{0,38}/[A-Za-z0-9_.-]{1,100}", repo)
            or repo.split("/")[1] in (".", "..")):
        raise ValueError("Invalid GitHub repository")
    query = parse_qs(url.query, keep_blank_values=True)
    paths = query.get("path", [""])
    path = paths[0].strip("/")
    if (query.keys() - {"path"} or len(paths) != 1 or len(paths[0]) > 1024
            or "\\" in path or re.match(r"^[A-Za-z]:", path) or any(ord(c) < 32 or 127 <= ord(c) <= 159 for c in path)
            or (path and any(part in ("", ".", "..") for part in path.split("/")))):
        raise ValueError("Invalid plugin directory")
    return "https://github.com/" + repo, path


def stable_tag(tags):
    choices = []
    for tag in tags:
        version = tag.removeprefix("v")
        match = STABLE.fullmatch(version)
        if match and len(version) <= 128:
            core = tuple(int(part) for part in match.groups())
            if max(core) < 2**63:
                choices.append((tuple(-part for part in core), tag))
    if not choices:
        raise ValueError("No installable stable tag")
    return min(choices)[1]


def packaged(path):
    if path in {"manifest.json", "plugin.js"} or path in ICONS:
        return True
    if re.fullmatch(r"locales/[^/]+\.json", path):
        return True
    return (len(path) <= 512 and re.fullmatch(r"settings/(?:[A-Za-z0-9_.-]+/)*[A-Za-z0-9_.-]+", path)
            and path.rsplit(".", 1)[-1].lower() in SETTINGS_TYPES)


def _valid_locale_tag(value) -> bool:
    return isinstance(value, str) and bool(LOCALE_TAG.fullmatch(value))


def _normalize_locale_key(value: str) -> str:
    return value.replace("_", "-").lower()


def _valid_name(value) -> bool:
    return (
        isinstance(value, str)
        and bool(value.strip())
        and len(value) <= MAX_NAME_LENGTH
        and not any(ord(c) < 32 or 127 <= ord(c) <= 159 for c in value)
    )


def _valid_description(value) -> bool:
    return isinstance(value, str) and bool(value.strip()) and len(value) <= MAX_DESCRIPTION_LENGTH


def _parse_manifest_text(value) -> tuple[str | None, str | None, str | None]:
    if isinstance(value, str):
        return value, None, None
    if isinstance(value, dict):
        key = value.get("key")
        if isinstance(key, str) and key.strip():
            fallback = value.get("fallback")
            return None, key, fallback if isinstance(fallback, str) else None
    return None, None, None


def _set_localizations(
    entry: dict,
    default_locale: str | None,
    localizations: dict[str, dict[str, str]],
) -> None:
    if default_locale:
        entry["defaultLocale"] = default_locale
    else:
        entry.pop("defaultLocale", None)
    if localizations:
        entry["localizations"] = localizations
    else:
        entry.pop("localizations", None)


def _extract_locale_entries(
    bare,
    commit: str,
    prefix: str,
    plugin_id: str,
    name_key: str | None,
    desc_key: str | None,
) -> dict[str, dict[str, str]]:
    rel_prefix = f"{prefix}locales/"
    output = git("ls-tree", "-l", "-z", commit, "--", rel_prefix, cwd=bare)
    candidates: list[tuple[str, str, str, str]] = []
    for record in output.split(b"\0"):
        if not record:
            continue
        meta, raw_path = record.split(b"\t", 1)
        mode, obj_type, oid, raw_size = meta.decode("ascii").split()
        path = raw_path.decode("utf-8", errors="surrogateescape")
        if not path.startswith(rel_prefix):
            continue
        filename = path[len(rel_prefix):]
        if "/" in filename or not filename.endswith(".json"):
            continue
        if mode not in ("100644", "100755") or obj_type != "blob":
            print(f"Warning: {plugin_id}: skipping non-regular locale entry {filename}", file=sys.stderr)
            continue
        stem = filename[:-5]
        if not _valid_locale_tag(stem):
            print(f"Warning: {plugin_id}: skipping invalid locale tag file {filename}", file=sys.stderr)
            continue
        if not raw_size.isdigit() or int(raw_size) > MAX_LOCALE_BYTES:
            print(f"Warning: {plugin_id}: skipping oversized locale file {filename}", file=sys.stderr)
            continue
        candidates.append((_normalize_locale_key(stem), stem, oid, filename))

    candidates.sort(key=lambda item: (item[0], item[1]))
    unique_candidates: list[tuple[str, str, str, str]] = []
    seen_norms: set[str] = set()
    for item in candidates:
        norm, _, _, filename = item
        if norm in seen_norms:
            print(f"Warning: {plugin_id}: skipping duplicate locale file {filename}", file=sys.stderr)
            continue
        seen_norms.add(norm)
        unique_candidates.append(item)

    if len(unique_candidates) > MAX_LOCALE_FILES:
        skipped = ", ".join(item[3] for item in unique_candidates[MAX_LOCALE_FILES:])
        print(
            f"Warning: {plugin_id}: skipping locale files beyond {MAX_LOCALE_FILES}-file limit: {skipped}",
            file=sys.stderr,
        )
        unique_candidates = unique_candidates[:MAX_LOCALE_FILES]

    extracted: dict[str, dict[str, str]] = {}
    for _, stem, oid, filename in unique_candidates:
        raw = git("show", oid, cwd=bare)
        if len(raw) > MAX_LOCALE_BYTES:
            print(f"Warning: {plugin_id}: skipping oversized locale file {filename}", file=sys.stderr)
            continue
        try:
            data = json.loads(raw.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError) as error:
            print(f"Warning: {plugin_id}: skipping malformed locale file {filename}: {error}", file=sys.stderr)
            continue
        if not isinstance(data, dict):
            print(f"Warning: {plugin_id}: skipping non-object locale file {filename}", file=sys.stderr)
            continue
        localized: dict[str, str] = {}
        if name_key is not None and name_key in data:
            if _valid_name(data[name_key]):
                localized["name"] = data[name_key]
            else:
                print(f"Warning: {plugin_id}: skipping invalid name in locale file {filename}", file=sys.stderr)
        if desc_key is not None and desc_key in data:
            if _valid_description(data[desc_key]):
                localized["description"] = data[desc_key]
            else:
                print(f"Warning: {plugin_id}: skipping invalid description in locale file {filename}", file=sys.stderr)
        if localized:
            extracted[stem] = localized
    return extracted


def _extract_manifest_localizations(
    bare,
    commit: str,
    prefix: str,
    plugin_id: str,
    manifest: dict,
) -> tuple[str | None, dict[str, dict[str, str]]]:
    raw_default_locale = manifest.get("defaultLocale")
    default_locale = raw_default_locale if _valid_locale_tag(raw_default_locale) else None
    name_literal, name_key, name_fallback = _parse_manifest_text(manifest.get("name"))
    desc_literal, desc_key, desc_fallback = _parse_manifest_text(manifest.get("description"))

    extracted = (
        _extract_locale_entries(bare, commit, prefix, plugin_id, name_key, desc_key)
        if (name_key is not None or desc_key is not None)
        else {}
    )
    if default_locale is not None:
        default_norm = _normalize_locale_key(default_locale)
        target_key = next((tag for tag in extracted if _normalize_locale_key(tag) == default_norm), default_locale)
        default_entry = dict(extracted.get(target_key, {}))
        name_default = name_literal if name_literal is not None else name_fallback
        desc_default = desc_literal if desc_literal is not None else desc_fallback
        if "name" not in default_entry and _valid_name(name_default):
            default_entry["name"] = name_default
        if "description" not in default_entry and _valid_description(desc_default):
            default_entry["description"] = desc_default
        if default_entry:
            extracted[target_key] = default_entry
    elif extracted and any(_normalize_locale_key(tag) == "en" for tag in extracted):
        default_locale = "en"

    return merge_localizations(default_locale, extracted, None, plugin_id=plugin_id)


def load_overrides(path: Path, known_plugin_ids: Collection[str]) -> dict[str, dict]:
    data = json.loads(Path(path).read_text(encoding="utf-8"))
    if not isinstance(data, dict):
        raise ValueError("Overrides file must be a JSON object")
    schema_version = data.get("schemaVersion")
    if isinstance(schema_version, bool) or schema_version != 1:
        raise ValueError(f"Unsupported overrides schemaVersion: {schema_version!r}")
    plugins = data.get("plugins")
    if not isinstance(plugins, dict):
        raise ValueError("Overrides 'plugins' must be a JSON object")

    known_ids = set(known_plugin_ids)
    validated: dict[str, dict] = {}
    for plugin_id, record in plugins.items():
        if not isinstance(plugin_id, str) or plugin_id not in known_ids:
            raise ValueError(f"Unknown pluginId in overrides: {plugin_id!r}")
        if not isinstance(record, dict):
            raise ValueError(f"Override entry for {plugin_id} must be a JSON object")
        extra_record_keys = set(record.keys()) - {"defaultLocale", "localizations"}
        if extra_record_keys:
            raise ValueError(f"Unknown override keys for {plugin_id}: {sorted(extra_record_keys)}")

        cleaned_record: dict = {}
        if "defaultLocale" in record:
            default_locale = record["defaultLocale"]
            if not _valid_locale_tag(default_locale):
                raise ValueError(f"Invalid defaultLocale for {plugin_id}: {default_locale!r}")
            cleaned_record["defaultLocale"] = default_locale

        if "localizations" in record:
            localizations = record["localizations"]
            if not isinstance(localizations, dict):
                raise ValueError(f"Override localizations for {plugin_id} must be a JSON object")
            if len(localizations) > MAX_LOCALE_FILES:
                raise ValueError(f"Override for {plugin_id} exceeds {MAX_LOCALE_FILES} locales")
            seen_norms: dict[str, str] = {}
            cleaned_locs: dict[str, dict[str, str]] = {}
            for locale_tag, fields in localizations.items():
                if not _valid_locale_tag(locale_tag):
                    raise ValueError(f"Invalid locale tag for {plugin_id}: {locale_tag!r}")
                norm = _normalize_locale_key(locale_tag)
                if norm in seen_norms:
                    raise ValueError(
                        f"Duplicate locale tag (case-insensitive) for {plugin_id}: "
                        f"{locale_tag!r} conflicts with {seen_norms[norm]!r}"
                    )
                seen_norms[norm] = locale_tag
                if not isinstance(fields, dict) or not fields:
                    raise ValueError(f"Localization entry for {plugin_id}/{locale_tag} must be a non-empty object")
                extra_fields = set(fields.keys()) - {"name", "description"}
                if extra_fields:
                    raise ValueError(
                        f"Unknown localization fields for {plugin_id}/{locale_tag}: {sorted(extra_fields)}"
                    )
                cleaned_fields: dict[str, str] = {}
                if "name" in fields:
                    if not _valid_name(fields["name"]):
                        raise ValueError(f"Invalid localized name for {plugin_id}/{locale_tag}")
                    cleaned_fields["name"] = fields["name"]
                if "description" in fields:
                    if not _valid_description(fields["description"]):
                        raise ValueError(f"Invalid localized description for {plugin_id}/{locale_tag}")
                    cleaned_fields["description"] = fields["description"]
                cleaned_locs[locale_tag] = cleaned_fields
            cleaned_record["localizations"] = cleaned_locs

        validated[plugin_id] = cleaned_record
    return validated


def merge_localizations(
    synced_default: str | None,
    synced_locs: dict[str, dict[str, str]] | None,
    override: dict | None,
    plugin_id: str | None = None,
) -> tuple[str | None, dict[str, dict[str, str]]]:
    override = override or {}
    default_locale = override.get("defaultLocale") or synced_default
    if not _valid_locale_tag(default_locale):
        default_locale = None

    synced_by_norm: dict[str, tuple[str, dict[str, str]]] = {}
    if isinstance(synced_locs, dict):
        for tag, fields in synced_locs.items():
            if not _valid_locale_tag(tag) or not isinstance(fields, dict):
                continue
            cleaned = {}
            if "name" in fields and _valid_name(fields["name"]):
                cleaned["name"] = fields["name"]
            if "description" in fields and _valid_description(fields["description"]):
                cleaned["description"] = fields["description"]
            if not cleaned:
                continue
            norm = _normalize_locale_key(tag)
            if norm not in synced_by_norm:
                synced_by_norm[norm] = (tag, cleaned)

    override_by_norm: dict[str, tuple[str, dict[str, str]]] = {}
    for tag, fields in (override.get("localizations") or {}).items():
        norm = _normalize_locale_key(tag)
        override_by_norm[norm] = (tag, dict(fields))

    remaining_slots = max(0, MAX_LOCALE_FILES - len(override_by_norm))
    synced_only_norms = sorted(norm for norm in synced_by_norm if norm not in override_by_norm)
    kept_synced_only = set(synced_only_norms[:remaining_slots])
    dropped_synced_only = synced_only_norms[remaining_slots:]
    if dropped_synced_only:
        dropped_labels = ", ".join(synced_by_norm[norm][0] for norm in dropped_synced_only)
        label = f"{plugin_id}: " if plugin_id else ""
        print(
            f"Warning: {label}dropping {len(dropped_synced_only)} synced locale(s) "
            f"to stay within the {MAX_LOCALE_FILES}-locale limit: {dropped_labels}",
            file=sys.stderr,
        )

    merged: dict[str, dict[str, str]] = {}
    for norm in sorted(set(override_by_norm) | kept_synced_only):
        if norm in override_by_norm:
            override_tag, override_fields = override_by_norm[norm]
            base_fields = synced_by_norm[norm][1] if norm in synced_by_norm else {}
            combined = {**base_fields, **override_fields}
            tag = override_tag
        else:
            tag, base_fields = synced_by_norm[norm]
            combined = dict(base_fields)
        ordered = {field: combined[field] for field in ("name", "description") if field in combined}
        if ordered:
            merged[tag] = ordered
    return default_locale, merged


def apply_overrides_to_entry(entry: dict, override: dict | None) -> None:
    default_locale, localizations = merge_localizations(
        entry.get("defaultLocale"),
        entry.get("localizations"),
        override,
        plugin_id=entry.get("id"),
    )
    _set_localizations(entry, default_locale, localizations)


def package_metadata(bare, commit, directory, plugin_id):
    prefix = directory + "/" if directory else ""
    manifest_ref = f"{commit}:{prefix}manifest.json"
    if int(git("cat-file", "-s", manifest_ref, cwd=bare)) > 256 * 1024:
        raise ValueError("Oversized plugin manifest")
    manifest = json.loads(git("show", manifest_ref, cwd=bare))
    version = manifest["version"]
    if manifest["id"] != plugin_id or len(version) > 128 or not VERSION.fullmatch(version):
        raise ValueError("Mismatched plugin ID or invalid manifest version")

    # Include deleted and renamed package files. Other plugins and documentation cannot move this date.
    paths = [":(literal)" + prefix + name for name in ("manifest.json", "plugin.js", "assets", "locales", "settings")]
    revision = commit
    while True:
        change = git("log", "-1", "--first-parent", "--diff-merges=first-parent", "--no-renames",
                     "--raw", "--no-abbrev", "-z", "--format=%H %ct", revision, "--", *paths, cwd=bare)
        if not change:
            raise ValueError("No plugin content in the selected snapshot")
        header, changed_paths = change.split(b"\0", 1)
        sha, timestamp = header.decode("ascii").split()
        records = iter(changed_paths.removeprefix(b"\n").rstrip(b"\0").split(b"\0"))
        for diff, name in zip(records, records):
            old_blob, new_blob = diff.split()[2:4]
            path = name.decode("utf-8", errors="surrogateescape")
            if old_blob != new_blob and path.startswith(prefix) and packaged(path[len(prefix):]):
                day = datetime.fromtimestamp(int(timestamp), timezone.utc).date().isoformat()
                result = {"version": version, "updatedAt": day, "commitSha": commit}
                default_locale, localizations = _extract_manifest_localizations(
                    bare, commit, prefix, plugin_id, manifest
                )
                _set_localizations(result, default_locale, localizations)
                return result
        revision = sha + "^1"


def fetch_snapshot(url, bare):
    # A bare partial clone only reads data. Never check out or execute third-party plugin code.
    refs = git("ls-remote", "--tags", "--refs", url).decode().splitlines()
    if len(refs) > 1000:
        raise ValueError("Too many GitHub tags to determine the latest version")
    tag = stable_tag(line.split("\t", 1)[1].removeprefix("refs/tags/") for line in refs)
    git("init", "--bare", "--quiet", str(bare))
    git("remote", "add", "origin", url, cwd=bare)
    git("config", "remote.origin.promisor", "true", cwd=bare)
    git("config", "remote.origin.partialclonefilter", "blob:none", cwd=bare)
    git("fetch", "--quiet", "--filter=blob:none", "--no-tags", "origin", f"refs/tags/{tag}", cwd=bare)
    commit = git("rev-parse", "FETCH_HEAD^{commit}", cwd=bare).decode().strip()
    return bare, commit


def published_releases():
    try:
        with urlopen("https://flareapp.moe/plugins/index.json", timeout=10) as response:
            payload = response.read(MAX_CATALOG_BYTES + 1)
        if len(payload) > MAX_CATALOG_BYTES:
            raise ValueError("Published plugin catalog exceeds 1 MiB")
        published = {}
        for entry in json.loads(payload)["plugins"]:
            if not all(key in entry for key in RELEASE_FIELDS):
                continue
            snapshot = {key: entry[key] for key in RELEASE_FIELDS}
            if isinstance(entry.get("defaultLocale"), str):
                snapshot["defaultLocale"] = entry["defaultLocale"]
            if isinstance(entry.get("localizations"), dict):
                snapshot["localizations"] = entry["localizations"]
            published[(entry["id"], entry["repository"])] = snapshot
        return published
    except (OSError, ValueError, KeyError, TypeError) as error:
        print(f"Could not read the last published plugin catalog: {error}", file=sys.stderr)
        return {}


def refresh(
    catalog: dict,
    use_published_fallback: bool = True,
    overrides: dict[str, dict] | None = None,
) -> list[str]:
    failed = []
    overrides = overrides or {}
    with tempfile.TemporaryDirectory() as temporary:
        repositories = {}
        previous = None
        for entry in catalog["plugins"]:
            url, directory = location(entry["repository"])
            plugin_override = overrides.get(entry["id"])
            try:
                if url not in repositories:
                    bare = Path(temporary) / str(len(repositories))
                    repositories[url] = None
                    repositories[url] = fetch_snapshot(url, bare)
                snapshot = repositories[url]
                if snapshot is None:
                    raise ValueError("Repository snapshot is unavailable")
                metadata = package_metadata(*snapshot, directory, entry["id"])
                for field in RELEASE_FIELDS:
                    entry[field] = metadata[field]
                default_locale, localizations = merge_localizations(
                    metadata.get("defaultLocale"),
                    metadata.get("localizations"),
                    plugin_override,
                    plugin_id=entry["id"],
                )
                _set_localizations(entry, default_locale, localizations)
            except (ValueError, KeyError, TypeError, OSError, subprocess.SubprocessError) as error:
                print(f"Could not refresh {entry['id']}: {error}", file=sys.stderr)
                failed.append(entry["id"])
                if use_published_fallback:
                    if previous is None:
                        previous = published_releases()
                    entry.update(previous.get((entry["id"], entry["repository"]), {}))
                apply_overrides_to_entry(entry, plugin_override)
    return failed


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("index", help="Path to plugin catalog JSON")
    parser.add_argument(
        "--no-published-fallback",
        action="store_true",
        help="Keep checked-in metadata on fetch errors instead of falling back to the last published catalog",
    )
    parser.add_argument("--overrides", help="Optional JSON path with manual plugin localization overrides")
    parser.add_argument("--report", help="Optional JSON path to write refresh failure status")
    args = parser.parse_args(argv)

    index = Path(args.index)
    catalog = json.loads(index.read_text(encoding="utf-8"))
    overrides = None
    if args.overrides:
        overrides = load_overrides(Path(args.overrides), [entry["id"] for entry in catalog["plugins"]])
    failed = refresh(catalog, use_published_fallback=not args.no_published_fallback, overrides=overrides)
    serialized = json.dumps(catalog, ensure_ascii=False, indent=2) + "\n"
    if len(serialized.encode("utf-8")) > MAX_CATALOG_BYTES:
        raise ValueError("Refreshed plugin catalog exceeds 1 MiB")
    index.write_text(serialized, encoding="utf-8")
    if args.report:
        Path(args.report).write_text(json.dumps({"failed": failed}, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
