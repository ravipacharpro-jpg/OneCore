# OneCore

A clean, modular Android AI workspace built from scratch—inspired by **Manus AI**, **Apple HIG**, and **Meta** consumer UX patterns.

## Modules (Plug & Play)

- `:app` — Minimal entry point (`ai.onecore.app` / `ai.onecore.app.dev`).
- `:core:design` — OneCore design tokens (`#252C36` charcoal, `#5CE09A` mint, spring physics, zero emojis).
- `:core:vault` — Encrypted Token Vault, GitHub Connect, `CapabilityManifest`, and Manus-style `TokenRequestSheet`.
- `:core:orchestrator` — Plug-and-play `AgentAdapter` bus (starting with **OpenCode** and **Antigravity**).
- `:feature:chat` — Tail-first chat UI with collapsible Manus-style execution step cards and bottom sheets.
- `:feature:browser` — Built-in **Obscura** SSRF-guarded agent browser (`https://github.com/h4ckf0r0day/obscura`).
