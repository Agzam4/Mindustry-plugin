---
name: add-command
description: >-
  Use this skill when adding a new Mindustry server, admin, player, or bot
  command in src/agzam4/commands/ and wiring its permissions.
---

# Adding a New Command

## Steps

1. **Choose the right package** under `src/agzam4/commands/`:
   - `admin/` — admin-only in-game commands
   - `server/` — server console / privileged commands
   - `players/` — player commands
   - `any/` — commands available to any sender
2. **Implement `CommandHandler<T>`**:
   - Extend `agzam4.commands.CommandHandler<T>`.
   - Set `parms` and `desc` in constructor; `text` defaults to the lowercase class name without `"command"` suffix.
   - Implement `command(String[] args, CommandSender sender, T receiver, ReceiverType type)` and optionally `complete(...)` for tab completion (`completePlayers()`, `completeTeams()`).
   - Use `CommandHandler.require(...)` for concise validation + early return.
3. **Wire permissions**:
   - If the command needs a granular permission, add an enum constant to `agzam4.commands.Permissions` and check `Admins.has(...)`.
4. **Register the command**:
   - Add it to `AdminCommandsRegistrar.register()`, `PlayerCommandsRegistrar`, or `BotCommandsRegistrar`.
5. **Verify**:
   - Run `./gradlew compileJava --no-daemon`.
   - If permission or parsing logic is non-trivial, add/run a targeted JUnit test in `tests/`.
