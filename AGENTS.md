# AGENTS.md

## Project Overview
Spartial Music is an open-source Android music player (GPL-3.0-or-later) built
around a pluggable `MusicSource` interface, so the player never knows where a
track came from. Package `app.nodes`, with integrations for Last.fm and Spotify.

## Tech Stack & Architecture
- **Language / Runtime:** Kotlin 2.x / JVM 17, Android (minSdk 26, targetSdk 36)
- **Framework / UI:** Jetpack Compose (Material 3), Media3, Room, Hilt
- **Build System:** Gradle (Kotlin DSL)
- **Architecture:** MVVM with a layered core (`core/` domain, sources and integrations; `ui/` and `playback/` presentation)

## Build & Verification Rules (Strict)
- **Do NOT compile, run debug builds, or execute tests locally.**
- Never run build or test commands such as `./gradlew assembleDebug`, `./gradlew build`, `./gradlew test`, `npm run build`, or `cargo test`.
- Rely on static code inspection, syntax verification, and clean code structure rather than local compilation or test execution.
- All builds and automated checks are handled externally (e.g., via CI/CD workflows).

## Coding Conventions
- Follow standard idioms and formatting rules for Kotlin and Jetpack Compose.
- Keep functions small, modular, and single-responsibility.
- Prefer explicit types, clear naming, and descriptive error handling over silent catches.
- Avoid hardcoding secrets, API keys, or environment-specific paths; use configuration files or environment variables.
- Do not introduce new third-party dependencies unless strictly necessary and lightweight.

## Git & Workflow Rules
- **Commits:** Use Conventional Commits (`feat:`, `fix:`, `refactor:`, `chore:`, `docs:`).
- **Scope:** Keep changes tightly scoped to the requested feature or bug fix. Do not refactor unrelated files without asking.
- **Documentation:** Update relevant docs or comments when modifying public APIs or configuration options.

## Boundaries & Safety
- **No Local Execution:** Do not run compilers, test runners, emulators, or build scripts.
- Never commit `.env`, signing keys, `local.properties`, or sensitive credentials.
- Do not modify CI/CD workflows (`.github/workflows/`) or lockfiles unless explicitly instructed.
- Ask for confirmation before running destructive commands or altering database/storage schemas.