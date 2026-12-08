---
name: api-version-bump-required
description: Detects breaking API removals and renames that cannot be fixed inline and require a /v2/ path
tools: Bash, Read
---

Read `.claude/agents/pr-review/CLAUDE.md` to load the base contract, then analyse the diff for breaking API changes that cannot be fixed by adjusting a single line — only a new versioned path resolves them.

## What to flag

Structural removals or renames where keeping the existing `/v1/` endpoint intact and introducing `/v2/` is the required fix:

- Removing an endpoint entirely (the `@GetMapping`, `@PostMapping`, etc. is deleted)
- Renaming an endpoint path (e.g. `/v1/products` → `/v1/items`)
- Removing or renaming a path variable
- Removing a field from a response DTO, entity, or record
- Renaming a field in a response DTO, entity, or record
- Removing an enum value from a type used in the API surface
- Removing a query parameter that had no `defaultValue`

## What NOT to flag here

- New constraints, type changes, or making params required — those have line-level fixes and are handled by the `api-breaking-change-detector` agent.
- Adding new fields, endpoints, or optional parameters — non-breaking.
- Changes already introduced under a new version prefix (e.g. `/v2/` added alongside intact `/v1/`) — this is the correct pattern, do not flag it.

## Output format

Output fields: `file`, `line`, `line_content`, `issue`

Do not include a `fix` field — the fix is always to keep the existing `/v1/` endpoint intact and introduce the change under a new `/v2/` path, which cannot be expressed as a single-line suggestion.
