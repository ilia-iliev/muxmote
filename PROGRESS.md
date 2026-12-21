# Muxmote progress

The spec is in `APP.md`. This file is the handoff between sessions, so keep it current.

## Status (2026-10-12)

Every feature in the spec is implemented.
- **Tests:** 196 JVM tests pass. They cover real tmux both locally and through a Docker sshd.
- **Emulator:** it was checked against the Docker sshd.
- **Not tested yet:** a real phone on a real tailnet (see To do).

## Decisions (made with the user)

- **Hosts:** a manual list with name, address and user. The address can be MagicDNS or an IP, optionally `host:port`. The app doesn't use the Tailscale API.
- **Auth:** Tailscale SSH. JSch uses only the SSH "none" method, so there are no keys. Every host except literal private-LAN/loopback IPs is reached only through the tailnet `Network`, so DNS and traffic can't leak. When Tailscale is off the app fails fast. Every host needs `sudo tailscale set --ssh`.
- **Host keys:** pinned on first use (like OpenSSH `accept-new`) in `filesDir/known_hosts/<hostId>`; a changed key fails with `HostKeyChanged`. This covers LAN IPs, subnet routes and exit nodes, where WireGuard doesn't authenticate the far end. Deleting a machine and adding it again trusts its new key. The prompt answers fail closed if JSch rewords them.
- **Width:**
  - While you view a session, its tmux window is resized to the phone. Switching tabs keeps that size; when the app leaves the foreground, `PhoneWindows` hands every window it sized back to the PC with `set-option -wu window-size`.
  - Why not on each tab switch: Claude Code repaints its last message at the new width on every resize, and the old copy stays in tmux's own scrollback. Two resizes per visit left two extra copies each time (the duplicated history bug). Opening and leaving the app still adds one pair.
  - The rows are computed with the keyboard hidden; the columns always follow the layout.
  - A per-session app-level lock (`SessionLocks`) serializes the scrollback save, the hand-back and the next view.
  - `PhoneWindows` tracks windows by tmux id (`#{window_id}`), not by session, so switching the session to another window on the PC still hands back the one the phone resized.
  - A window is added to `PhoneWindows` before its resize is sent. Leaving the app cancels the poll, and a resize already in flight still lands on tmux, so registering it after the reply left that window phone-sized on the PC.
  - A hand-back that fails on the link stays queued for the next time the app leaves. One tmux refuses (the window is gone) is dropped.
- **No streaming:**
  - The app polls about once a second. `snapshot.sh` hashes the capture and prints `=` when nothing changed.
  - A normal poll fetches a 30-row tail and widens to 300, then 3000, then the full history only when the merge can't align.
  - The first sync fetches up to `MAX_HISTORY` (10k) rows.
  - JSch offers zlib compression, but Tailscale SSH offers none.
- **Input:**
  - A text field. Send pastes the text as a bracketed paste through a per-command buffer (`muxmote-$$`), then presses Enter.
  - An empty send presses Enter unless it deletes an imported draft. Only the Send button and hardware Enter send; the soft keyboard's Enter and Shift+Enter insert a newline (a pasted LF, which Claude Code and most TUIs read as a newline).
  - The phone picks up visible drafts from Pi, Claude Code and Codex without overwriting phone edits. tmux exposes the screen, not the input buffer, so wraps come through as displayed and collapsed pastes aren't imported.
  - Send checks for a draft in the terminal again, even if the first poll hasn't reached the phone. For imported text it also checks that the same pane still has an editable prompt. If it can't clear the prompt, it keeps the phone text and shows an error.
  - Sends run in call order.
  - Each session keeps its unsent text in `Drafts` (app memory, not disk), so it survives tab switches and backgrounding but not a closed app.
  - The shortcut bar sends tmux key names with `send-keys --`.
  - All tmux commands run with `tmux -u`, so non-ASCII session names work under the C locale.
- **Images:**
  - There are two ways in: the first chip in the shortcut bar opens the system photo picker, and the input field accepts image content from the keyboard (Gboard clipboard, GIFs, stickers) through `contentReceiver`. That needs the state-based `TextField`.
  - The phone scales the image to a 1568 px long edge (Claude's limit) and re-encodes it as PNG. `Tmux.upload` writes it to `/tmp/muxmote/<time>-<pid>.png` with umask 077 and noclobber, then the path goes into the input field at the cursor.
  - `Shell.run` takes stdin as bytes.
- **Concepts:** the picture in the top bar opens the current machine’s gallery (the lower picture still uploads images). See `APP.md` for `concept publish`. The publisher renders a thumbnail with Playwright, writes a ZIP of the static files, and appends one line to `index.jsonl`. `Concepts` reads only the new lines over SSH, then thumbnails for visible tiles and the selected ZIP via `SshShell.runBytes`. `ConceptViewer` serves the selected snapshot from memory to a WebView with a private origin, no native bridge and no file, content or network access. No URLs from the page reach the shell.
- **New sessions:** the `+` chip, first in the shortcut bar, runs `Tmux.newSession` on the current machine and opens it. It starts in the machine's optional directory (blank is home; a leading `~` is expanded) and tmux names it.
- **File mentions:**
  - The `@` chip, or typing `@` at the start of a word, opens `FilePicker` over the terminal. Its search field takes the focus, so the keyboard stays up. The best match sits just above the field, and the keyboard's Go key picks it. Picking inserts `@path ` and focuses the input again; Back closes the picker, and a typed `@` stays.
  - `Tmux.files` runs `files.sh` in the pane's `pane_current_path`. In git it lists files that aren't ignored (`ls-files -co --exclude-standard`), with changed ones first; elsewhere it uses `find`, skipping hidden paths. It lists at most 20k files, fetched each time the picker opens.
  - `FileMatch` adds the parent directories as `dir/`. An empty query shows the changed files. Otherwise the ranking goes: name starts with the query, then name contains it, then path contains it, then the path has its letters in order. Shorter paths win ties.
- **Scrollback:**
  - The phone keeps its own copy of up to 10k lines in `filesDir/panes/<hostId>/<session>.json`, with a versioned format and atomic saves.
  - `PaneCache` also keeps the last 8 panes in memory. A new `TerminalModel` starts with those lines and the list starts at the bottom, so switching to a recent tab draws on the first frame with no disk read.
  - `History.merge` aligns rows by content.
  - When the width changes, the local history is replaced with the reflowed remote history.
  - `clear` folds the last screen into the local history.
  - While the alternate screen is on, only the screen is updated. Claude Code's `"tui": "fullscreen"` setting uses the alternate screen, so tmux (and the app) get no scrollback. The user turned it off.
  - Cache files for deleted hosts are pruned.
  - `allowBackup` is off and `data_extraction_rules.xml` excludes everything from device-to-device transfer too, because the cache may hold secrets.
- **No home screen:** the app opens straight into the most recently opened session. The top bar is the session tabs with settings on the right, and a red dot before settings when some machines fail to load (tap it for the errors). There's no back arrow, and Back leaves the app (or closes settings). With nothing to open (first run, or its machine deleted), `SessionsScreen` shows why: no machines, or each machine's status. While Tailscale is off, `TailscaleOverlay` grays out every screen but settings with a large "Tap to enable Tailscale" that opens the Tailscale app. The first session to load then opens by itself.
- **Session tabs:** a horizontally scrollable row of every host's tmux sessions in host and tmux order. Switching never reorders them, and the bar's scroll state lives in `MainActivity`, outside the keyed screen, so it doesn't jump back. The app starts on `Settings.last`. Names have a 6-character budget: trailing digits stay visible and the start fills the remaining space (`gemma_4_737` → `gem737`); without trailing digits, only the first 6 are shown. A name that several hosts have gets the host's `hostTag` (last part of the IP, else the short name), e.g. `muxmot(86) | muxmot(100)`. Tapping one switches; `MainActivity` keys the screen by session so the old one hands its window back.
- **Killing sessions:** long-press a tab for its menu, then "Kill session" and confirm. `Tmux.kill` runs `kill-session` on that tab's host, and the tab goes away (the app moves on if it was open). The menu opens on the press, not the release: the tab's click consumes a release in place, so `detectDragGesturesAfterLongPress` reports a cancel. Dragging past the touch slop closes the menu and reorders as before. A failed kill keeps the dialog open with the error.
- **Ended sessions:** after a failed terminal poll, the app checks the host's session list. If the current session is gone, it saves the scrollback, removes the tab and opens the first remaining session (or the host status screen when none remain). It clears the saved last session when nothing is open. Network and command failures keep the tab open and show their errors.
- **Finished answers:** when you send from the phone and then switch tabs, `Finished` watches that pane (a `cksum` of the visible rows once a second, after its scrollback is saved). If it changes and then stays still for 5 s, the tab gets an amber dot until you open it. A pane that was already still ends the watch without a dot, and coming back before the answer ends cancels the watch but keeps the prompt pending. Agents redraw a spinner or timer while working, which is what keeps the pane changing.
- **Adding a host:** only the address and user are required. The user is pre-filled from the last host, and a blank name becomes the short hostname (`shortName`). When nothing answers on the SSH port, the error is `SshOff`, which gets the same `tailscale set --ssh` hint as `AuthFailed`.
- **Look:** always dark, in the logo's graphite (`#16191F`, also the terminal background) and amber (`#F0B35B`) — no Material You. Hosts are rounded panels with a status dot; session names and addresses are monospace. Terminal tabs are pills, shortcuts are keycaps, the input is a rounded field with an amber send button. Shared pieces live in `ui/Styled.kt`; `ic_logo` is the launcher foreground cropped.
- **Stack:** Kotlin, Compose/Material3, JSch (`com.github.mwiede:jsch`), kotlinx.serialization. There's no nav library; `MainActivity` keeps the open session (`Opened`) and a settings flag in `rememberSaveable` and handles config changes itself.

## Architecture

- `term/`: pure model code.
  - `Line`/`Style` and `PaneState`.
  - `Ansi` is the SGR parser: 16/256/truecolor, ignores 58, draws ACS box characters via SO/SI, handles hidden.
  - `History.merge`.
- `remote/`:
  - `Shell` is the interface.
  - `SshShell`: JSch, one session per host with an exec channel per command; 10 s timeouts; `MainActivity.onStart` makes every shell reconnect, since a link that died while the app was away would otherwise hang each command for 10 s (stale view on reopen); typed errors `AuthFailed`, `HostKeyChanged`, `SshOff`, `TailscaleOff`, `ConnectionLost` and `ChannelRefused`.
  - `Tmux`: the commands, plus `app/src/main/resources/snapshot.sh`.
  - `PaneMirror`: `sync()` pulls a snapshot and merges it into `PaneState`.
- `data/`:
  - `Settings(Store)`, with `PrefsStore` for SharedPreferences.
  - `PaneCache(dir)`.
- `net/Tailscale.kt`:
  - Tracks the VPN network and its link addresses through the network callback, on the main looper.
  - Exposes `connected` and `network`.
  - `needsTailnet(host)` decides which hosts must go through the tailnet.
  - Opens the Tailscale app or its store page.
- `Connections.kt`: one shell per host. It replaces or closes the shell when the host is edited or deleted.
- `MuxmoteApp`: the container. It holds settings, pane cache, Tailscale, connections, session locks, and the app scope.
- `ui/`:
  - `SessionsModel` (every host's sessions, owned by `MainActivity`) and `TerminalModel` are plain classes with no Android dependencies, tested on the JVM against real tmux.
  - The screens are thin: `SessionBar` (the shared top bar), `SessionsScreen`, `TerminalScreen` (`followTop` and `Grid.resized` are pure helpers), and `SettingsScreen`.
  - `Remote.kt` maps errors to messages.

## Environment

- SDK: `~/Android/Sdk`. Install packages with the `android` CLI (`android sdk install …`).
- Build: `export JAVA_HOME=/opt/android-studio/jbr; ./gradlew :app:assembleDebug`
- Publisher tests: `uv run test_concept.py` with Chrome or Chromium installed.
- Tests: `./gradlew :app:testDebugUnitTest`.
  - `TmuxTest` and `TmuxCommandsTest` run every case twice, as `[local]` (real local tmux on an isolated `TMUX_TMPDIR`) and as `[ssh]`. The `[ssh]` run goes through `SshShell` to a Docker sshd+tmux (`app/src/test/docker`; user `test`, "none" auth like Tailscale SSH).
  - The JUnit rule `SshServer` starts a per-JVM container on a free port. Without docker, the `[ssh]` cases are skipped.
- Manual SSH target: `docker build -t muxmote-sshd app/src/test/docker && docker run -d --rm --name muxmote-x -p 127.0.0.1:22030:22 muxmote-sshd`. From the emulator, add host `10.0.2.2:22030` with user `test`.
- Emulator: AVD `muxmote` (API 36). Boot/stop with a script in the previous session's scratchpad: `emulator -avd muxmote -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot-save`. Use `~/Android/Sdk/platform-tools/adb`; the `/usr/bin/adb` on PATH is a different version. A spare AVD `muxmote2` exists.
- The repo is a local git repo with branch `main`. Parallel agents worked in `.claude/worktrees/` (ignored).
- tmux on this PC is `~/.local/bin/tmux` 3.6b.

## To do

1. **Enable Tailscale SSH on your hosts.** You must run `sudo tailscale set --ssh` on each host, including this PC (`RunSSH` is false here). Then check `MUXMOTE_SSH_HOST`-style access from the phone.
2. **Install on the phone** (moto-g86 on the tailnet) with `./install`. It builds, then installs over adb if a phone is plugged in, or else sends the APK with Taildrop to the first online Android peer. Taildrop needs `sudo tailscale set --operator=$USER` once. The tailnet policy's `ssh` rule must use `"action": "accept"`, because "check" mode needs a browser step that the app doesn't handle. Then check:
   - Tailscale detection (the link addresses of a VPN owned by another app are expected to be visible);
   - JSch kex against Tailscale SSH;
   - that the socket factory bound to the tailnet `Network` works;
   - Claude Code / codex / pi submitting on paste followed by Enter. If one doesn't, add a short sleep before `send-keys Enter` in `Tmux.submit`.
3. **Optional:** self-heal the window size. Add `#{window_width}x#{window_height}` to the snapshot header and re-apply the resize when it doesn't match. The lock already covers our own races; this would cover other resizers.

## Known limits

- An upload must finish within the 10 s command timeout. A 1568 px PNG is usually 50–800 KB, which could be too slow on a weak mobile uplink.
- Minor UI issues found in the final QA:
  - "Jump to bottom" can be ignored if you tap it during a fling. That's the likely cause, but it isn't confirmed.
  - A sliver of the row above shows at the top, because the row count rounds down.
  - The refusal message shows the reason code as a number.

- Only the session's current window and its active pane are shown and resized. The cursor isn't drawn.
- Sessions you visited stay phone-sized on the PC while the app is open.
- The photo picker sends the app to the background, so picking an image hands the windows back and resizes them again.
- Leaving the app within 5 s of leaving a tab whose agent had already finished can give that tab a false amber dot, as the hand-back redraw looks like an answer.
- If the phone dies while viewing, the PC window stays phone-sized until the app next leaves the foreground, or until you run `tmux set -wu window-size`.
- Rows tmux drops at `history-limit` between two polls can't be recovered. If the width changes after the remote history has rotated past the cached rows, those old local rows are dropped.
- Tailscale SSH has no compression. The first full sync is about 350–550 KB for a 10k-row history.

## Release

- `./gradlew :app:bundleRelease` builds a signed AAB. The upload key is `~/.android-keys/muxmote-upload.jks` (alias `upload`); its path and password are in `~/.gradle/gradle.properties`. Play App Signing holds the app key.
- `./release` does it all: bumps `versionCode` and the minor `versionName` (counting from the committed values, so a rerun after a failure reuses the number), builds the AAB, publishes it to the `internal` track with commit subjects since the last `v*` tag as notes, then commits the bump and tags `v<name>`. It needs a Play service account key at `~/.android-keys/play-service-account.json`.
