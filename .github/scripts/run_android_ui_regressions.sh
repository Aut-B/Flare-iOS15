#!/usr/bin/env bash
set -euo pipefail

dump_failures() {
  local status=$?
  if [ "$status" -ne 0 ]; then
    python3 -c 'import glob, xml.etree.ElementTree as ET
for path in sorted(glob.glob("**/build/outputs/androidTest-results/**/*.xml", recursive=True)):
    try:
        root = ET.parse(path).getroot()
    except ET.ParseError:
        continue
    for tc in root.iter("testcase"):
        for fail in list(tc.findall("failure")) + list(tc.findall("error")):
            lines = (fail.get("message") or fail.text or "").strip().splitlines()
            first = lines[0] if lines else "failed"
            cls = tc.get("classname") or ""
            name = tc.get("name") or ""
            print(f"::error::{cls}.{name}: {first}")' || true
  fi
  if [ -x ./gradlew ]; then
    ./gradlew --stop || true
  fi
  exit "$status"
}

trap dump_failures EXIT

./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=dev.dimension.flare.ui.screen.settings.ProxySettingsContentTest,dev.dimension.flare.ui.screen.settings.PluginManagementMenuTest,dev.dimension.flare.ui.screen.settings.PluginExtensionScreenTest,dev.dimension.flare.common.WebViewProxyTest,dev.dimension.flare.ui.screen.gallery.GalleryDetailScreenTest,dev.dimension.flare.ui.screen.media.ImageTranslationErrorDialogTest,dev.dimension.flare.ui.screen.media.ImageLoadingIndicatorTest,dev.dimension.flare.ui.component.status.PostAppearanceTest#profileTabsStaySelectedWhenTheLastPageIsRemoved --stacktrace
./gradlew :compose-ui:connectedAndroidDeviceTest -Pandroid.testInstrumentationRunnerArguments.class=dev.dimension.flare.ui.component.SurfaceBindingManagerTest --stacktrace
