import contextlib
import io
import json
import os
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from update_plugin_catalog import (
    LOCALIZATION_FIELDS,
    REFRESHED_FIELDS,
    apply_overrides_to_entry,
    git,
    load_overrides,
    location,
    main,
    package_metadata,
    refresh,
    stable_tag,
)


def _init_repo(repo):
    git("init", "--quiet", cwd=repo)
    git("config", "user.name", "Fixture", cwd=repo)
    git("config", "user.email", "test@example.com", cwd=repo)
    git("config", "core.filemode", "true", cwd=repo)


def _commit_all(repo, day=1):
    date = f"2026-11-{day:02}T23:30:00-03:00"
    git("add", "-A", cwd=repo)
    subprocess.run(
        ["git", "-c", "commit.gpgsign=false", "commit", "-qm", str(day)],
        cwd=repo,
        check=True,
        env={**os.environ, "GIT_AUTHOR_DATE": date, "GIT_COMMITTER_DATE": date},
    )
    return git("rev-parse", "HEAD", cwd=repo).decode().strip()


class PluginCatalogTest(unittest.TestCase):
    def test_selects_the_hosts_stable_tag_and_decodes_plugin_directory(self):
        self.assertEqual(stable_tag(["v2.0.0-beta.3", "v0.9.0", "v0.10.0", "0.10.0"]), "0.10.0")
        self.assertEqual(location("https://github.com/Owner/Repo.git?path=/plugins/My%20Plugin/"),
                         ("https://github.com/Owner/Repo", "plugins/My Plugin"))
        self.assertEqual(location(" https://github.com/Owner/Repo.git/ "), ("https://github.com/Owner/Repo", ""))
        for url in ("https://example.com/Owner/Repo", "https://github.com/Owner/Repo?path=../other",
                    "https://github.com/Owner/Repo?path=/C:dir", "https://github.com/Owner/Repo?path=" + "/" * 2048):
            with self.assertRaises(ValueError):
                location(url)

    def test_dates_the_last_packaged_change_in_the_selected_directory(self):
        with tempfile.TemporaryDirectory() as temp:
            repo = Path(temp)
            git("init", "--quiet", cwd=repo)
            git("config", "user.name", "Fixture", cwd=repo)
            git("config", "user.email", "test@example.com", cwd=repo)
            git("config", "core.filemode", "true", cwd=repo)
            folder = repo / "plugins" / "My [Plugin]"
            (folder / "locales").mkdir(parents=True)
            (folder / "assets").mkdir()
            (folder / "manifest.json").write_text('{"id":"example.plugin","version":"1.2.3-beta.1"}')
            (folder / "locales/en.json").write_text("{}")

            def commit(day):
                date = f"2026-11-{day:02}T23:30:00-03:00"
                git("add", ".", cwd=repo)
                subprocess.run(["git", "-c", "commit.gpgsign=false", "commit", "-qm", str(day)],
                               cwd=repo, check=True, env={**os.environ, "GIT_AUTHOR_DATE": date, "GIT_COMMITTER_DATE": date})
                return git("rev-parse", "HEAD", cwd=repo).decode().strip()

            first = commit(8)
            (folder / "locales/en.json").unlink()
            commit(10)
            (folder / "assets/README.md").write_text("Documentation")
            (repo / "plugins/other").mkdir()
            (repo / "plugins/other/plugin.js").write_text("other")
            commit(15)
            (folder / "manifest.json").chmod(0o755)
            last = commit(16)
            for sha, utc_day in ((first, "2026-11-09"), (last, "2026-11-11")):
                self.assertEqual(package_metadata(repo, sha, "plugins/My [Plugin]", "example.plugin"),
                                 {"version": "1.2.3-beta.1", "updatedAt": utc_day, "commitSha": sha})

    def test_unavailable_repository_keeps_its_last_published_release_and_other_entries_refresh(self):
        healthy = {"id": "good", "repository": "https://github.com/owner/live"}
        unavailable = {"id": "gone", "repository": "https://github.com/owner/gone", "version": "9.0.0",
                       "updatedAt": "2026-01-01", "commitSha": "b" * 40}
        metadata = {"version": "1.0.0", "updatedAt": "2026-11-11", "commitSha": "a" * 40}
        published = {"version": "9.1.0", "updatedAt": "2026-11-10", "commitSha": "c" * 40}
        last_catalog = {"plugins": [{**unavailable, **published}, healthy]}
        with patch("update_plugin_catalog.fetch_snapshot", side_effect=[OSError("offline"), ("bare", "sha")]), \
             patch("update_plugin_catalog.urlopen", return_value=io.BytesIO(json.dumps(last_catalog).encode())), \
             patch("update_plugin_catalog.package_metadata", return_value=metadata), \
             patch("sys.stderr"):
            refresh({"plugins": [unavailable, healthy]})
        self.assertEqual({key: unavailable[key] for key in published}, published)
        self.assertEqual({key: healthy[key] for key in metadata}, metadata)

    def test_failed_refresh_with_no_matching_deployment_preserves_the_checked_in_snapshot(self):
        seed = {"id": "plugin", "repository": "https://github.com/owner/repo", "version": "1.0.0",
                "updatedAt": "2026-11-09", "commitSha": "a" * 40}
        entry = seed.copy()
        with patch("update_plugin_catalog.fetch_snapshot", side_effect=OSError("offline")), \
             patch("update_plugin_catalog.published_releases", return_value={("plugin", seed["repository"] + "?path=other"): {"version": "2.0.0"}}), \
             patch("sys.stderr"):
            failed = refresh({"plugins": [entry]})
        self.assertEqual(seed, entry)
        self.assertEqual(failed, ["plugin"])

    def test_no_published_fallback_preserves_checked_in_snapshot_and_cli_writes_report(self):
        seed = {"id": "plugin", "repository": "https://github.com/owner/repo", "version": "2.0.0",
                "updatedAt": "2026-12-20", "commitSha": "b" * 40}
        older_published = {("plugin", seed["repository"]): {"version": "1.0.0", "updatedAt": "2026-11-09", "commitSha": "a" * 40}}
        with tempfile.TemporaryDirectory() as temp:
            index = Path(temp) / "index.json"
            report = Path(temp) / "report.json"
            index.write_text(json.dumps({"schemaVersion": 1, "plugins": [seed]}, indent=2) + "\n", encoding="utf-8")
            with patch("update_plugin_catalog.fetch_snapshot", side_effect=OSError("offline")), \
                 patch("update_plugin_catalog.published_releases", return_value=older_published) as published_mock, \
                 patch("sys.stderr"):
                from update_plugin_catalog import main
                self.assertEqual(main(["--no-published-fallback", "--report", str(report), str(index)]), 0)
            published_mock.assert_not_called()
            self.assertEqual(json.loads(index.read_text(encoding="utf-8"))["plugins"][0], seed)
            self.assertEqual(json.loads(report.read_text(encoding="utf-8")), {"failed": ["plugin"]})

    def test_extracts_localizations_from_manifest_and_locales_files(self):
        self.assertEqual(LOCALIZATION_FIELDS, ("defaultLocale", "localizations"))
        self.assertEqual(REFRESHED_FIELDS, ("version", "updatedAt", "commitSha", "defaultLocale", "localizations"))

        def build_and_read(manifest, locales=None, directory=""):
            with tempfile.TemporaryDirectory() as temp:
                repo = Path(temp)
                _init_repo(repo)
                folder = repo / directory if directory else repo
                folder.mkdir(parents=True, exist_ok=True)
                (folder / "manifest.json").write_text(json.dumps(manifest, ensure_ascii=False), encoding="utf-8")
                if locales:
                    loc_dir = folder / "locales"
                    loc_dir.mkdir(exist_ok=True)
                    for name, content in locales.items():
                        (loc_dir / f"{name}.json").write_text(
                            json.dumps(content, ensure_ascii=False),
                            encoding="utf-8",
                        )
                sha = _commit_all(repo, day=8)
                return sha, package_metadata(repo, sha, directory, manifest["id"])

        sha, meta = build_and_read(
            {
                "id": "example.localized",
                "version": "1.0.0",
                "defaultLocale": "en",
                "name": {"key": "plugin.name", "fallback": "Sample"},
                "description": {"key": "plugin.description", "fallback": "Sample desc"},
            },
            locales={
                "en": {"plugin.name": "Sample EN", "plugin.description": "Sample EN desc"},
                "zh-Hans": {"plugin.name": "示例", "plugin.description": "示例描述"},
            },
            directory="plugins/My [Plugin]",
        )
        self.assertEqual(
            meta,
            {
                "version": "1.0.0",
                "updatedAt": "2026-11-09",
                "commitSha": sha,
                "defaultLocale": "en",
                "localizations": {
                    "en": {"name": "Sample EN", "description": "Sample EN desc"},
                    "zh-Hans": {"name": "示例", "description": "示例描述"},
                },
            },
        )

        # Mixed literal name + localized description with explicit defaultLocale
        sha, meta = build_and_read(
            {
                "id": "example.mixed",
                "version": "1.1.0",
                "defaultLocale": "en",
                "name": "Reddit",
                "description": {"key": "plugin.description", "fallback": "Fallback desc"},
            },
            locales={
                "en": {"plugin.description": "English desc"},
                "zh-Hans": {"plugin.description": "中文描述"},
            },
        )
        self.assertEqual(meta["defaultLocale"], "en")
        self.assertEqual(
            meta["localizations"],
            {
                "en": {"name": "Reddit", "description": "English desc"},
                "zh-Hans": {"description": "中文描述"},
            },
        )

        # Pure literal with no defaultLocale and no locales/ never fabricates "en"
        sha, meta = build_and_read(
            {
                "id": "example.literal",
                "version": "1.2.0",
                "name": "知乎",
                "description": "中文",
            }
        )
        self.assertEqual(meta, {"version": "1.2.0", "updatedAt": "2026-11-09", "commitSha": sha})
        self.assertNotIn("defaultLocale", meta)
        self.assertNotIn("localizations", meta)

        # Pure literal with explicit defaultLocale
        sha, meta = build_and_read(
            {
                "id": "example.literal-default",
                "version": "1.3.0",
                "defaultLocale": "zh-Hans",
                "name": "知乎",
                "description": "中文",
            }
        )
        self.assertEqual(
            meta,
            {
                "version": "1.3.0",
                "updatedAt": "2026-11-09",
                "commitSha": sha,
                "defaultLocale": "zh-Hans",
                "localizations": {"zh-Hans": {"name": "知乎", "description": "中文"}},
            },
        )

        # Localized without explicit defaultLocale infers "en" only when locales/en.json exists
        sha, meta = build_and_read(
            {
                "id": "example.inferred-en",
                "version": "1.4.0",
                "name": {"key": "plugin.name", "fallback": "Fallback"},
                "description": {"key": "plugin.description", "fallback": "Fallback desc"},
            },
            locales={
                "en": {"plugin.name": "English"},
                "ja": {"plugin.name": "日本語"},
            },
        )
        self.assertEqual(meta["defaultLocale"], "en")
        self.assertEqual(meta["localizations"], {"en": {"name": "English"}, "ja": {"name": "日本語"}})

        sha, meta = build_and_read(
            {
                "id": "example.no-en",
                "version": "1.5.0",
                "name": {"key": "plugin.name", "fallback": "Fallback"},
                "description": {"key": "plugin.description", "fallback": "Fallback desc"},
            },
            locales={"ja": {"plugin.name": "日本語"}},
        )
        self.assertNotIn("defaultLocale", meta)
        self.assertEqual(meta["localizations"], {"ja": {"name": "日本語"}})

    def test_skips_malformed_symlinked_and_oversized_locale_files_without_failing_release(self):
        with tempfile.TemporaryDirectory() as temp:
            repo = Path(temp)
            _init_repo(repo)
            loc_dir = repo / "locales"
            loc_dir.mkdir()
            manifest = {
                "id": "example.safety",
                "version": "2.0.0",
                "name": {"key": "plugin.name", "fallback": "Fallback"},
                "description": {"key": "plugin.description", "fallback": "Fallback desc"},
            }
            (repo / "manifest.json").write_text(json.dumps(manifest), encoding="utf-8")
            (loc_dir / "en.json").write_text(
                json.dumps({"plugin.name": "Safe EN", "plugin.description": "Safe EN desc"}),
                encoding="utf-8",
            )
            os.symlink("../manifest.json", loc_dir / "zh-Hans.json")
            (loc_dir / "fr.json").write_text("{invalid json", encoding="utf-8")
            (loc_dir / "de.json").write_text('["array"]', encoding="utf-8")
            (loc_dir / "es.json").write_text(
                json.dumps({"plugin.name": 123, "plugin.description": "Valid"}),
                encoding="utf-8",
            )
            (loc_dir / "it.json").write_text(
                json.dumps({"plugin.name": "Bad\u0007Name"}),
                encoding="utf-8",
            )
            (loc_dir / "ru.json").write_text(
                json.dumps({"plugin.name": "Russian", "plugin.description": "x" * (256 * 1024)}),
                encoding="utf-8",
            )
            sha = _commit_all(repo, day=12)

            stderr = io.StringIO()
            with contextlib.redirect_stderr(stderr):
                meta = package_metadata(repo, sha, "", "example.safety")

            self.assertEqual(meta["version"], "2.0.0")
            self.assertEqual(meta["updatedAt"], "2026-11-13")
            self.assertEqual(meta["commitSha"], sha)
            self.assertEqual(meta["defaultLocale"], "en")
            self.assertEqual(
                meta["localizations"],
                {
                    "en": {"name": "Safe EN", "description": "Safe EN desc"},
                    "es": {"description": "Valid"},
                },
            )
            warnings = stderr.getvalue()
            for skipped in ("zh-Hans.json", "fr.json", "de.json", "es.json", "it.json", "ru.json"):
                self.assertIn(skipped, warnings)

    def test_merges_overrides_with_field_level_priority_and_32_locale_cap(self):
        entry = {
            "id": "dev.maxlec.zhihu",
            "name": "知乎",
            "description": "顶层描述",
            "defaultLocale": "ja",
            "localizations": {
                "zh-Hans": {"name": "知乎", "description": "旧描述"},
            },
        }
        override = {
            "defaultLocale": "zh-hans",
            "localizations": {
                "zh-hans": {"description": "新描述"},
                "en": {"name": "Zhihu", "description": "English desc"},
            },
        }
        apply_overrides_to_entry(entry, override)
        self.assertEqual(entry["name"], "知乎")
        self.assertEqual(entry["description"], "顶层描述")
        self.assertEqual(entry["defaultLocale"], "zh-hans")
        self.assertEqual(list(entry["localizations"].keys()), ["en", "zh-hans"])
        self.assertEqual(
            entry["localizations"],
            {
                "en": {"name": "Zhihu", "description": "English desc"},
                "zh-hans": {"name": "知乎", "description": "新描述"},
            },
        )

        # 32-locale cap reserves override slots first and drops excess synced locales with a warning
        synced_locs = {f"en-{i:02d}": {"name": f"Locale {i:02d}"} for i in range(1, 33)}
        capped_entry = {"id": "example.cap", "name": "Cap", "description": "Desc", "localizations": synced_locs}
        cap_override = {
            "localizations": {
                "zz-a": {"name": "Override A"},
                "zz-b": {"name": "Override B"},
            }
        }
        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr):
            apply_overrides_to_entry(capped_entry, cap_override)
        result_locs = capped_entry["localizations"]
        self.assertEqual(len(result_locs), 32)
        self.assertIn("zz-a", result_locs)
        self.assertIn("zz-b", result_locs)
        expected_keys = [f"en-{i:02d}" for i in range(1, 31)] + ["zz-a", "zz-b"]
        self.assertEqual(list(result_locs.keys()), expected_keys)
        self.assertIn("en-31", stderr.getvalue())
        self.assertIn("en-32", stderr.getvalue())

    def test_rejects_invalid_overrides_file(self):
        known = ["dev.maxlec.zhihu"]
        invalid_payloads = [
            ("wrong schemaVersion", {"schemaVersion": 2, "plugins": {}}),
            ("bool schemaVersion", {"schemaVersion": True, "plugins": {}}),
            ("unknown pluginId", {"schemaVersion": 1, "plugins": {"unknown.plugin": {}}}),
            (
                "invalid locale tag",
                {"schemaVersion": 1, "plugins": {"dev.maxlec.zhihu": {"localizations": {"en_US": {"name": "Ok"}}}}},
            ),
            (
                "duplicate case-insensitive locale keys",
                {
                    "schemaVersion": 1,
                    "plugins": {
                        "dev.maxlec.zhihu": {
                            "localizations": {
                                "zh-Hans": {"name": "知乎"},
                                "zh-hans": {"name": "知乎"},
                            }
                        }
                    },
                },
            ),
            (
                "over 32 locales",
                {
                    "schemaVersion": 1,
                    "plugins": {
                        "dev.maxlec.zhihu": {
                            "localizations": {f"en-{i:02d}": {"name": f"N{i}"} for i in range(1, 34)}
                        }
                    },
                },
            ),
            (
                "unknown localization field",
                {
                    "schemaVersion": 1,
                    "plugins": {"dev.maxlec.zhihu": {"localizations": {"en": {"name": "Ok", "extra": "Bad"}}}},
                },
            ),
            (
                "empty localization object",
                {"schemaVersion": 1, "plugins": {"dev.maxlec.zhihu": {"localizations": {"en": {}}}}},
            ),
            (
                "blank name",
                {"schemaVersion": 1, "plugins": {"dev.maxlec.zhihu": {"localizations": {"en": {"name": "   "}}}}},
            ),
            (
                "over-128 name",
                {"schemaVersion": 1, "plugins": {"dev.maxlec.zhihu": {"localizations": {"en": {"name": "a" * 129}}}}},
            ),
            (
                "control-char name",
                {
                    "schemaVersion": 1,
                    "plugins": {"dev.maxlec.zhihu": {"localizations": {"en": {"name": "Bad\nName"}}}},
                },
            ),
            (
                "blank description",
                {
                    "schemaVersion": 1,
                    "plugins": {"dev.maxlec.zhihu": {"localizations": {"en": {"description": "  "}}}},
                },
            ),
            (
                "over-4096 description",
                {
                    "schemaVersion": 1,
                    "plugins": {"dev.maxlec.zhihu": {"localizations": {"en": {"description": "d" * 4097}}}},
                },
            ),
            (
                "invalid defaultLocale",
                {"schemaVersion": 1, "plugins": {"dev.maxlec.zhihu": {"defaultLocale": "zh_CN"}}},
            ),
        ]
        with tempfile.TemporaryDirectory() as temp:
            for label, payload in invalid_payloads:
                with self.subTest(label=label):
                    path = Path(temp) / "overrides.json"
                    path.write_text(json.dumps(payload), encoding="utf-8")
                    with self.assertRaises(ValueError):
                        load_overrides(path, known)

    def test_failed_refresh_preserves_synced_fields_and_reapplies_local_overrides(self):
        repo_url = "https://github.com/owner/repo"
        overrides = {
            "plugin": {
                "localizations": {
                    "en": {"name": "English Name", "description": "English Desc"},
                    "zh-Hans": {"description": "覆盖描述"},
                }
            }
        }

        # use_published_fallback=True
        published_catalog = {
            "plugins": [
                {
                    "id": "plugin",
                    "repository": repo_url,
                    "version": "1.1.0",
                    "updatedAt": "2026-12-01",
                    "commitSha": "b" * 40,
                    "defaultLocale": "zh-Hans",
                    "localizations": {
                        "zh-Hans": {"name": "发布名", "description": "发布描述"},
                        "ja": {"name": "日本語"},
                    },
                }
            ]
        }
        entry_pub = {
            "id": "plugin",
            "name": "顶层名",
            "description": "顶层描述",
            "repository": repo_url,
            "version": "1.0.0",
            "updatedAt": "2026-11-01",
            "commitSha": "a" * 40,
        }
        with patch("update_plugin_catalog.fetch_snapshot", side_effect=OSError("offline")), \
             patch("update_plugin_catalog.urlopen", return_value=io.BytesIO(json.dumps(published_catalog).encode())), \
             patch("sys.stderr"):
            failed = refresh({"plugins": [entry_pub]}, use_published_fallback=True, overrides=overrides)
        self.assertEqual(failed, ["plugin"])

        # Malformed non-dict localizations in published fallback must not crash refresh
        malformed_published = {
            "plugins": [
                {
                    "id": "plugin",
                    "repository": repo_url,
                    "version": "1.2.0",
                    "updatedAt": "2026-12-02",
                    "commitSha": "d" * 40,
                    "defaultLocale": 123,
                    "localizations": ["not", "a", "dict"],
                }
            ]
        }
        entry_malformed = {
            "id": "plugin",
            "name": "顶层名",
            "description": "顶层描述",
            "repository": repo_url,
            "version": "1.0.0",
            "updatedAt": "2026-11-01",
            "commitSha": "a" * 40,
        }
        with patch("update_plugin_catalog.fetch_snapshot", side_effect=OSError("offline")), \
             patch("update_plugin_catalog.urlopen", return_value=io.BytesIO(json.dumps(malformed_published).encode())), \
             patch("sys.stderr"):
            failed_malformed = refresh({"plugins": [entry_malformed]}, use_published_fallback=True, overrides=overrides)
        self.assertEqual(failed_malformed, ["plugin"])
        self.assertEqual(entry_malformed["version"], "1.2.0")
        self.assertNotIn("defaultLocale", entry_malformed)
        self.assertEqual(entry_malformed["localizations"], overrides["plugin"]["localizations"])
        self.assertEqual(entry_pub["version"], "1.1.0")
        self.assertEqual(entry_pub["updatedAt"], "2026-12-01")
        self.assertEqual(entry_pub["commitSha"], "b" * 40)
        self.assertEqual(entry_pub["defaultLocale"], "zh-Hans")
        self.assertEqual(
            entry_pub["localizations"],
            {
                "en": {"name": "English Name", "description": "English Desc"},
                "ja": {"name": "日本語"},
                "zh-Hans": {"name": "发布名", "description": "覆盖描述"},
            },
        )

        # use_published_fallback=False via CLI --overrides
        seed = {
            "id": "plugin",
            "name": "顶层名",
            "description": "顶层描述",
            "repository": repo_url,
            "version": "2.0.0",
            "updatedAt": "2026-12-10",
            "commitSha": "c" * 40,
            "defaultLocale": "zh-Hans",
            "localizations": {
                "zh-Hans": {"name": "签入名", "description": "签入描述"},
            },
        }
        with tempfile.TemporaryDirectory() as temp:
            index = Path(temp) / "index.json"
            overrides_path = Path(temp) / "overrides.json"
            index.write_text(json.dumps({"schemaVersion": 1, "plugins": [seed]}, ensure_ascii=False), encoding="utf-8")
            overrides_path.write_text(
                json.dumps({"schemaVersion": 1, "plugins": overrides}, ensure_ascii=False),
                encoding="utf-8",
            )
            with patch("update_plugin_catalog.fetch_snapshot", side_effect=OSError("offline")), \
                 patch("sys.stderr"):
                code = main(["--no-published-fallback", "--overrides", str(overrides_path), str(index)])
            self.assertEqual(code, 0)
            written = json.loads(index.read_text(encoding="utf-8"))["plugins"][0]
            self.assertEqual(written["version"], "2.0.0")
            self.assertEqual(written["updatedAt"], "2026-12-10")
            self.assertEqual(written["commitSha"], "c" * 40)
            self.assertEqual(written["defaultLocale"], "zh-Hans")
            self.assertEqual(
                written["localizations"],
                {
                    "en": {"name": "English Name", "description": "English Desc"},
                    "zh-Hans": {"name": "签入名", "description": "覆盖描述"},
                },
            )

    def test_checked_in_overrides_file_is_valid_for_checked_in_catalog(self):
        repo_root = Path(__file__).resolve().parents[2]
        catalog = json.loads((repo_root / "docs" / "plugins" / "index.json").read_text(encoding="utf-8"))
        known_ids = [entry["id"] for entry in catalog["plugins"]]
        overrides = load_overrides(repo_root / ".github" / "plugin-catalog-overrides.json", known_ids)
        self.assertIsInstance(overrides, dict)
        self.assertTrue(set(overrides.keys()).issubset(set(known_ids)))

    def test_main_rejects_catalog_exceeding_one_mib(self):
        seed = {
            "id": "plugin",
            "name": "Plugin",
            "description": "x" * (1024 * 1024),
            "repository": "https://github.com/owner/repo",
            "version": "1.0.0",
            "updatedAt": "2026-12-01",
            "commitSha": "a" * 40,
        }
        with tempfile.TemporaryDirectory() as temp:
            index = Path(temp) / "index.json"
            original = json.dumps({"schemaVersion": 1, "plugins": [seed]}, indent=2) + "\n"
            index.write_text(original, encoding="utf-8")
            with patch("update_plugin_catalog.fetch_snapshot", side_effect=OSError("offline")), \
                 patch("sys.stderr"):
                with self.assertRaises(ValueError):
                    main(["--no-published-fallback", str(index)])
            self.assertEqual(index.read_text(encoding="utf-8"), original)


if __name__ == "__main__":
    unittest.main()
