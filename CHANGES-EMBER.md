# CHANGES-EMBER — perfecting pass, fresh eyes

Tree: `lean-tv/` (launcher `com.gathin.tvhome` + phone remote `com.gathin.leantv.remote`).
No commits, no pushes, no remote changes, no emulator started. No credentials or keystores
added; none were in the tree. Build output from the verification builds was removed again
(it is gitignored); the only files changed are the ones listed under Fixes and Docs.

## Fixes applied (4)

### 1. Phone: typed text with an apostrophe never reached the TV, and could break the shell session

`AdbClient.escape()` wrapped the text in single quotes and emitted `\'` for an apostrophe.
Inside single quotes a backslash is literal and the next quote still ends the quoting, so
`input text 'it\'s'` is a shell syntax error (verified under a local POSIX `sh`:
`Syntax error: Unterminated quoted string`). On the TV's persistent shell this also leaves
the quote open, so the completion marker never comes back and the session desynchronises.

Fix: close the quoting, escape the quote outside it, reopen (`'\''` idiom), so `it's`
becomes `'it'\''s'` and decodes to exactly `it's`. `escape(null)` now returns `""` instead
of throwing. The previous unit-test expectation pinned the broken form; it was corrected,
and cases for a lone `'` and for `a'; rm` (must stay inside the quoting) were added.

Files: `phone/.../remote/AdbClient.java`, `AdbMessageTest.java`.
Pin: `typedTextIsQuotedAndSpacesBecomePercentS` failed before the fix, passes after.

### 2. Phone: first connection died while waiting for the TV's "Allow debugging?" tap

`AdbClient.connect(host, port, keys, 8000)` sets an 8 s socket timeout, and `handshake()`
then reads with a 120 s deadline for the owner to tap Allow on the TV. Any idle wait longer
than the socket timeout threw `SocketTimeoutException` out of the handshake and closed the
socket — i.e. a first pairing where the owner takes more than ~8 s to find the remote
always failed (a retry then worked, because the tap had by then been given).

Fix: in `handshake()` only, catch `SocketTimeoutException` and continue until the existing
120 s deadline. No other read loop changed.

Files: `phone/.../remote/AdbClient.java`; new `phone/.../remote/AdbClientTest.java`.
Pin: loopback-server test with a 300 ms socket timeout and a CNXN reply delayed 1.5 s.
Failed before (`SocketTimeoutException`), passes after. This is a JVM loopback socket,
not a real TV/adb server — see Unverified.

### 3. Launcher: opening the App Library after hiding an app crashed (and listed the hidden app)

`AppLibraryDialog.fill()` skipped apps hidden here (`HiddenApps`) when building the
`home` map, but left them in the catalogue list that is then sorted with
`LibraryApps.compareCatalog/comparePriority(home.get(pkg), …)`. For a hidden package
`home.get` returned `null`, which unboxed to a `NullPointerException` in the comparator.
It also contradicted the `HiddenApps` contract ("they leave Home, the dock, their folder
and the App Library") and inflated the header count (`totalApps` was taken before the skip).

Fix: drop hidden-here apps (and any entry with a null `activityInfo`, which the sort also
dereferences) from the catalogue in `fill()` before counting, mapping and sorting, via a
new pure predicate `LibraryApps.inCatalog(hiddenHere, pkg)`. One `HiddenApps.all()` read
per fill instead of one per app.

Files: `launcher/.../tvhome/AppLibraryDialog.java`, `LibraryApps.java`, `LibraryAppsTest.java`.
Pin: `anAppHiddenHereIsNotInTheCatalogue` covers the predicate (hidden, visible, empty set,
null package, null set). The `fill()` wiring itself needs an Activity/`ResolveInfo`, which
the plain-JVM harness (no Robolectric) cannot construct — compile, lint and the predicate
test are the evidence here; see Unverified.

### 4. Phone: a second connect tap while connecting corrupted the saved address

`MainActivity.connectTo()` overwrote the host field, the saved host/port preferences and
the saved-TV list, and only then returned because a connection was already opening. The
in-flight attempt then completed for the first host while preferences named the second,
so key presses went to one TV and a later reconnect to another.

Fix: return at the top of `connectTo()` while `connecting` is set, before any state is
mutated. `connecting` is already `volatile`; the flag is set/cleared on the UI/IO threads
as before.

Files: `phone/.../remote/MainActivity.java`.
Pin: none possible in the plain-JVM harness (Activity code); verified by compile + lint
only. See Unverified.

## Docs

- `AGENTS.md`, `BUILD.md`: unit-test counts corrected to the real numbers
  (launcher 328 → 329, phone 10 → 16; the phone figure was already stale at 15 before
  this pass). APK-size figures left as published — see Found-not-fixed 6.

## Found, not fixed (with mechanism)

1. **`WallpaperSize.sampleSize(w, h, screenW, screenH)` with a non-positive screen size**
   never terminates cleanly: the doubling loop's condition stays true, `sample` overflows,
   and the next division is by zero. Unreachable today — both callers
   (`WallpaperPlayer`, `ClockScene`) pass `DisplayMetrics` width/height, which are > 0.
   Left alone so a future caller bug surfaces instead of being masked by a silent `1`.
2. **`Remotes.decode()` accepts out-of-range ports** (0, negative, > 65535): it only checks
   that the suffix parses as an int. The stored string is only ever written by
   `Remotes.save()`, which validates the port, so this needs hand-corrupted preferences.
3. **`GameDay.current()` / `delayToNextTurn()` divide by `turnSeconds`** with no zero
   guard. Every caller passes `GameDay.turnSeconds()`, clamped to 10–120 s (default 30),
   so 0 cannot arrive from the app's own paths.
4. **`WallpaperMood.sun()` throws NPE on a null latitude/longitude** (`trim()` on the
   argument). All callers pass resource/config strings, which are non-null by construction.
5. **`launcher/build-and-install.sh` and `.ps1` cannot run in this tree copy**: both drive
   `../tools/tv.py`, `b64push.py` and a `tools/venv`, and `lean-tv/tools/` is absent here.
   Recreating the tools is not a small fix and was out of scope; the scripts are unchanged.
   (Root `build.sh`/`build.ps1` need only JDK 17 + SDK 34 and do work here.)
6. **Published APK sizes in `AGENTS.md`/`BUILD.md` (617,850 B / 24,632 B) do not match this
   machine's builds** (618,314 B / 31,544 B after the fixes). Identity was confirmed with
   `aapt2 dump badging`: `com.gathin.tvhome` versionName 4.0 and
   `com.gathin.leantv.remote` versionName 1.0, as documented. The size lines were left
   unchanged rather than re-baselined from one machine; they need the owner's
   publication-machine rebuild to restate.
7. **`ClockDream.onDreamingStarted/onDreamingStopped` dereference `scene` unchecked.**
   In the normal `DreamService` lifecycle `onAttachedToWindow` (which creates the scene)
   runs first; no failing path was found by reading, and none was reproduced.
8. **`InputNames.emoji()` has a dead `t.equals("PC")` branch**: `tidy()` only strips a
   Philips type suffix matching `[A-Z][A-Z0-9_]{2,}` (≥ 3 chars), so a 2-char type never
   reaches `emoji()`. Harmless; a bare `&PC` suffix would be left visible. Listed for
   completeness, not changed (no evidence Philips sends that type).
9. **`LauncherSettingsActivity.showOpenOnStartPicker()` dereferences
   `r.activityInfo.packageName` without the null guard other call sites use.** PackageManager
   query results carry `activityInfo` in practice; no failing case found.
10. **Phone clean-up restore point is an optimistic record**: `switchOff()` in phone
    `MainActivity` ignores each `pm disable-user` command's output and records every chosen
    package. A failed disable is therefore recorded as switched off; the authoritative
    "currently off" list still comes from `pm list packages -d`, so the damage is limited
    to a harmless extra entry that a later "put back" would `pm enable` anyway.

## Restated as correct (read, deliberately unchanged)

- **Arrow-pattern lock — untouched.** `PinLock.java` and `PinActivity.java` were not
  modified at all, and no caller of theirs was changed. Behaviour kept identical:
  4–8 steps from `UDLR` only; salted SHA-256 stored, constant-time `MessageDigest.isEqual`
  verify; unlocking auto-submits at the stored length (`submitsAt`), choosing a new pattern
  ends on OK and must be drawn twice; held-direction repeats are ignored; dots show only
  the step count, never which arrow; a wrong entry clears with no wait. `folders` and
  `pin_lock` in `res/values/config.xml` remain `true`. Other apps copy this method;
  do not change it casually.
- `Config.load(...)`'s 118 constructor arguments were machine-checked against the
  constructor parameter order: they match, including the similarly-typed booleans.
- Launcher manifest still has no `INTERNET` permission; `ThemeProvider` and `GuardConfig`
  are exported only behind `WRITE_SECURE_SETTINGS`; `folders`/`pin_lock` flags are `true`.
- Broadcast-receiver register/unregister pairs in `MainActivity`, `HomeKeyService`,
  `GuardKeep`, `GuardRevival` match up (including the `openOnStartOnWake` conditional).
- `Order`, `Folders`, `LibraryApps` file codecs, `Cards` validators/decision file,
  `Sun`/`Sky`/`Lunar`/`Shamsi` maths, and the phone ADB framing were read against their
  tests; no further defect was proven.

## Test and build results (exact)

Environment: Temurin JDK 17.0.21.1 (`/home/hay1/jdks/jdk17`), Android SDK at
`~/Android/Sdk` (platform android-34, build-tools 34.0.0), `--no-daemon`. No emulator.

Baseline (before any edit):

- launcher `testReleaseUnitTest`: **328 tests, 0 failures, 0 errors, 0 skipped** (46 suites)
- phone `testReleaseUnitTest`: **15 tests, 0 failures, 0 errors, 0 skipped** (3 suites)
- lint both apps: **0 errors** (launcher 109 warnings / 143 information; phone 31 warnings)

Pre-fix, with only the new tests added: phone run failed with exactly the 2 expected
failures — `AdbClientTest` (`SocketTimeoutException`) and `AdbMessageTest`
(`ComparisonFailure` on the apostrophe expectation). 16 tests completed, 2 failed.

Final (after fixes, `testReleaseUnitTest lintRelease assembleRelease` per app):

- launcher: **329 tests, 0 failures, 0 errors, 0 skipped** (46 suites) — BUILD SUCCESSFUL
- phone: **16 tests, 0 failures, 0 errors, 0 skipped** (4 suites) — BUILD SUCCESSFUL
- lint: **0 errors** in both apps; warning/information counts unchanged from baseline
  (launcher 109 W / 143 I, phone 31 W)
- APKs: launcher `app-release.apk` **618,314 B**, phone `app-release.apk` **31,544 B**
  on this machine; badging `com.gathin.tvhome` 4.0 (13) / `com.gathin.leantv.remote` 1.0 (1)

## Unverified (plainly)

- No app was run on a device or emulator (instructed not to start one). All four fixes
  are verified by JVM tests and/or compile+lint only, as itemised per fix above.
- Fix 2's test simulates the TV side over a loopback JVM socket; it does not prove
  behaviour against a real adbd, and Fix 1's quoting idiom was verified under a local
  POSIX `sh`, not the TV's mksh (same quoting rules, but not exercised on a TV).
- Fix 3's crash is proven by the code path (null unboxing in the sort comparator) and
  its predicate is unit-tested; the `fill()` wiring was not executed.
- Visual/UI behaviour was not exercised at all in this pass.

---

# CHANGES-EMBER — second pass, fresh eyes

Same rules as the first pass: no commits, no pushes, no emulator, no credentials or
keystores added; nothing from the first pass was redone. Build output from the
verification builds was removed again afterwards (it is gitignored).

## Fixes applied (4)

### 1. Phone: every press on the persistent shell went out unframed, corrupting the Adb stream

`AdbClient.line()` wrote the command text raw to the socket
(`out.write((text + "\n").getBytes(UTF_8))`). Everything else in the client travels as a
24-byte-header Adb message, and the TV's debug bridge reads the stream the same way: raw
bytes are parsed as the next message header, fail the magic check, and end the connection.
So the whole "quiet" path — `key()`, `text()`, `launch()` and `keys()`, i.e. every D-pad
press, typed text and app launch from the remote — could not work against a real adbd,
while the one-shot commands in `run()`/`exec()` (health, apps, screenshots, settings)
were framed correctly and could.

Fix: `line()` now sends a proper `WRTE` message for the session stream. The session's
remote id (`sessionRemote`, the `arg0` of the `OKAY` that opened the shell, previously
discarded) is stored in `openSession()` and sent as the `WRTE`'s `arg1`, matching how
`drain()` already answers `WRTE`s.

Files: `phone/.../remote/AdbClient.java`; new tests in `AdbClientTest.java` (below).
Pin: a loopback fake TV that speaks the real framing (CNXN, OPEN→OKAY, then records each
`WRTE` line and echoes the done marker). Before the fix the raw bytes failed the fake
TV's header-magic check exactly as a real adbd would treat them: the recording stayed
empty and `keys()` returned through `drain()`'s closed-connection path. After the fix
the recorded line is asserted byte for byte.

### 2. Phone: a long press on Back built a shell syntax error (`cmd; ; echo`)

`AdbClient.keys()` appended `"; "` after every press, including the last, and `quiet()`
adds its own `"; echo <MARKER>"`, producing `input keyevent 4; input keyevent 4; ; echo
__leantv_done__` for the long-press-Back (three presses) case. An empty command between
separators is a syntax error (`Syntax error: ";" unexpected`, verified under a local
POSIX `sh`): the marker is never printed, so `drain()` waits out its 10 s deadline and
the session is left desynchronised. The same applied to `keys()` with no codes at all,
which produced a line starting with `";"`. No caller passes zero codes today (the only
caller passes three), but the separator bug hit that caller on every long press.

Fix: separators go between presses only, and `keys()` with no codes sends nothing.

Files: `phone/.../remote/AdbClient.java`, `AdbClientTest.java`.
Pin: `severalKeyPressesAreOneShellLineTheShellAccepts` (exact line for three Back
presses) and `noKeyPressesSendNothing` (an empty `keys()` followed by `key(4)` sends
exactly one line). Both failed before the fix (empty recording through the framing bug
above; `SocketTimeoutException` out of `drain()` for the empty case once framed),
pass after.

### 3. Launcher: a locale tag with an upper-case language was silently ignored

`LauncherLocale.parse()` required the language subtag to match `[a-z]{2,3}`, so a theme
or config setting `"VI"` or `"PT-BR"` parsed to null and the launcher stayed in the TV's
language. BCP 47 tags are case-insensitive and `Locale.forLanguageTag` accepts either
case (the subtags after the language already allowed upper case).

Fix: the first subtag pattern is now `[A-Za-z]{2,3}`. Malformed tags are still refused
exactly as before (the existing test's null cases are unchanged).

Files: `launcher/.../tvhome/LauncherLocale.java`, `LauncherLocaleTest.java`.
Pin: `plainTagsBecomeLocales` gained `VI` and `PT-BR` assertions. Before the fix:
`NullPointerException` (parse returned null). After: pass.

### 4. Phone: a typed out-of-range port was saved and poisoned every later reconnect

`MainActivity.connectOrClose()` accepted any integer after the last colon. Typing
`192.168.1.50:99999` (or `:0`) saved that port to preferences and tried to connect:
`InetSocketAddress` rejects it with a cryptic `IllegalArgumentException`, and because
the bad port was already saved, `live()` retried the same impossible port on every
later press until the address was retyped. `Remotes.save()` already validated the port;
the typed-address path did not.

Fix: after parsing, a port outside 1–65535 shows a new `bad_port` string and returns
before anything is saved or dialled. One string resource was added
(`phone/.../res/values/strings.xml`); no layout or other content changed.

Files: `phone/.../remote/MainActivity.java`, `phone/.../res/values/strings.xml`.
Pin: none possible in the plain-JVM harness (Activity code); verified by compile +
lint only. See Unverified.

## Docs

- `AGENTS.md`, `BUILD.md`: phone unit-test count 16 → 18 (the two new `AdbClientTest`
  cases). Launcher count unchanged at 329 — the locale assertions were added inside an
  existing test. APK-size figures again left as published (see first-pass item 6).

## Found, not fixed (with mechanism) — new in this pass

1. **`AdbClient.run()`/`drain()` let `SocketTimeoutException` escape instead of ending
   at their deadlines.** Both set a 10 s socket timeout equal to their loop deadline,
   so an idle read throws just before the loop can re-check the clock (`exec()` catches
   the same timeout and returns the partial frame; the other two do not). Callers catch
   it and show a failure line, so nothing crashes, but `drain()` also leaves
   `sessionOpen` set after a wedged shell: the next command queues behind the hung one
   and its marker can be mistaken for the new command's. Recovering cleanly means
   deciding when to reopen the session, which is a behaviour change beyond a smallest
   fix; left alone.
2. **`Health.storage()` returns "?" when `df` wraps a long filesystem name onto its own
   line** (the numbers then sit on a line with fewer than 4 fields). Cosmetic; the
   health line already degrades to "?" per part by design.
3. **A typed IPv6 literal without a port is misparsed by `connectOrClose()`**
   (`fe80::1` becomes host `fe80:` port `1`, via the last-colon split), and typed
   IPv6-with-port is ambiguous without brackets. Saved/discovered addresses are
   unaffected (`Remotes.decode()` splits on the last colon of a stored `host:port`,
   which is unambiguous). Fixing the typed field needs a bracket convention decision;
   not attempted.
4. **`AdbClient.escape()` cannot send a literal `%s`** — `input text` itself replaces
   `%s` with a space, and single-quoting (the only safe wrapper here) passes the
   two characters through unchanged, so typing `%s` types a space. Platform
   limitation of `input text`, same family as the dropped Unicode noted in the
   README; no correct encoding exists on that path.
5. **`DockSlots.focusable(position, 0, empty>0)` returns -1.** Unreachable:
   `AppAdapter` only ever passes the `emptySlots` that `DockSlots.empty()` computed,
   which is 0 whenever `docked` is 0. Left as the caller's contract.
6. **`RaceWeekend.Session.title()` does `name.charAt(0)`** in its default branch, which
   throws on an empty name. Unreachable through the app: `Config.raceCalendar()`
   drops sessions whose name is empty before constructing any `Session`.
7. **Lint's five `StringFormatCount` warnings on `lunar_year`** are the default
   `"Year of the %2$s"` not referencing argument 1. Harmless: `Lunar.today()` passes
   both arguments and `String.format` ignores the unused stem in that locale; the
   other four locales use both. The five `MissingQuantity` (`many` in ca/es/fr/it)
   warnings fall back to `other` at runtime. Both left as-is.

## Restated as correct (read, deliberately unchanged)

- Arrow-pattern lock: `PinLock.java`/`PinActivity.java` and their callers were again
  not modified; `folders`/`pin_lock` in `res/values/config.xml` remain `true`. The
  first pass's restatement stands verbatim.
- `Config.load(...)` argument order, launcher manifest (still no `INTERNET`),
  phone manifest permissions (INTERNET, ACCESS_WIFI_STATE,
  CHANGE_WIFI_MULTICAST_STATE — all used), and both CI workflows were re-read;
  nothing to change found.
- `Folders`, `Order`, `LibraryApps`, `Cards`, `Sun`/`Sky`/`Lunar`/`Shamsi`,
  `GameDay`/`RaceWeekend`/`Festival` parsing, `ClockScene`, `WallpaperPlayer`,
  `RemoteKeys.Presses`, `MemInfo` (its caller passes a non-null list of non-null
  lines, or returns before calling), and the `Config` JSON helpers were read against
  their tests and callers; no further defect was proven. The first pass's
  found-not-fixed list was not re-opened.

## Test and build results (exact), second pass

Environment: Temurin JDK 17.0.21.1 (`/home/hay1/jdks/jdk17`), Android SDK at
`~/Android/Sdk` (platform android-34, build-tools 34.0.0), `--no-daemon`. No emulator.

Baseline (before any edit, this pass): launcher **329 tests, 0 failures** (46 suites);
phone **16 tests, 0 failures** (4 suites); lint 0 errors in both (launcher 109 warnings /
143 information, phone 31 warnings) — identical to the first pass's final numbers.

Pre-fix, with only the new tests added: phone **18 tests completed, 2 failed** (the two
new `AdbClientTest` cases: empty recording / `SocketTimeoutException` from `drain()`);
launcher **329 tests completed, 1 failed** (`LauncherLocaleTest.plainTagsBecomeLocales`,
null from `parse("VI")`).

Final (after fixes, `testReleaseUnitTest lintRelease assembleRelease` per app):

- launcher: **329 tests, 0 failures, 0 errors, 0 skipped** (46 suites) — BUILD SUCCESSFUL
- phone: **18 tests, 0 failures, 0 errors, 0 skipped** (4 suites) — BUILD SUCCESSFUL
- lint: **0 errors** in both apps; counts unchanged from baseline (launcher 109 W / 143 I,
  phone 31 W)
- APKs on this machine: launcher `app-release.apk` **618,302 B**, phone
  `app-release.apk` **31,684 B**; badging `com.gathin.tvhome` 4.0 (13) /
  `com.gathin.leantv.remote` 1.0 (1), as documented

## Unverified (plainly), second pass

- No app was run on a device or emulator (instructed not to start one). Fixes 1–3 are
  verified by JVM tests, Fix 4 by compile + lint only.
- Fixes 1–2 are proven against a loopback fake TV speaking the real Adb framing; that
  proves the client now emits well-formed messages and a shell-valid line, not behaviour
  against a real adbd or a TV's mksh. Whether the pre-fix code ever worked against
  firmware whose adbd tolerates unframed stream bytes could not be tested here; the
  framing requirement is from the Adb transport format itself, which `AdbMessage`
  implements and every other path in this client already follows.
- Fix 3's effect (the launcher actually switching language for an upper-case tag) needs
  a device; the parser change is unit-tested.
- Visual/UI behaviour was not exercised in this pass either.

---

# CHANGES-EMBER — third pass, targeted (buildability, README accuracy, security)

Same rules as before: no commits, no pushes, no emulator, no credentials or keystores
added; nothing from passes 1–2 was redone. The arrow-pattern lock
(`PinLock.java`/`PinActivity.java`, mtimes unchanged from before this pass) was not
modified at all, and `folders`/`pin_lock` in `config.xml` remain `true`. All builds below
ran in scratch copies under `/tmp`; the tree itself holds no build output (verified by
search for `build/`, `.gradle/`, `local.properties`, `*.apk`, `*.jks`, `key.properties`).

## Fixes applied (4)

### 1. Security: a web page could launch any TV app by package name

`AppLaunchActivity` (exported) served `market://launch?id=<package>` with `VIEW` +
`DEFAULT` + `BROWSABLE`. `BROWSABLE` is the category browsers add to links they open, so
any web page shown in a TV browser could carry a `market://launch?id=…` link that starts
that package's home activity full-screen on the TV, with no confirmation (the activity
reads the id straight from the URI and starts the launch intent). The documented caller,
Home Assistant's TV remote, reaches the TV over the debug bridge instead, whose implicit
`VIEW` intents match `VIEW` + `DEFAULT` alone.

Fix: removed the `BROWSABLE` category (one manifest line, plus a comment recording why it
stays absent). `VIEW` + `DEFAULT` + `market`/`launch` are unchanged, so shell/remote
launches resolve exactly as before. Any installed app can still send that intent — the
same capability every app already has with explicit launcher intents — but untrusted web
content no longer can.

Evidence: `aapt dump xmltree` on the pre-fix APK showed
`android.intent.category.BROWSABLE` inside `AppLaunchActivity`'s filter; on the post-fix
APK the string occurs nowhere in the merged manifest, and the filter keeps `VIEW` (line
shown in the dump). No JVM pin is possible for a manifest filter in this plain-JVM harness
(no Robolectric); verified by build + lint + the manifest dumps, as with pass 1 fix 4.

Files: `launcher/app/src/main/AndroidManifest.xml`.

### 2. Docs: published APK sizes and file names did not match any build this tree produces

`README.md`, `BUILD.md` and `AGENTS.md` promised 617,850 B / 24,632 B, and the README's
install block named `lean-tv-launcher.apk` / `lean-tv-remote.apk`. No build step in this
tree creates those file names (local output and the CI artifact are both
`app-release.apk` under `launcher/` resp. `phone/`), so the install commands failed
verbatim, and the phone size was out by 7,052 B — well beyond the "few bytes" the docs
allow for. A fresh build of the pre-fix tree here produced 618,302 B / 31,684 B.

Fix: sizes restated from the post-fix fresh build (618,262 B — the manifest change above
removes 40 B — and 31,684 B) in all three files; the README table and install block now
use the real `app-release.apk` paths, which are the same relative paths after a local
build and after extracting the Actions artifact.

Files: `README.md`, `BUILD.md`, `AGENTS.md`.

### 3. Docs: the phone README sent readers to a directory that is not in this tree

`phone/README.md` said `` `addons/remote-access` exists to switch it back off `` (about
TV debugging); there is no `addons/` in this tree (verified; the string occurred nowhere
else). The sentence now says to turn Network debugging off in Developer options, as the
root README already puts it.

Files: `phone/README.md`.

### 4. Build hygiene: built APKs and a signing-password file were committable

Root `.gitignore` already kept out `build/`, `*.jks` and `*.keystore`, but not `*.apk`
(an APK copied to the repo root, as the old README names encouraged, could be committed
as a binary) and not `key.properties`, the conventional file that would hold a real
signing password if release signing is ever wired up. Both patterns were added. No such
file exists in the tree today, so nothing tracked changes state.

Files: `.gitignore`.

## Found, not fixed (with mechanism) — new in this pass

1. **A custom `launcherApplicationId` build breaks the phone's Customize screen.**
   `launcher/app/build.gradle` allows `-PlauncherApplicationId=…` (for firmware with a
   package-name HOME allowlist), and `ThemeProvider`'s authority follows it via
   `${applicationId}`. The phone hard-codes `com.gathin.tvhome` everywhere
   (`LeanConfig.PACKAGE/HOME/URI/PATH`: provider URI, force-stop, fallback copy path).
   With a renamed launcher the settings write fails visibly ("The TV would not take the
   settings") rather than writing anywhere wrong. The property is mentioned in no
   README/BUILD text, so reaching this needs discovering it in the build file; fixing it
   means either documenting the limitation or parametrizing the phone, a product choice
   not taken here.
2. **`launcher/build-and-install.sh`/`.ps1` still cannot run in this tree** (pass 1
   found-not-fixed 5, re-checked unchanged): both drive a sibling `../tools/` that is
   absent here, and upstream comments in `config.xml` still point at `tools/theme.sh`
   and friends. The documented clean-checkout paths (root `build.sh`, CI) do work —
   verified below, including from a zip-only copy — so this was left as recorded.
3. **Release APKs are debug-signed.** Re-signing with a real keystore would stop updates
   installing over existing installs (users would have to uninstall first, losing
   preferences), and no keystore may live in the tree. The READMEs already state this
   tradeoff plainly; left as the documented choice.
4. **The phone's ADB private key sits in plain `MODE_PRIVATE` preferences**, not a
   KeyStore-backed store, and signing uses `SHA1withRSA` — the latter is what the ADB
   protocol's challenge expects, not a free choice. Backup extraction is already closed
   (`allowBackup="false"` in both manifests) and every preference read in both apps is
   `MODE_PRIVATE` (searched); extracting the key needs root or physical access, at
   which point the TV's Allow prompt is the remaining control anyway. A KeyStore
   migration is beyond a smallest fix.
5. **`InputsRequestActivity` (exported `VIEW_INPUTS`) is triggerable by any app once an
   owner enables `handle_view_inputs`.** It reads no extras and only brings Home forward
   with its Inputs menu open — an annoyance popup, no privileged action — and a
   permission gate would break the system action it exists to answer. Accepted as-is.

## Restated as correct (read, deliberately unchanged)

- **Arrow-pattern lock — untouched**, as in both earlier passes; `folders` and
  `pin_lock` remain `true`. Its stored-hash strength is the threat model its own docs
  state (a household lock, useless against ADB), and this pass changed none of it.
- **Clean-checkout buildability.** From a plain copy of the tree, `bash build.sh`
  succeeded; from a zip-only copy (`build.sh` + `lean-tv-source.zip` with both
  `gradlew` files at mode 0644) it also succeeded, because every documented entry point
  invokes `sh ./gradlew`/`gradlew.bat`, so a lost exec bit cannot block the build. Both
  wrapper jars are byte-identical, Gradle is pinned at 8.9 with a SHA-256, and the CI
  workflow's skip-when-absent behaviour matches what `AGENTS.md` claims.
- **Exported components.** Launcher: `MainActivity` (HOME, necessarily exported),
  `HomeKeyService`/`ClockDream`/`GuardRevival` behind their system bind permissions,
  `ThemeProvider` and `GuardConfig` behind `WRITE_SECURE_SETTINGS` (adb shell only),
  everything else `exported="false"`. `ThemeFiles` allowlists provider paths by exact
  segment match plus an image-name pattern with a dotfile guard, so no URI reaches
  outside the theme directory. Phone: one exported LAUNCHER activity, no intent-data
  handling at all. Built-APK permission dumps confirm the manifests: launcher has no
  `INTERNET`; phone holds only `INTERNET` + the two Wi-Fi permissions it uses.
- **Intent handling in the launcher.** The exported Home screen's settings intent goes
  through the pin gate (`ifSettingsUnlocked`); the library/inputs actions read only the
  action string and trust no extras; settings results are consumed only from its own
  `startActivityForResult`.
- **Phone shell handling.** Every shell call site was traced: `launch()` and all `Clean`
  list codecs validate package names against `[A-Za-z0-9_.]+`; `LeanConfig` interpolates
  only fixed constants and single-quotes its JSON write with the same close-escape-reopen
  idiom fixed in pass 1; `AdbClient.escape()` keeps its whitelist. Neither app uses
  `Runtime.exec`/`ProcessBuilder`; the launcher runs no shell at all.
- **Credential storage.** No `MODE_WORLD_READABLE` anywhere, no hard-coded secret in
  app code (searched), no keystore/APK/properties file in the tree, release builds not
  debuggable by default.
- **Doc claims spot-checked and accurate as they stand:** test counts (329/18, re-run
  below), `minSdk` 26 / `targetSdk` 34 and versions 4.0 (13) / 1.0 (1) and labels (badging
  on the built APKs), the phone README's scan/clean/customize claims against
  `Discovery`/`Clean`/`LeanConfig`, and its "three tries" reconnect loop in
  `MainActivity`.

## Test and build results (exact), third pass

Environment: Temurin JDK 17.0.21.1 (`/home/hay1/jdks/jdk17`), Android SDK at
`~/Android/Sdk` (platform android-34, build-tools 34.0.0), `--no-daemon`. No emulator.

Baseline (pre-fix tree, plain copy, `bash build.sh` then
`testReleaseUnitTest lintRelease` per app):

- launcher: **329 tests, 0 failures, 0 errors, 0 skipped** (46 suites); APK 618,302 B
- phone: **18 tests, 0 failures, 0 errors, 0 skipped** (4 suites); APK 31,684 B
- lint: **0 errors** both apps (launcher 109 warnings / 143 information; phone 31 warnings)
- `aapt dump xmltree` showed `BROWSABLE` on `AppLaunchActivity` (fix 1's evidence)

Zip-only simulation of the fixed tree (gradlew files at 0644 inside the zip):
`bash build.sh` unpacked and finished **BUILD SUCCESSFUL** for both apps.

Final (fixed tree, in the zip-built copy, `testReleaseUnitTest lintRelease assembleRelease`
per app):

- launcher: **329 tests, 0 failures, 0 errors, 0 skipped** (46 suites) — BUILD SUCCESSFUL
- phone: **18 tests, 0 failures, 0 errors, 0 skipped** (4 suites) — BUILD SUCCESSFUL
- lint: **0 errors** both apps; counts unchanged (launcher 109 W / 143 I, phone 31 W)
- APKs: launcher **618,262 B**, phone **31,684 B**; badging unchanged
  (`com.gathin.tvhome` 4.0 (13) / `com.gathin.leantv.remote` 1.0 (1), labels as documented)
- `BROWSABLE` absent from the merged manifest; `VIEW` retained on `AppLaunchActivity`

## Unverified (plainly), third pass

- No app was run on a device or emulator (instructed not to start one). Fix 1 rests on
  the intent-resolution reasoning above plus the manifest dumps; the Home Assistant
  `market://launch` path was not exercised against a real TV or that service.
- `build.ps1` and `launcher/build-and-install.ps1` were not run (no PowerShell on this
  machine); the `.ps1` root script mirrors `build.sh` line for line and is recorded as
  inspected-not-run.
- Only JDK 17 was tested (the documented JDK); other JDKs were not tried.
- The exec-bit mode stored in git cannot be checked from this copy (no `.git` here);
  builds were proven with the bit both present and absent via the `sh ./gradlew` path.
- Visual/UI behaviour was not exercised in this pass either.
