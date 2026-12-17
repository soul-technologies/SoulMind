#!/usr/bin/env bash
set -euo pipefail
python3 - <<'PY'
import pathlib, sys
ROOT = pathlib.Path(".")
log = []
def edit(path, old, new):
    p = ROOT / path
    t = p.read_text(encoding="utf-8")
    if old not in t:
        print("MISSING in %s: %r" % (path, old[:70])); sys.exit(1)
    p.write_text(t.replace(old, new), encoding="utf-8")
    log.append("%s: %r -> %r" % (path, old[:50], new[:50]))

T = "app/src/test/java/com/androidharness/app/"
edit(T + "tools/ToolReportFixesTest.kt",
     'assertTrue(HTTP_TOOL_USER_AGENT.startsWith("AndroidHarness/"))',
     'assertTrue(HTTP_TOOL_USER_AGENT.startsWith("SoulMind/"))')
edit(T + "data/update/UpdateInstallPolicyTest.kt",
     "https://github.com/Sanuu7/AndroidHarness/releases/download/v3/app.apk",
     "https://github.com/soul-technologies/SoulMind/releases/download/v3/app.apk")
edit(T + "ui/settings/LocalizationResourcesTest.kt",
     'for (token in listOf("Shizuku", "AndroidHarness", "GitHub", "CodeGraph", "localhost", "mcpServers"))',
     'for (token in listOf("Shizuku", "SoulMind", "GitHub", "CodeGraph", "localhost", "mcpServers"))')
edit(T + "tools/BrowserToolsTest.kt",
     '"/storage/emulated/0/AndroidHarness"', '"/storage/emulated/0/SoulMind"')
edit(T + "tools/CaseCollisionTest.kt",
     'insensitiveMount("/storage/emulated/0/AndroidHarness", false)',
     'insensitiveMount("/storage/emulated/0/SoulMind", false)')
edit(T + "tools/SecretRedactorTest.kt",
     'val src = "https://github.com/Sanuu7/AndroidHarness.git https://example.com/a?b=1"',
     'val src = "https://github.com/soul-technologies/SoulMind.git https://example.com/a?b=1"')
edit(T + "tools/SecretRedactorTest.kt",
     "PWD=/home/sanuu/sanukey/coding/AndroidHarness",
     "PWD=/home/sanuu/sanukey/coding/SoulMind")
edit(T + "data/update/UpdateManagerTest.kt",
     '"AndroidHarness October 31 2026"', '"SoulMind October 31 2026"')
edit(T + "core/response/ChatRichResponseTest.kt",
     "name: AndroidHarness\nsubtitle: Android app", "name: SoulMind\nsubtitle: Android app")
edit(T + "caveman/CavemanPolicyTest.kt",
     '"You are AndroidHarness, an autonomous coding agent."',
     '"You are SoulMind, an autonomous coding agent."')
print("\n".join(log))
print("TESTS UPDATED")
PY
