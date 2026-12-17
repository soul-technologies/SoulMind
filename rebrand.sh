#!/usr/bin/env bash
set -euo pipefail
python3 - <<'PY'
import pathlib, re, sys

ROOT = pathlib.Path(".")
log = []

def edit(path, old, new):
    p = ROOT / path
    text = p.read_text(encoding="utf-8")
    if old not in text:
        print("MISSING PATTERN in %s: %r" % (path, old[:80])); sys.exit(1)
    n = text.count(old)
    p.write_text(text.replace(old, new), encoding="utf-8")
    log.append("%s: %d x %r -> %r" % (path, n, old[:70], new[:70]))

# 1. package id and version
edit("app/build.gradle.kts",
     '        applicationId = "com.androidharness.app"',
     '        applicationId = "com.soultechnologies.soulmind"')
edit("app/build.gradle.kts", "        versionCode = 41", "        versionCode = 1")
edit("app/build.gradle.kts", '        versionName = "4.1"', '        versionName = "1.0"')

# 2. every user-visible string resource that names the app
changed = 0
for p in ROOT.glob("app/src/main/res/values*/*strings*.xml"):
    t = p.read_text(encoding="utf-8")
    if "AndroidHarness" in t:
        p.write_text(t.replace("AndroidHarness", "SoulMind"), encoding="utf-8")
        changed += 1
if changed == 0:
    print("MISSING: no string files named the app"); sys.exit(1)
log.append("res/values*/*strings*.xml: AndroidHarness -> SoulMind in %d files" % changed)

# 3. update feed
edit("app/src/main/java/com/androidharness/app/data/update/UpdateManager.kt",
     '"https://api.github.com/repos/Sanuu7/AndroidHarness/releases"',
     '"https://api.github.com/repos/soul-technologies/SoulMind/releases"')
edit("app/src/main/java/com/androidharness/app/data/update/UpdateInstallPolicy.kt",
     '"/Sanuu7/AndroidHarness/releases/download/"',
     '"/soul-technologies/SoulMind/releases/download/"')

# 4. outbound identity
edit("app/src/main/java/com/androidharness/app/tools/NetTools.kt",
     '"AndroidHarness/${com.androidharness.app.BuildConfig.VERSION_NAME} (+https://github.com/Sanuu7/AndroidHarness)"',
     '"SoulMind/${com.androidharness.app.BuildConfig.VERSION_NAME} (+https://github.com/soul-technologies/SoulMind)"')
edit("app/src/main/java/com/androidharness/app/llm/OpenAiCompatProvider.kt",
     'requestBuilder.header("HTTP-Referer", "https://github.com/Sanuu7/AndroidHarness")',
     'requestBuilder.header("HTTP-Referer", "https://github.com/soul-technologies/SoulMind")')
edit("app/src/main/java/com/androidharness/app/llm/OpenAiCompatProvider.kt",
     'requestBuilder.header("X-Title", "Android Harness")',
     'requestBuilder.header("X-Title", "SoulMind")')

# 5. MCP oauth scheme
edit("app/src/main/java/com/androidharness/app/tools/mcp/McpOAuth.kt",
     'const val REDIRECT_URI = "androidharness://mcp/oauth"',
     'const val REDIRECT_URI = "soulmind://mcp/oauth"')
edit("app/src/main/java/com/androidharness/app/MainActivity.kt",
     'if (data.scheme != "androidharness" || data.host != "mcp") return',
     'if (data.scheme != "soulmind" || data.host != "mcp") return')
edit("app/src/main/AndroidManifest.xml",
     '<data android:scheme="androidharness" android:host="mcp" />',
     '<data android:scheme="soulmind" android:host="mcp" />')

# 6. shared storage folder
edit("app/src/main/java/com/androidharness/app/workspace/WorkspaceManager.kt",
     'const val SHARED_FOLDER_NAME = "AndroidHarness"',
     'const val SHARED_FOLDER_NAME = "SoulMind"')

# 7. About page
edit("app/src/main/java/com/androidharness/app/ui/settings/SettingsScreen.kt",
     'private const val AUTHOR_URL = "https://github.com/Sanuu7"',
     'private const val AUTHOR_URL = "https://github.com/soul-technologies"')
edit("app/src/main/java/com/androidharness/app/ui/settings/SettingsScreen.kt",
     'private const val REPO_URL = "https://github.com/Sanuu7/AndroidHarness"',
     'private const val REPO_URL = "https://github.com/soul-technologies/SoulMind"')
edit("app/src/main/java/com/androidharness/app/ui/settings/SettingsScreen.kt",
     'private const val LICENSE_URL = "https://github.com/Sanuu7/AndroidHarness/blob/main/LICENSE"',
     'private const val LICENSE_URL = "https://github.com/soul-technologies/SoulMind/blob/main/LICENSE"')
edit("app/src/main/java/com/androidharness/app/ui/settings/SettingsScreen.kt",
     'title = "Sanuu",', 'title = "soul-technologies",')
edit("app/src/main/java/com/androidharness/app/ui/settings/SettingsScreen.kt",
     'subtitle = "github.com/Sanuu7",', 'subtitle = "github.com/soul-technologies",')
edit("app/src/main/java/com/androidharness/app/ui/settings/SettingsScreen.kt",
     'subtitle = "github.com/Sanuu7/AndroidHarness",',
     'subtitle = "github.com/soul-technologies/SoulMind",')
edit("app/src/main/java/com/androidharness/app/ui/update/UpdateDialog.kt",
     '"https://github.com/Sanuu7/AndroidHarness/blob/main/$url"',
     '"https://github.com/soul-technologies/SoulMind/blob/main/$url"')

# 8. our icon: dark plate, mint ring (same mark as the SoulMind app he already runs)
ICON_BG = """<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path android:fillColor="#0E1216" android:pathData="M0,0h108v108h-108z" />
</vector>
"""
ICON_FG = """<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path
        android:fillColor="#6FE3BE"
        android:fillType="evenOdd"
        android:pathData="M54,24a30,30 0 1,0 0.1,0z M54,40a14,14 0 1,0 0.1,0z" />
</vector>
"""
ICON_MONO = ICON_FG.replace("#6FE3BE", "#FFFFFF")
for name, body in (("ic_launcher_background.xml", ICON_BG),
                   ("ic_launcher_foreground.xml", ICON_FG),
                   ("ic_launcher_monochrome.xml", ICON_MONO)):
    (ROOT / "app/src/main/res/drawable" / name).write_text(body, encoding="utf-8")
log.append("app/src/main/res/drawable: launcher background, foreground and monochrome replaced")

# 9. attribution and readme
NOTICE = """# Notice

SoulMind is a fork of [AndroidHarness](https://github.com/Sanuu7/AndroidHarness),
Copyright (c) 2026 Sanuu7, released under the MIT License. The upstream license
text is kept unchanged in LICENSE.

What this fork changed: the application id, the app name and label, the launcher
icon, the update feed, the MCP redirect scheme, the shared storage folder name,
the About links and the user-visible name inside the strings. The Kotlin package
name (com.androidharness.app) and the engine code are upstream's, unchanged, so
the native registrations and the proguard keep rules keep working.

The engine, the agent loop, the tools, the local model path, the terminal and the
voice providers are upstream work. Ideas and credit for those belong to Sanuu7 and
the projects listed in the upstream README.
"""
(ROOT / "NOTICE.md").write_text(NOTICE, encoding="utf-8")
log.append("NOTICE.md written")

readme = ROOT / "README.md"
t = readme.read_text(encoding="utf-8")
header = """# SoulMind

SoulMind is our own app, built as a fork of [AndroidHarness](https://github.com/Sanuu7/AndroidHarness)
(MIT, Copyright (c) 2026 Sanuu7) and rebranded for our use: our application id,
our name, our icon, our update feed. The engine is upstream's and stays that way;
see [NOTICE.md](NOTICE.md) for exactly what changed.

Everything below this line is the upstream README, kept because it documents the
engine we are standing on.

---

"""
if not t.startswith("# SoulMind"):
    readme.write_text(header + t, encoding="utf-8")
    log.append("README.md: fork header prepended")

print("\n".join(log))
print("REBRAND OK")
PY
