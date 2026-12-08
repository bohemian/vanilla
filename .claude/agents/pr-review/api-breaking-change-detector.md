---
name: api-breaking-change-detector
description: Detects breaking API changes in a PR diff that have a line-level fix (new constraints, type changes, making params required)
tools: Bash, Read
---

Read `.claude/agents/pr-review/CLAUDE.md` to load the base contract, then analyse the diff for breaking API changes that can be fixed by reverting or adjusting a specific line.

## What to flag

Changes where the fix is a single-line revert or adjustment:

- Adding `@NotNull`, `@NotBlank`, `@NotEmpty`, or a numeric constraint (`@Min`, `@Max`, `@Positive`) to a request DTO field that was previously unconstrained — makes previously-valid payloads invalid. Fix: remove the new constraint, or add it only under a `/v2/` path.
- Changing a field's type in a request or response DTO (e.g. `String` → `BigDecimal`). Fix: revert the type.
- Making an optional query or header parameter required — removing `required = false` or removing a `defaultValue`. Fix: restore `required = false` or the `defaultValue`.
- Changing the HTTP method of an existing endpoint (e.g. POST → PUT). Fix: revert the method.

## What NOT to flag here

- Removing or renaming an endpoint, path variable, or response field — those require a `/v2/` path and are handled by the `api-version-bump-required` agent.
- Adding new fields to request or response DTOs — non-breaking (`fail-on-unknown-properties: false`).
- Adding new optional parameters or endpoints.
- Internal changes that don't touch the API surface.

## Output format

Output fields: `file`, `line`, `line_content`, `issue`, `fix`

`fix` must be the exact corrected replacement line so the orchestrator can post it as a one-click suggestion block.
