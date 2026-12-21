This is a repo for Android app that lets me connect with my agent sessions remotely, from my phone. It should work with tailscale and assume sessions run inside tmux. It is basically a simplified termius with the majority of the features removed, but less typing to inspect and connect my agentic sessions.

My flow is agentic harnesses running in terminal - be it codex, claude code or pi.

- on open, the app should have a reminder to turn on tailscale (if not connected)
- if tailscale is connected, it should list all the available tmux sessions, grouped by devices
- on entering a tmux, the mobile user should be able to see the terminal as on the PC
- the user should be able to type inside with regular mobile keyboard
- there should be a "shortcut" pane of configurable special characters and combinations that are useful for PC but not on mobile (i.e. Escape, ctrl+d, pageup/pagedown - whatever the user wants)
- there's no need for streaming the answers; you can visualize the answer once it's ready to avoid too much traffic
- I should be able to scroll with fingers - up and down through the chat, fingers are just for scrolling, no selection (other than the terminal chat - effectively always selected)
- the terminal should have some session history stored locally so that scrolling is seamless

Android studio is available under `/opt/android-studio/bin/studio.sh`

## Concepts

Tap the picture beside Settings. The gallery starts on the current session’s machine. Pick a project, then tap **Latest** or a thumbnail. Back returns to the gallery, then the terminal. The gallery updates every five seconds while open, even if the machine has no tmux sessions.

On each publishing machine, install `uv` and Chrome or Chromium, then run once from this checkout:

```sh
mkdir -p ~/.local/bin
ln -s "$PWD/concept" ~/.local/bin/concept
```

From any project:

```sh
concept publish mockup.html
concept publish ./*.webp --title 'Logo options'
concept publish ./mobile-preview --project 'Storefront'
```

The project defaults to the current Git root’s name. Publish a self-contained HTML file, an image, or a dedicated directory with `index.html` and its assets. A directory includes all supported static files, not just linked ones. Keep private data out. Hidden files and `node_modules` are skipped; symlinks and repository roots are refused. Each snapshot is limited to 512 files and 16 MiB. Bundle scripts, fonts and images locally: the viewer has no network access.

Snapshots stay in `~/.local/share/muxmote/concepts` on that machine. Muxmote reads them over its existing SSH connection. No web server or Tailscale Serve configuration is needed.

For automatic publishing, add this to your agent instructions: “When I ask to see a design concept or image, also run `concept publish <file-or-directory> --title '…'` and tell me where to find it in Muxmote.”