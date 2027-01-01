from __future__ import annotations

import os
import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
DESIGN_MD = REPO_ROOT / ".docs" / "DESIGN.md"
QA_CHECKLIST_MD = REPO_ROOT / ".docs" / "standards" / "UI_QA_CHECKLIST.md"
TOKENS_CSS = REPO_ROOT / "desktop" / "src" / "styles" / "tokens.css"
LAYOUT_CSS = REPO_ROOT / "desktop" / "src" / "styles" / "layout.css"
COMPONENTS_CSS = REPO_ROOT / "desktop" / "src" / "styles" / "components.css"
INDEX_HTML = REPO_ROOT / "desktop" / "index.html"
MAIN_JS = REPO_ROOT / "desktop" / "src" / "main.js"
TAURI_CONF_JSON = REPO_ROOT / "desktop" / "src-tauri" / "tauri.conf.json"
AUDIO_PLAYER_JS = REPO_ROOT / "desktop" / "src" / "components" / "audio_player.js"
WAVEFORM_JS = REPO_ROOT / "desktop" / "src" / "core" / "waveform.js"
ACTIVITY_MAIN_XML = (
    REPO_ROOT / "android" / "app" / "src" / "main" / "res" / "layout" / "activity_main.xml"
)
ACTIVITY_DASHBOARD_XML = (
    REPO_ROOT / "android" / "app" / "src" / "main" / "res" / "layout" / "activity_dashboard.xml"
)
ANDROID_COLORS_XML = (
    REPO_ROOT / "android" / "app" / "src" / "main" / "res" / "values" / "colors.xml"
)
ANDROID_THEMES_XML = (
    REPO_ROOT / "android" / "app" / "src" / "main" / "res" / "values" / "themes.xml"
)
ANDROID_MAIN_JAVA = (
    REPO_ROOT / "android" / "app" / "src" / "main" / "java"
)
ANDROID_DIALOG_HELPER_JAVA = (
    ANDROID_MAIN_JAVA / "com" / "audio" / "lifelog" / "ui" / "LifelogDialogs.java"
)
ANDROID_DROPDOWN_ADAPTER_JAVA = (
    ANDROID_MAIN_JAVA / "com" / "audio" / "lifelog" / "ui" / "LifelogDropdownAdapter.java"
)
ANDROID_DROPDOWN_XML = (
    REPO_ROOT / "android" / "app" / "src" / "main" / "res" / "layout" / "item_lifelog_dropdown.xml"
)
ANDROID_TRIGGER_DIALOG_XML = (
    REPO_ROOT / "android" / "app" / "src" / "main" / "res" / "layout" / "dialog_trigger_test.xml"
)
AUDIT_DASHBOARD_JAVA = (
    REPO_ROOT
    / "android"
    / "app"
    / "src"
    / "main"
    / "java"
    / "com"
    / "audio"
    / "lifelog"
    / "dashboard"
    / "AuditDashboardActivity.java"
)
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"


def _parse_hex_tokens(css: str) -> dict[str, str]:
    return {
        name: value.lower()
        for name, value in re.findall(r"(--[a-z0-9-]+)\s*:\s*(#[0-9a-fA-F]{6})\s*;", css)
    }


def _relative_luminance(hex_color: str) -> float:
    h = hex_color.lstrip("#")
    channels = [int(h[i : i + 2], 16) / 255.0 for i in (0, 2, 4)]
    linear = [c / 12.92 if c <= 0.03928 else ((c + 0.055) / 1.055) ** 2.4 for c in channels]
    return 0.2126 * linear[0] + 0.7152 * linear[1] + 0.0722 * linear[2]


def _contrast_ratio(fg: str, bg: str) -> float:
    l1 = _relative_luminance(fg)
    l2 = _relative_luminance(bg)
    lighter, darker = max(l1, l2), min(l1, l2)
    return (lighter + 0.05) / (darker + 0.05)


class UiQaGateTest(unittest.TestCase):
    def test_design_and_qa_checklist_track_playback_waveform_and_gaps(self) -> None:
        self.assertTrue(DESIGN_MD.is_file(), "Missing .docs/DESIGN.md")
        self.assertTrue(QA_CHECKLIST_MD.is_file(), "Missing .docs/standards/UI_QA_CHECKLIST.md")

        design = DESIGN_MD.read_text(encoding="utf-8")
        checklist = QA_CHECKLIST_MD.read_text(encoding="utf-8")

        self.assertIn("UI_QA_CHECKLIST.md", design)
        for keyword in (
            "Audio Playback",
            "Voice Waveform",
            "UX-AUD-01",
            "UX-AUD-02",
            "UX-FLO-02",
            "UX-FLO-09",
            "UX-VIS-01",
            "UX-A11Y-01",
            "NOT EXECUTED (OS/hardware gap)",
        ):
            self.assertIn(keyword, checklist, f"UI QA checklist missing {keyword}")

    def test_desktop_color_tokens_meet_wcag_aa_contrast(self) -> None:
        tokens = _parse_hex_tokens(TOKENS_CSS.read_text(encoding="utf-8"))
        for bg_key in ("--canvas", "--sidebar", "--selected"):
            self.assertIn(bg_key, tokens)
            for fg_key in ("--ink", "--ink-2", "--live", "--amber", "--ok"):
                self.assertIn(fg_key, tokens)
                ratio = _contrast_ratio(tokens[fg_key], tokens[bg_key])
                self.assertGreaterEqual(
                    ratio,
                    4.5,
                    f"Contrast {fg_key} ({tokens[fg_key]}) on {bg_key} ({tokens[bg_key]}) "
                    f"is {ratio:.2f}:1 (< 4.5:1 WCAG AA)",
                )

    def test_desktop_anti_slop_and_accessibility_css_contract(self) -> None:
        all_css = "\n".join(p.read_text(encoding="utf-8") for p in (TOKENS_CSS, LAYOUT_CSS, COMPONENTS_CSS))
        self.assertNotIn("backdrop-filter", all_css, "Glassmorphism backdrop-filter violates DESIGN.md")
        self.assertNotIn("radial-gradient", all_css, "Dot-grid/glow radial-gradient violates DESIGN.md")
        self.assertIn(":focus-visible", all_css, "Missing :focus-visible keyboard ring")
        self.assertIn("prefers-reduced-motion", all_css, "Missing prefers-reduced-motion guard")
        self.assertIn("68ch", all_css, "Reading measure must stay capped at 68ch")

        max_shell_lines = int(os.environ.get("UI_QA_MAX_SHELL_LINES", "300"))
        if max_shell_lines <= 0:
            raise ValueError(f"UI_QA_MAX_SHELL_LINES must be positive, got {max_shell_lines}")
        for label, path in (("main.js", MAIN_JS), ("index.html", INDEX_HTML)):
            line_count = len(path.read_text(encoding="utf-8").splitlines())
            self.assertLessEqual(
                line_count,
                max_shell_lines,
                f"{label} has {line_count} lines (limit {max_shell_lines}; "
                "split logic into modules or override via UI_QA_MAX_SHELL_LINES)",
            )

        max_bundle_bytes = int(os.environ.get("UI_QA_MAX_DESKTOP_SRC_BYTES", str(256 * 1024)))
        if max_bundle_bytes <= 0:
            raise ValueError(
                f"UI_QA_MAX_DESKTOP_SRC_BYTES must be positive, got {max_bundle_bytes}"
            )
        src_files = [INDEX_HTML, *sorted((REPO_ROOT / "desktop" / "src").rglob("*"))]
        total_bytes = sum(
            p.stat().st_size for p in src_files if p.is_file() and p.suffix in {".html", ".js", ".css"}
        )
        self.assertLessEqual(
            total_bytes,
            max_bundle_bytes,
            f"Desktop source bundle is {total_bytes} bytes (budget {max_bundle_bytes}; "
            "trim bloat or override via UI_QA_MAX_DESKTOP_SRC_BYTES)",
        )

    def test_desktop_index_shell_has_semantic_landmarks(self) -> None:
        html = INDEX_HTML.read_text(encoding="utf-8")
        for marker in (
            'role="alert"',
            "<aside",
            "<section",
            "<main",
            "<dialog",
            'aria-label="Primary navigation"',
            'aria-label="Recordings"',
            'aria-label="Notes and transcript"',
            'aria-label="Settings"',
        ):
            self.assertIn(marker, html, f"index.html missing semantic landmark {marker}")

    def test_desktop_phone_connection_visual_contract(self) -> None:
        all_css = "\n".join(p.read_text(encoding="utf-8") for p in (TOKENS_CSS, LAYOUT_CSS, COMPONENTS_CSS))
        for marker in (
            '.sidebar-status[data-connection-state="connected"]',
            '.sidebar-status[data-connection-state="transferring"]',
            '.sidebar-status[data-connection-state="waiting"]',
            '.sidebar-status[data-connection-state="offline"]',
            '.sidebar-status[data-connection-state="error"]',
            ".connection-glyph.is-solid-ring",
            ".connection-glyph.is-pulse-ring",
            ".connection-glyph.is-dashed-ring",
            ".connection-glyph.is-slashed-ring",
            ".connection-glyph.is-alert-mark",
            ".connection-glyph.is-local-square",
            ".sidebar-status.is-pulsing .connection-glyph.is-pulse-ring::after",
        ):
            self.assertIn(marker, all_css, f"Desktop CSS missing connection visual selector {marker}")

        tokens = _parse_hex_tokens(TOKENS_CSS.read_text(encoding="utf-8"))
        for bg_key in ("--surface", "--live-bg"):
            self.assertIn(bg_key, tokens)
            ratio = _contrast_ratio(
                tokens["--live" if bg_key == "--live-bg" else "--ink-2"], tokens[bg_key]
            )
            self.assertGreaterEqual(ratio, 4.5, f"Contrast on {bg_key} is {ratio:.2f}:1 (< 4.5:1)")

        checklist = QA_CHECKLIST_MD.read_text(encoding="utf-8")
        self.assertIn("UX-CON-01", checklist)

    def test_desktop_audio_playback_csp_and_a11y_contract(self) -> None:
        tauri_conf = TAURI_CONF_JSON.read_text(encoding="utf-8")
        self.assertIn(
            "media-src 'self' blob:;",
            tauri_conf,
            "tauri.conf.json CSP must allow media-src 'self' blob: for inline audio playback",
        )
        self.assertTrue(AUDIO_PLAYER_JS.is_file(), "Missing desktop/src/components/audio_player.js")
        self.assertTrue(WAVEFORM_JS.is_file(), "Missing desktop/src/core/waveform.js")
        player_src = AUDIO_PLAYER_JS.read_text(encoding="utf-8")
        for marker in (
            'role", "slider"',
            'role", "status"',
            'aria-live", "polite"',
            'role", "alert"',
            "aria-pressed",
            "revokeObjectURL",
        ):
            self.assertIn(marker, player_src, f"audio_player.js missing {marker}")

    def test_android_main_layout_preserves_ids_plain_labels_and_a11y(self) -> None:
        xml_text = ACTIVITY_MAIN_XML.read_text(encoding="utf-8")
        self.assertNotIn(
            "GlyphMatrixView",
            xml_text,
            "activity_main.xml must not simulate the rear Glyph Matrix on screen (#112)",
        )
        self.assertNotIn(
            "GlyphBarView",
            xml_text,
            "activity_main.xml must not simulate the rear Glyph Bar on screen (#112)",
        )
        root = ET.parse(ACTIVITY_MAIN_XML).getroot()
        ids = {
            el.attrib[f"{ANDROID_NS}id"].split("/")[-1]
            for el in root.iter()
            if f"{ANDROID_NS}id" in el.attrib
        }
        required_ids = {
            "privacy_trust_badge",
            "status_dot",
            "status_text",
            "mode_caption",
            "workstation_link_row",
            "workstation_link_dot",
            "workstation_link_text",
            "condition_checklist_card",
            "check_wifi_status",
            "check_motion_status",
            "check_posture_status",
            "check_stillness_status",
            "arm_button",
            "stop_button",
            "dashboard_button",
            "event_log_button",
            "settings_button",
        }
        missing = required_ids - ids
        self.assertFalse(missing, f"activity_main.xml dropped required IDs: {sorted(missing)}")

        for removed_id in ("glyph_matrix", "glyph_bar"):
            self.assertNotIn(
                removed_id,
                ids,
                f"activity_main.xml must remove simulated LED view id '{removed_id}' (#112)",
            )

        texts = [
            el.attrib[f"{ANDROID_NS}text"]
            for el in root.iter()
            if f"{ANDROID_NS}text" in el.attrib
        ]
        for label in ("Wi-Fi", "Motion", "Desk", "Still", "Private", "Mic"):
            self.assertTrue(
                any(t == label or t.startswith(f"{label}: ") for t in texts),
                f"Missing plain-English checklist label: {label} (got {texts})",
            )
        for jargon in ("WF", "MO", "PO", "ST", "PR"):
            self.assertNotIn(jargon, texts, f"Cryptic abbreviation leaked into activity_main.xml: {jargon}")

        link_text = next(
            el
            for el in root.iter()
            if el.attrib.get(f"{ANDROID_NS}id", "").endswith("/workstation_link_text")
        )
        self.assertEqual(
            link_text.attrib.get(f"{ANDROID_NS}accessibilityLiveRegion"),
            "polite",
            "workstation_link_text must announce laptop link changes politely",
        )
        status_dot = next(
            el
            for el in root.iter()
            if el.attrib.get(f"{ANDROID_NS}id", "").endswith("/status_dot")
        )
        self.assertEqual(
            status_dot.attrib.get(f"{ANDROID_NS}importantForAccessibility"),
            "no",
            "Decorative status_dot must be hidden from TalkBack",
        )

    def test_android_colors_meet_wcag_aa_contrast(self) -> None:
        root = ET.parse(ANDROID_COLORS_XML).getroot()
        colors = {
            el.attrib["name"]: el.text.strip().lower()
            for el in root.findall("color")
            if el.text and el.text.strip().startswith("#")
        }
        for bg_key in ("lifelog_canvas", "lifelog_surface_card", "lifelog_surface_elevated"):
            self.assertIn(bg_key, colors)
            for fg_key in (
                "lifelog_ink_primary",
                "lifelog_ink_secondary",
                "lifelog_accent_recording",
                "lifelog_accent_armed",
                "lifelog_accent_synced",
            ):
                self.assertIn(fg_key, colors)
                ratio = _contrast_ratio(colors[fg_key], colors[bg_key])
                self.assertGreaterEqual(
                    ratio,
                    4.5,
                    f"Android contrast {fg_key} ({colors[fg_key]}) on {bg_key} ({colors[bg_key]}) "
                    f"is {ratio:.2f}:1 (< 4.5:1 WCAG AA)",
                )

    def test_android_transient_surfaces_use_monochrome_canvas_not_material_lavender(self) -> None:
        root = ET.parse(ANDROID_THEMES_XML).getroot()
        styles: dict[str, dict[str, str]] = {}
        for style in root.findall("style"):
            items = {
                item.attrib["name"]: (item.text or "").strip()
                for item in style.findall("item")
                if "name" in item.attrib
            }
            if "parent" in style.attrib:
                items["$parent"] = style.attrib["parent"]
            styles[style.attrib.get("name", "")] = items

        for theme_name in ("Theme.Lifelog", "ThemeOverlay.Lifelog.Dialog"):
            items = styles.get(theme_name, {})
            for token in (
                "colorSurfaceBright",
                "colorSurfaceContainerLowest",
                "colorSurfaceContainerLow",
                "colorSurfaceContainer",
                "colorSurfaceContainerHigh",
                "colorSurfaceContainerHighest",
            ):
                self.assertEqual(
                    items.get(token),
                    "@color/lifelog_canvas",
                    f"{theme_name}.{token} must resolve to the monochrome canvas (#FFFFFF), "
                    "not a Material 3 lavender container token",
                )
            self.assertEqual(
                items.get("alertDialogStyle"),
                "@style/Widget.Lifelog.AlertDialog",
                f"{theme_name} must route MaterialAlertDialogBuilder through "
                "Widget.Lifelog.AlertDialog",
            )

        theme = styles.get("Theme.Lifelog", {})
        self.assertEqual(theme.get("popupMenuBackground"), "@drawable/bg_popup_surface")
        self.assertEqual(theme.get("popupMenuStyle"), "@style/Widget.Lifelog.PopupMenu")
        self.assertEqual(
            theme.get("listPopupWindowStyle"),
            "@style/Widget.Lifelog.PopupMenu.ListPopupWindow",
        )

        dialog_style = styles.get("Widget.Lifelog.AlertDialog", {})
        self.assertEqual(dialog_style.get("$parent"), "MaterialAlertDialog.Material3")
        self.assertEqual(dialog_style.get("backgroundTint"), "@color/lifelog_canvas")
        self.assertNotIn(
            "backgroundTint",
            styles.get("ThemeOverlay.Lifelog.Dialog", {}),
            "Theme-overlay-level backgroundTint is ignored by MaterialAlertDialogBuilder; "
            "set backgroundTint on alertDialogStyle instead",
        )

        for style_name in (
            "Widget.Lifelog.PopupMenu",
            "Widget.Lifelog.PopupMenu.ListPopupWindow",
            "Widget.Lifelog.Spinner",
        ):
            self.assertEqual(
                styles.get(style_name, {}).get("android:popupBackground"),
                "@drawable/bg_popup_surface",
                f"{style_name} must use the monochrome popup surface drawable",
            )

    def test_android_dialogs_share_surface_helper_and_polished_dropdowns(self) -> None:
        self.assertTrue(ANDROID_DIALOG_HELPER_JAVA.is_file(), "Missing LifelogDialogs helper")
        helper = ANDROID_DIALOG_HELPER_JAVA.read_text(encoding="utf-8")
        for token in (
            "MaterialAlertDialogBuilder",
            "ThemeOverlay_Lifelog_Dialog",
            "lifelog_canvas",
            "lifelog_outline_strong",
            "setStroke",
        ):
            self.assertIn(token, helper, f"LifelogDialogs must enforce {token}")

        for java_file in sorted(ANDROID_MAIN_JAVA.rglob("*.java")):
            source = java_file.read_text(encoding="utf-8")
            if java_file != ANDROID_DIALOG_HELPER_JAVA:
                self.assertNotIn(
                    "new MaterialAlertDialogBuilder",
                    source,
                    f"{java_file.name} must use LifelogDialogs.builder so transient surfaces "
                    "cannot drift from the monochrome canvas",
                )

        trigger_xml = ANDROID_TRIGGER_DIALOG_XML.read_text(encoding="utf-8")
        trigger_root = ET.fromstring(trigger_xml)
        trigger_ids = {
            el.attrib[f"{ANDROID_NS}id"].split("/")[-1]
            for el in trigger_root.iter()
            if f"{ANDROID_NS}id" in el.attrib
        }
        required_trigger_ids = {
            "trigger_test_summary_dot",
            "trigger_test_summary",
            "trigger_test_subtitle",
            "trigger_test_posture_dot",
            "trigger_test_posture_value",
            "trigger_test_stillness_dot",
            "trigger_test_stillness_value",
            "trigger_test_progress",
            "trigger_test_conditions",
        }
        missing = required_trigger_ids - trigger_ids
        self.assertFalse(
            missing, f"dialog_trigger_test.xml missing live condition IDs: {sorted(missing)}"
        )
        for element_id in ("trigger_test_summary", "trigger_test_posture_value",
                           "trigger_test_stillness_value", "trigger_test_conditions"):
            element = next(
                el
                for el in trigger_root.iter()
                if el.attrib.get(f"{ANDROID_NS}id", "").endswith(f"/{element_id}")
            )
            self.assertEqual(
                element.attrib.get(f"{ANDROID_NS}accessibilityLiveRegion"),
                "polite",
                f"{element_id} must announce live readiness updates",
            )
        progress = next(
            el
            for el in trigger_root.iter()
            if el.attrib.get(f"{ANDROID_NS}id", "").endswith("/trigger_test_progress")
        )
        self.assertEqual(progress.attrib.get(f"{ANDROID_NS}importantForAccessibility"), "no")
        self.assertIn("bg_popup_surface", trigger_xml)
        self.assertIn("bg_dropdown_row", ANDROID_DROPDOWN_XML.read_text(encoding="utf-8"))

        self.assertTrue(ANDROID_DROPDOWN_ADAPTER_JAVA.is_file(), "Missing LifelogDropdownAdapter")
        adapter = ANDROID_DROPDOWN_ADAPTER_JAVA.read_text(encoding="utf-8")
        for token in (
            "getDropDownView",
            "getSelectedItemPosition",
            "dropdown_selected_check",
            "setActivated",
            "setContentDescription",
        ):
            self.assertIn(token, adapter, f"LifelogDropdownAdapter must use {token}")

        dropdown = ET.parse(ANDROID_DROPDOWN_XML).getroot()
        dropdown_text = ANDROID_DROPDOWN_XML.read_text(encoding="utf-8")
        self.assertIn("@android:id/text1", dropdown_text)
        self.assertIn("@+id/dropdown_selected_check", dropdown_text)
        self.assertIn("@+id/dropdown_divider", dropdown_text)
        self.assertEqual(dropdown.attrib.get(f"{ANDROID_NS}background"), "@drawable/bg_dropdown_row")

    def test_android_main_activity_has_six_semantic_condition_readiness_indicators(self) -> None:
        root = ET.parse(ACTIVITY_MAIN_XML).getroot()
        ns = "{http://schemas.android.com/apk/res/android}"
        ids = {
            elem.attrib.get(f"{ns}id", "").replace("@+id/", "")
            for elem in root.iter()
            if f"{ns}id" in elem.attrib
        }
        for key in ("wifi", "motion", "posture", "stillness", "private", "mic"):
            self.assertIn(f"check_{key}_row", ids, f"Missing condition row for {key}")
            self.assertIn(f"check_{key}_dot", ids, f"Missing semantic dot for {key}")
            self.assertIn(f"check_{key}_status", ids, f"Missing live readout for {key}")
        raw_xml = ACTIVITY_MAIN_XML.read_text(encoding="utf-8")
        self.assertNotIn("GlyphMatrixView", raw_xml)
        self.assertNotIn("GlyphBarView", raw_xml)

    def test_android_dashboard_has_waveform_and_calm_playback_state_contract(self) -> None:
        root = ET.parse(ACTIVITY_DASHBOARD_XML).getroot()
        by_id = {
            el.attrib[f"{ANDROID_NS}id"].split("/")[-1]: el
            for el in root.iter()
            if f"{ANDROID_NS}id" in el.attrib
        }
        required_ids = {
            "dashboard_status",
            "sync_now_button",
            "cleanup_now_button",
            "empty_state",
            "session_list",
            "playback_deck",
            "selected_label",
            "selected_context",
            "playback_state_dot",
            "playback_state_label",
            "playback_codec_label",
            "scrub_seek",
            "position_label",
            "play_button",
            "pause_button",
            "delete_button",
        }
        missing = required_ids - set(by_id)
        self.assertFalse(missing, f"activity_dashboard.xml missing IDs: {sorted(missing)}")

        self.assertEqual(
            by_id["scrub_seek"].tag,
            "com.audio.lifelog.ui.WaveformScrubView",
            "scrub_seek must use WaveformScrubView for real amplitude playback feedback",
        )
        self.assertEqual(
            by_id["playback_state_label"].attrib.get(f"{ANDROID_NS}accessibilityLiveRegion"),
            "polite",
            "playback_state_label must announce state changes politely",
        )
        self.assertEqual(
            by_id["position_label"].attrib.get(f"{ANDROID_NS}fontFeatureSettings"),
            "tnum",
            "position_label must use tabular numerals",
        )
        self.assertEqual(
            by_id["playback_state_dot"].attrib.get(f"{ANDROID_NS}importantForAccessibility"),
            "no",
            "Decorative playback_state_dot must be hidden from TalkBack",
        )
        java_src = AUDIT_DASHBOARD_JAVA.read_text(encoding="utf-8")
        self.assertNotIn(
            "R.string.codec_label",
            java_src,
            "AuditDashboardActivity must not overwrite dashboard_status with Codec jargon",
        )


if __name__ == "__main__":
    unittest.main()
