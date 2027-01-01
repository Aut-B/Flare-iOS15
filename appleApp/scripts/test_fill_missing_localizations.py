#!/usr/bin/env python3
"""Unit and integration tests for fill_missing_localizations.py."""

import os
import plistlib
import stat
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPT_DIR.parent.parent
sys.path.insert(0, str(SCRIPT_DIR))

from fill_missing_localizations import (  # noqa: E402
    fill_missing_localizations,
    load_strings_plist,
)


def write_bplist(path: Path, data: dict, mode: int = 0o644) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("wb") as handle:
        plistlib.dump(data, handle, fmt=plistlib.FMT_BINARY)
    os.chmod(path, mode)


class FillMissingLocalizationsTests(unittest.TestCase):
    def test_fills_missing_keys_preserves_translations_and_permissions(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            res = Path(tmp)
            write_bplist(
                res / "en.lproj" / "Localizable.strings",
                {
                    "appearance_theme": "Theme",
                    "appearance_post_line_spacing": "Post Line Spacing",
                    "empty_key": "",
                    "format_key %@": "Hello %@",
                },
            )
            zh_path = res / "zh-Hant.lproj" / "Localizable.strings"
            write_bplist(
                zh_path,
                {
                    "appearance_theme": "主題",
                    "empty_key": "",
                    "extra_zh_only": "額外",
                },
                mode=0o644,
            )
            write_bplist(
                res / "Base.lproj" / "Localizable.strings",
                {"appearance_theme": "BaseTheme"},
            )
            # Language without Localizable.strings should not get one created
            (res / "fr.lproj").mkdir()

            updated, filled = fill_missing_localizations(res)
            self.assertEqual(updated, 1)
            self.assertEqual(filled, 2)

            zh_hant = load_strings_plist(zh_path)
            self.assertEqual(
                zh_hant,
                {
                    "appearance_theme": "主題",
                    "appearance_post_line_spacing": "Post Line Spacing",
                    "empty_key": "",
                    "format_key %@": "Hello %@",
                    "extra_zh_only": "額外",
                },
            )
            # Output stays binary plist with original 0644 permissions preserved
            self.assertTrue(zh_path.read_bytes().startswith(b"bplist00"))
            self.assertEqual(stat.S_IMODE(zh_path.stat().st_mode), 0o644)
            # Base.lproj and fr.lproj untouched
            self.assertEqual(
                load_strings_plist(res / "Base.lproj" / "Localizable.strings"),
                {"appearance_theme": "BaseTheme"},
            )
            self.assertFalse((res / "fr.lproj" / "Localizable.strings").exists())

            # Second run is idempotent and does not rewrite unchanged files
            mtime_before = os.stat(zh_path).st_mtime_ns
            updated_2, filled_2 = fill_missing_localizations(res)
            mtime_after = os.stat(zh_path).st_mtime_ns
            self.assertEqual((updated_2, filled_2), (0, 0))
            self.assertEqual(mtime_before, mtime_after)

    def test_supports_openstep_text_strings_format(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            res = Path(tmp)
            (res / "en.lproj").mkdir()
            (res / "zh-Hant.lproj").mkdir()
            (res / "en.lproj" / "Localizable.strings").write_text(
                '"a" = "Alpha";\n"b" = "Beta";\n',
                encoding="utf-8",
            )
            (res / "zh-Hant.lproj" / "Localizable.strings").write_text(
                '"a" = "甲";\n',
                encoding="utf-8",
            )

            updated, filled = fill_missing_localizations(res)
            self.assertEqual((updated, filled), (1, 1))
            zh_hant = load_strings_plist(res / "zh-Hant.lproj" / "Localizable.strings")
            self.assertEqual(zh_hant, {"a": "甲", "b": "Beta"})

    def test_supports_macos_utf16le_xml_plist_with_utf8_declaration(self) -> None:
        """macOS Xcode builds emit UTF-16LE XML plists declaring encoding='UTF-8'."""
        with tempfile.TemporaryDirectory() as tmp:
            res = Path(tmp)
            (res / "en.lproj").mkdir()
            (res / "zh-Hant.lproj").mkdir()

            en_xml = plistlib.dumps({"a": "Alpha", "b": "Beta"}, fmt=plistlib.FMT_XML).decode("utf-8")
            zh_xml = plistlib.dumps({"a": "甲"}, fmt=plistlib.FMT_XML).decode("utf-8")
            # Encode as UTF-16LE with BOM while keeping the XML header's encoding="UTF-8"
            (res / "en.lproj" / "Localizable.strings").write_bytes(en_xml.encode("utf-16"))
            zh_path = res / "zh-Hant.lproj" / "Localizable.strings"
            zh_path.write_bytes(zh_xml.encode("utf-16"))
            os.chmod(zh_path, 0o644)

            updated, filled = fill_missing_localizations(res)
            self.assertEqual((updated, filled), (1, 1))
            zh_hant = load_strings_plist(zh_path)
            self.assertEqual(zh_hant, {"a": "甲", "b": "Beta"})
            self.assertEqual(stat.S_IMODE(zh_path.stat().st_mode), 0o644)

    def test_fills_missing_stringsdict_entries_including_missing_file_and_dual_keys(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            res = Path(tmp)
            write_bplist(
                res / "en.lproj" / "Localizable.strings",
                {"k": "Val", "plural_dual": "%d items"},
            )
            write_bplist(
                res / "en.lproj" / "Localizable.stringsdict",
                {
                    "plural_missing": {"NSStringLocalizedFormatKey": "%#@items@"},
                    "plural_dual": {"NSStringLocalizedFormatKey": "%#@dual@"},
                    "plural_in_strings": {"NSStringLocalizedFormatKey": "%#@count@"},
                },
            )
            # zh-Hant has both .strings and .stringsdict
            write_bplist(
                res / "zh-Hant.lproj" / "Localizable.strings",
                {"k": "值", "plural_in_strings": "%d 項"},
            )
            write_bplist(
                res / "zh-Hant.lproj" / "Localizable.stringsdict",
                {"existing_plural": {"NSStringLocalizedFormatKey": "%#@x@"}},
            )
            # ja has .strings but NO .stringsdict yet
            write_bplist(
                res / "ja.lproj" / "Localizable.strings",
                {"k": "値"},
            )

            updated, filled = fill_missing_localizations(res)
            # zh-Hant: +1 strings (plural_dual), +2 stringsdict (plural_missing, plural_dual)
            # ja: +1 strings (plural_dual), +3 stringsdict (all 3 created in new file)
            self.assertEqual((updated, filled), (2, 7))

            zh_dict = load_strings_plist(res / "zh-Hant.lproj" / "Localizable.stringsdict")
            self.assertIn("plural_missing", zh_dict)
            self.assertIn("plural_dual", zh_dict)
            self.assertIn("existing_plural", zh_dict)
            self.assertNotIn("plural_in_strings", zh_dict)

            ja_dict_path = res / "ja.lproj" / "Localizable.stringsdict"
            self.assertTrue(ja_dict_path.is_file())
            self.assertEqual(stat.S_IMODE(ja_dict_path.stat().st_mode), 0o644)
            ja_dict = load_strings_plist(ja_dict_path)
            self.assertEqual(
                set(ja_dict.keys()),
                {"plural_missing", "plural_dual", "plural_in_strings"},
            )

    def test_raises_when_source_table_missing(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            with self.assertRaises(FileNotFoundError):
                fill_missing_localizations(Path(tmp))

    def test_compiled_project_xcstrings_fills_zh_hant_line_spacing(self) -> None:
        xcstrings = REPO_ROOT / "appleApp" / "Shared" / "FlareAppleResource" / "Resources" / "Localizable.xcstrings"
        self.assertTrue(xcstrings.is_file())
        with tempfile.TemporaryDirectory() as tmp:
            out_dir = Path(tmp)
            subprocess.run(
                [
                    "xcrun",
                    "xcstringstool",
                    "compile",
                    str(xcstrings),
                    "--output-directory",
                    str(out_dir),
                ],
                check=True,
            )
            en_before = load_strings_plist(out_dir / "en.lproj" / "Localizable.strings")
            zh_before = load_strings_plist(out_dir / "zh-Hant.lproj" / "Localizable.strings")
            self.assertIn("appearance_post_line_spacing", en_before)

            fill_missing_localizations(out_dir)

            # Every compiled lproj now covers 100% of en.lproj keys
            for lproj in sorted(out_dir.glob("*.lproj")):
                table = lproj / "Localizable.strings"
                if not table.is_file() or lproj.stem in ("en", "Base"):
                    continue
                entries = load_strings_plist(table)
                missing = set(en_before.keys()) - set(entries.keys())
                self.assertEqual(missing, set(), f"{lproj.name} still missing keys: {missing}")

            zh_after = load_strings_plist(out_dir / "zh-Hant.lproj" / "Localizable.strings")
            self.assertEqual(
                zh_after["appearance_post_line_spacing"],
                zh_before.get("appearance_post_line_spacing", en_before["appearance_post_line_spacing"]),
            )
            self.assertEqual(zh_after["appearance_theme"], zh_before["appearance_theme"])


if __name__ == "__main__":
    unittest.main()
