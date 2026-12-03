---
name: add-api-endpoint
description: >-
  Use this skill when adding or modifying HTTP REST or SSE endpoints in
  src/agzam4/api/endpoints/ and updating the generated TypeScript API client.
---

# Adding or Updating an HTTP API Endpoint

## Steps

1. **Locate or create the router** under `src/agzam4/api/endpoints/` (e.g., `ApiMaps.java`).
   - Annotate the class with `@Router("/your-prefix")` (`agzam4proc.apt.api.ApiAnnotations.Router`).
   - Define DTOs as `public static class` annotated with `@Type`.
2. **Add the endpoint method**:
   - Use `@Post` (or `@SseEndpoint` / `@SseProcessor` for SSE) from `agzam4proc.apt.api.ApiAnnotations`.
   - Inject dependencies from `agzam4gen.api.dependencies.*` (`@Auth PlayerInfo info`, `@Body`, `@BodyParm`, `@HeaderParm`, `@ChunkedEncoding`) and `@Parm`.
3. **Enforce access control**:
   - Require `@Auth PlayerInfo info` for any non-public endpoint.
   - Check `Admins.has(info, Permissions.xxx)` and fail fast if unauthorized.
   - Use `SensitiveData` when returning/resolving player identifiers if raw UUIDs/IPs should be masked.
4. **Regenerate Java & TypeScript bindings**:
   - Run `./gradlew compileJava --no-daemon` from the repo root.
   - Verify generated files in `gen/agzam4gen/api/` and `web/src/api/gen/` (do NOT edit them manually).
5. **Verify `web/`** (if frontend callers were updated):
   - Run `cd web && npm run build && npm run lint`.
