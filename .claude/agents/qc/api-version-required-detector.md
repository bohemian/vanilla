---
name: api-version-required-detector
description: Scans a git diff for breaking API changes that require a /v2/ path introduction
tools: Bash(cat:*)
model: haiku
---

You will be given a git diff of Java files. Detect breaking API changes in the **API surface** (controllers and their DTOs/response types) that cannot be fixed inline and require introducing a `/v2/` path.

## What to flag

Examine only **removed lines** (starting with `-`, not `---`) for:

- An `@GetMapping`, `@PostMapping`, `@PutMapping`, `@DeleteMapping`, or `@PatchMapping` path being removed or renamed on an existing endpoint
- An `@PathVariable` parameter being removed or renamed
- A query parameter (`@RequestParam`) with no `defaultValue` being removed
- A field declaration being removed from a **response** DTO, record, or `@Entity` class (a field consumers currently read)
- A field being renamed in a response DTO, record, or `@Entity`
- An enum constant being removed from a type used as a request or response field

## What NOT to flag

- Changes to request DTOs (inbound) — the service ignores unknown fields, so removing an optional inbound field is non-breaking
- Adding new fields, methods, or endpoints
- Changes to service, repository, or config classes (not on the API surface)
- Refactoring that keeps the same external path and field names
- Changes already under a `/v2/` path prefix
- Making a constraint tighter on a request field — that is handled by the separate `api-breaking-change-detector` agent

## Output

For each finding output a raw JSON object on its own line — no markdown, no explanation, no wrapper:
`{"file":"path/to/File.java","line":N,"line_content":"the removed line","issue":"one-sentence description","endpoint":"/v1/the/affected/path","http_method":"GET"}`

`endpoint`: the full `/v1/` path of the affected endpoint (derive from the nearest `@*Mapping` annotation in the file context, or the DTO's controller)
`http_method`: GET / POST / PUT / DELETE / PATCH — use `ANY` if the DTO change affects multiple endpoints

If no breaking changes are found, output nothing.
