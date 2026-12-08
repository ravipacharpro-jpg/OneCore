<div align="center">

# OneCore

**An isolated, autonomous AI workspace and coding studio for Android.**

[![Build OneCore Debug APK](https://github.com/ravipacharpro-jpg/OneCore/actions/workflows/ci.yml/badge.svg)](https://github.com/ravipacharpro-jpg/OneCore/actions/workflows/ci.yml)
![Platform](https://img.shields.io/badge/Platform-Android%20ARM64-30D158?style=flat-square)
![Runtime](https://img.shields.io/badge/Runtime-OpenCode%20%2B%20Go%20Bridge-0A84FF?style=flat-square)

</div>

---

## Overview

**OneCore** brings a complete, sandboxed AI engineering environment directly to Android. Powered by **OpenCode**, an isolated Linux runtime, a local Go bridge, and **Obscura** headless agentic browsing, OneCore lets AI agents read, write, execute, browse, and build autonomously inside a clean, mobile-first interface.

---

## Key Features

### Autonomous Coding & Workspace
- **OpenCode Engine Integration:** Built-in local OpenCode runtime with 12+ zero-key models and 338+ configurable providers.
- **Build & Plan Modes:** Toggle seamlessly between **Build** (autonomous execution) and **Plan** (architecture & reasoning) directly from the top bar.
- **Model-Specific Thinking Levels:** Drill-down selector displaying each model's supported reasoning levels (`Auto`, `Low`, `Medium`, `High`, `XHigh`, `Max`).
- **Live Contextual Status & Foreground Service:** Background tasks run uninterrupted with a persistent Foreground Service and collapsible live status indicators (`Analyzing...`, `Editing...`, `Running command...`).

### Shared Agentic Browser (Obscura)
- **Headless Rust Engine (`h4ckf0r0day/obscura`):** Installs the native ARM64 stealth binary into OneCore's isolated runtime.
- **Shared Profile & Cookies:** Persists browser sessions under `files/onecore-home/.obscura` so all agents can share authenticated web sessions without repeated logins.

### Rich Chat, Media & File Actions
- **Multimodal Attachments:** Dedicated **Gallery** and **Files** pickers with composer thumbnails and inline photo previews.
- **In-Chat Image & File Cards:** Generated images render directly inside chat; generated files and `.apk` packages appear as interactive cards with **Open** and **Install** actions.
- **Inline Voice Input & Natural TTS:** Hands-free speech recognition with live pulsing audio feedback and multi-language Hindi/English voice playback.

### Security, Vault & Integrations
- **Encrypted Token Vault:** Secure credential storage with in-chat token request sheets and user-confirmed invalid token removal.
- **Flexible Agent Access Control:** Switch between **Full Access** (autonomous) and **Limited** (interactive Allow / Deny confirmation before sensitive commands or storage access).
- **GitHub & MCP Servers:** Device Flow OAuth + PAT sign-in for GitHub, plus a built-in **MCP Servers** manager (`~/.config/opencode/opencode.json`).
- **Wireless Debugging (ADB) & Cloud Backup:** Zero-IP notification-based 6-digit Wireless ADB pairing and local-first Google Drive chat backup/restore.

---

## Architecture

```text
OneCore Android App (Jetpack Compose)
 ├── app/                  Entry point, AndroidManifest, FileProvider, Foreground Service
 ├── core/design/          Theme tokens, typography, and Markdown/Code rendering
 ├── core/orchestrator/    OpenCode adapter, Go bridge manager, ModuleManager, Obscura, ADB pairing
 ├── core/vault/           Encrypted Token Vault & GitHub Device OAuth
 ├── feature/chat/         Chat screen, Model Picker, Settings, MCP & Cloud Sync UI
 ├── feature/terminal/     Isolated Linux runtime & terminal bridge
 └── native/bridge/        Local Go HTTP bridge (ports 1250 / 1251)
```

---

## Building

OneCore builds cleanly with Gradle or via the included GitHub Actions CI workflow (`.github/workflows/ci.yml`):

```bash
./gradlew :app:assembleDebug
```

The compiled debug APK is output to `app/build/outputs/apk/debug/app-debug.apk`.
