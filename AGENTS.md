# AGENTS.md

Repository guidance for AI coding agents working on **Mindustry-plugin**.

## Architecture

This repository is a multi-component Mindustry server platform targeting lightweight VDS deployments (<1 GB RAM total):

- `src/agzam4/` — Core Java 17 Mindustry plugin (`AgzamPlugin` entrypoint): commands, permissions/roles, HTTP REST/SSE API (`api/`), Telegram bot (`bot/`), MCP server (`mcp/`), SQLite persistence (`database/`), anti-grief, moderation, maps, arts, and custom events.
- `processor/src/agzam4proc/` — Gradle `:processor` subproject. Compile-time annotation processor generating:
  - Java routing/DI/config/MCP glue into `gen/` (`agzam4gen.*`)
  - TypeScript API client into `web/src/api/gen/` (via `-AtypescriptOutDir`)
- `tests/` — JUnit 4 unit tests (`tests/agzam4/...`).
- `web/` — Git submodule (`Mindustry-plugin-web`). React 19 + TypeScript + Vite + Zustand + Wouter + SCSS admin dashboard.
- `proxy/` — Git submodule (`Mindustry-plugin-proxy`). Go 1.26 reverse proxy handling TLS/Let's Encrypt, CORS, and session auth.

## Build & Verification Commands

Run commands from the repository root unless noted.

- **Java compile & codegen** (also updates `gen/` and `web/src/api/gen/`):
  `./gradlew compileJava --no-daemon`
- **Full plugin JAR**:
  `./gradlew build --no-daemon` (outputs `build/libs/config/mods/Mindustry-plugin.jar`)
- **Targeted JUnit tests** (prefer targeted runs over full suite):
  `./gradlew test --no-daemon --tests "agzam4.roles.RoleResolverTest"`
  *(Note: `--no-daemon` avoids Gradle daemon hangs in headless/agent environments.)*
- **Web (`web/`)**:
  `cd web && npm run build && npm run lint`
- **Proxy (`proxy/`)**:
  `cd proxy && go build ./...`

## Core Rules & Guardrails

1. **Security & Access Control (Critical)**:
   - Every new command, HTTP endpoint, or MCP tool MUST enforce explicit permission checks (`Admins.has(info, Permissions.xxx)`, `AdminCommandsRegistrar`, `@Auth PlayerInfo info`, `RoleResolver`).
   - Never expose raw player UUIDs, IPs, or tokens where `SensitiveData` masking is expected (`SensitiveData.insertOrGet` / `SensitiveData.resolve`).
   - Never read, modify, or execute `deploy.sh`, `deploy-server.sh`, or `.env.properties` unless explicitly instructed.
2. **Memory & TPS Balance**:
   - Target server RAM is <1 GB. Avoid unbounded in-memory caches, large buffers, or heavy allocations on Mindustry tick/event hot paths.
   - Do not micro-optimize memory at the expense of server TPS or blocking the main game loop (use async/DB/worker patterns where appropriate).
3. **Consistency & Minimalism**:
   - Do not bloat the codebase. Keep changes focused, concise, and aligned with existing patterns. Avoid unnecessary abstractions, wrapper classes, or speculative features.
4. **Java Codestyle (Strict — Do Not Use Standard Sun/Google Java Style)**:
   - **Constants (`static final`)**: Use `camelCase` (e.g. `private static final int maxSize = 64;`), **NEVER** `UPPER_SNAKE_CASE` (`MAX_SIZE`).
   - **Control flow spacing**: Write `if(...)`, `else if(...)`, `switch(...)` with **NO space** before `(`; keep space in `for (...)`, `while (...)`, `catch (...)`.
   - **Indentation**: Use tabs (`\t`), never spaces.
   - **Utilities**: Prefer Arc/Mindustry primitives (`Seq`, `ObjectMap`, `Strings.format("@", ...)`, `agzam4.utils.Log`).
5. **Generated Files & Submodules**:
   - NEVER hand-edit `gen/` or `web/src/api/gen/` — regenerate them with `./gradlew compileJava --no-daemon`.
   - When modifying `web/` or `proxy/`, remember they are separate git submodules.
6. **Web UI Consistency**:
   - Reuse existing components in `web/src/components/` and SCSS variables in `web/src/styles/variables.scss`. Do not introduce new UI libraries or ad-hoc color/spacing tokens.
