# Java Style, Safety & Performance Rules

Apply these rules whenever editing files under `src/`, `processor/`, or `tests/`.

## Codestyle (Strict — Match Existing Repo Style, NOT Standard Java Style)

- **Constants (`static final`)**: Always use `camelCase`, **NEVER** `UPPER_SNAKE_CASE`.
  - Good: `private static final int maxCodeBytes = 1024 * 100;`
  - Bad: `private static final int MAX_CODE_BYTES = 1024 * 100;`
- **Control flow spacing**: **NO space** after `if`, `else if`, `switch`; **space** after `for`, `while`, `catch`.
  - Good: `if(x == null) return;`, `} else if(y > 0) {`, `switch(mode) {`, `for (int i = 0; i < n; i++) {`
  - Bad: `if (x == null) return;`, `} else if (y > 0) {`, `switch (mode) {`
- **Indentation**: Use tabs (`\t`) for indentation in Java files.
- **Collections & Utilities**: Prefer Arc/Mindustry primitives (`arc.struct.Seq`, `arc.struct.ObjectMap`, `arc.util.Strings.format("@", ...)`, `agzam4.utils.Log`) over heavy Java stream pipelines or third-party collections.
- **No bloat**: Keep classes and methods concise and direct. Match existing static-helper / spec patterns instead of inventing new frameworks or layers.

## Security & Access Control

- **Commands**: Register in the appropriate registrar (`AdminCommandsRegistrar`, `PlayerCommandsRegistrar`, `BotCommandsRegistrar`). Check `Permissions` / `Admins.has(...)` before privileged actions.
- **HTTP API**: Require `@Auth PlayerInfo info` on protected endpoints and check `Admins.has(info, Permissions.xxx)`. Never trust client-supplied identity fields.
- **Sensitive Data**: Use `SensitiveData.insertOrGet(..., SensitiveType.uuid)` and `SensitiveData.resolve(id)` in MCP tools / API responses where raw UUIDs or IPs should not be exposed.

## Memory (<1 GB VDS) & TPS

- Avoid unbounded `Seq`/`ObjectMap`/arrays in static fields; bound or evict caches.
- Never run blocking I/O (SQLite queries, HTTP requests, file reads) on Mindustry's main update/event thread.
- Do not sacrifice server TPS with excessive allocations or expensive loops on per-tick/block/unit events.

## Generated Code & Verification

- Never edit `gen/` (`agzam4gen.*`) manually.
- After Java changes, verify compilation with `./gradlew compileJava --no-daemon`.
- Run JUnit tests targeted to the affected area (e.g., `./gradlew test --no-daemon --tests "agzam4.roles.RoleResolverTest"`).
