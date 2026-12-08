# Project: vanilla

Java 25 / Spring Boot 4 service. Build tool: Gradle. Test framework: Spock.

## Rules

ALWAYS run `./gradlew test` and confirm it passes before committing anything.

When committing on behalf of the user, ALWAYS use `CLAUDE_SESSION=1 git commit ...`.
The post-commit hook emits two categories of findings:

**Bug findings** — between `BUG_FINDINGS_JSON_BEGIN` and `BUG_FINDINGS_JSON_END`.
If any appear, present them to the user, ask whether to apply fixes, apply them with
the Edit tool if yes, then run `SKIP_BUG_SCAN=1 git commit --amend --no-edit`.

**API breaking change findings** — between `API_BREAK_JSON_BEGIN` and `API_BREAK_JSON_END`.
Each finding has fields: `file`, `line`, `line_content`, `issue`, `endpoint`, `http_method`.
If any appear:
1. Present findings to the user.
2. Ask whether to create /v2/ endpoint(s) and tests.
3. If yes:
   a. Add /v2/ endpoint(s) to the controller — mirror the /v1/ implementation but apply
      the breaking change. Use `@RequestMapping("/v2")` on a new controller or add v2
      methods alongside v1 on the existing controller. Keep /v1/ intact.
   b. Duplicate the relevant Spock test methods, changing paths to /v2/.
   c. Run `./gradlew test` and confirm it passes.
   d. Ask whether to mark /v1/ as `@Deprecated` with a 6-month sunset date.
   e. If yes: add `@Deprecated` and
      `@Operation(deprecated = true, description = "Deprecated. Use /v2/... instead. Scheduled for removal: YYYY-MM-DD.")`
      (import `io.swagger.v3.oas.annotations.Operation`) to each affected /v1/ method.
      Springdoc reflects this automatically in the OpenAPI spec.
4. Run `SKIP_BUG_SCAN=1 git commit --amend --no-edit` to fold all changes into the commit.

Commit messages MUST follow conventional commit format: `<type>(<scope>): <description>`
Valid types: feat  fix  chore  docs  style  refactor  test  perf  ci  build  revert
Example: `feat(product): add GET /products/{code} endpoint`
