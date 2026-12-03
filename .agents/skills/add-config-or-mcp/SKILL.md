---
name: add-config-or-mcp
description: >-
  Use this skill when adding or modifying @Config specifications (*ConfigSpec)
  or @McpTool methods in src/agzam4/mcp/tools/.
---

# Adding Config Specs or MCP Tools

## Config Specs (`@Config`)

1. Create or edit a `*ConfigSpec` class (e.g., `src/agzam4/roles/RoleConfigSpec.java`) annotated with `@Config("name")` (`agzam4proc.apt.config.ConfigAnnotations.Config`).
2. Declare `public static` fields with defaults and concise Javadoc comments (used for generated config metadata).
3. If post-load normalization/indexing is needed, add `public static void postLoad()`.
4. Run `./gradlew compileJava --no-daemon` to regenerate `agzam4gen.config.*`.

## MCP Tools (`@McpTool`)

1. Add a `public static` method in `src/agzam4/mcp/tools/` annotated with `@McpTool` (`agzam4proc.apt.mcp.McpAnnotations.McpTool`).
2. Write clear Javadoc on the method and `@param` tags — the processor uses them for tool schemas/descriptions.
3. **Security**: Always mask player UUIDs/IPs via `SensitiveData.insertOrGet(..., SensitiveType.uuid)` and resolve via `SensitiveData.resolve(id)`. Never expose raw credentials or unbounded data dumps.
4. Run `./gradlew compileJava --no-daemon` to regenerate `agzam4gen.mcp.*`.
