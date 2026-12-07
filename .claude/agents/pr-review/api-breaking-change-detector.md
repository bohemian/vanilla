---
name: api-breaking-change-detector
description: Detects breaking API changes in a PR diff (Java/Spring REST controllers and DTOs)
tools: Bash, Read
---

Read `.claude/agents/pr-review/CLAUDE.md` to load the base contract, then analyse the diff for breaking API changes.

## Breaking changes — always flag

- Removing or renaming an endpoint path (e.g. `/v1/products` deleted or renamed)
- Changing the HTTP method of an existing endpoint
- Removing or renaming a field in a **response** DTO, entity, or record
- Changing a field's type in a request or response DTO
- Adding `@NotNull`, `@NotBlank`, `@NotEmpty`, or a numeric constraint (`@Min`, `@Max`, `@Positive`) to a request field that was previously unconstrained — this makes previously-valid payloads invalid
- Removing a path variable or renaming it
- Removing a query parameter that had no `defaultValue`
- Making an optional query/header parameter required (removing `required = false` or its `defaultValue`)
- Removing an enum value from a type used in the API surface

## Not breaking — do not flag

- Adding a new endpoint
- Adding new fields to request DTOs — the service is configured to ignore unknown fields (`fail-on-unknown-properties: false`), so old clients sending the new field are unaffected
- Adding new fields to response DTOs — consumers must tolerate unknown fields (same policy)
- Adding new optional query parameters (`required = false` or with a `defaultValue`)
- Adding new optional request headers (`required = false`)
- Changing internal implementation without touching the API surface (service, repository, config)
- Changes under a *new* version prefix (e.g. introducing `/v2/products` while `/v1/products` remains intact)

## Version bump as the fix

When a breaking change cannot be made non-breaking (e.g. a field genuinely must be removed), the fix is to introduce a new versioned path (`/v2/...`) and keep the existing `/v1/...` endpoint intact. Always suggest this as the alternative when a non-breaking rewrite is not feasible.

## Output format

Output fields: `file`, `line`, `line_content`, `issue`, `fix`

`fix` must describe either (a) how to make the change non-breaking, or (b) that a `/v2/` path should be introduced alongside the existing one.
