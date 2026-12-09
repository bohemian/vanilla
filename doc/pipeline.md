# Pipeline

End-to-end reference: everything that happens from writing code to publishing artifacts, plus recommended additions.

## Current workflow

### Local — git hooks

| Hook            | Trigger            | What it does                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                    |
|-----------------|--------------------|-------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `post-checkout` | Branch switch      | Warns if the branch name doesn't follow Conventional Branch format (`<type>/<slug>`); never blocks                                                                                                                                                                                                                                                                                                                                                                                                                                                                                              |
| `pre-commit`    | `git commit`       | Spotless formatting check (`./gradlew spotlessCheck`); Gitleaks secret scan on staged files if installed                                                                                                                                                                                                                                                                                                                                                                                                                                                                                        |
| `commit-msg`    | `git commit`       | Enforces Conventional Commit format: `<type>(<scope>): <description>` — valid types: `feat fix chore docs style refactor test perf ci build revert`                                                                                                                                                                                                                                                                                                                                                                                                                                             |
| `post-commit`   | After every commit | Two Haiku scans run in parallel: (1) **bug scan** — finds bugs in Java/Groovy diff; (2) **API breaking-change scan** — detects removed endpoints, removed response fields, renamed paths, removed enum values. In interactive terminal mode: bug scan prompts for fixes then amends; API scan asks whether to scaffold `/v2/` endpoint + tests and whether to `@Deprecated` `/v1/` with a 6-month sunset (reflected in the OpenAPI spec). In `CLAUDE_SESSION=1` mode both emit raw JSON between `BUG_FINDINGS_JSON_BEGIN/END` and `API_BREAK_JSON_BEGIN/END` markers for the session to handle. |
| `pre-push`      | `git push`         | Runs the full Spock test suite (`./gradlew test`); skipped automatically in CI (`CI=true`)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                      |

Hooks are activated by `make hooks` (called automatically by `make setup`). Any hook can be bypassed with `--no-verify`.

### API versioning policy

All endpoints are versioned under a path prefix (`/v1/`, `/v2/`, …). The post-commit hook and the `api-breaking-change-detector` / `api-version-bump-required` PR review agents enforce this:

- **Adding** fields to inbound or outbound payloads is non-breaking — `spring.jackson.deserialization.fail-on-unknown-properties=false` is set globally.
- **Fixable** breaking changes (new required constraints, type changes, making params required) are flagged with a one-click suggestion block by `api-breaking-change-detector`.
- **Structural** breaking changes (removed endpoints, removed response fields, renamed paths) are flagged by `api-version-bump-required` with a plain comment requiring a `/v2/` path introduction.
- `/v1/` endpoints that are superseded by `/v2/` are marked `@Deprecated` + `@Operation(deprecated=true, description="...Scheduled for removal: YYYY-MM-DD.")`. Springdoc propagates `"deprecated": true` into the OpenAPI spec automatically.

### Local — make targets

`make build` runs the complete local pipeline in order:

```
lint → unit-test → blackbox → package
```

| Target                             | What it does                                                                                                                                                              |
|------------------------------------|---------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `make format`                      | Applies Google Java Format via Spotless (`./gradlew spotlessApply`)                                                                                                       |
| `make k8slint`                     | kube-linter on `k8s/` — checks security context, resource limits, NetworkPolicy; auto-downloads binary if absent                                                          |
| `make static-analysis`             | SpotBugs + Find-Sec-Bugs + PMD + ArchUnit on compiled bytecode                                                                                                            |
| `make test`                        | Full Spock test suite (unit + Testcontainers/Postgres integration tests)                                                                                                  |
| `make coverage`                    | JaCoCo line coverage gate — build fails below 80%                                                                                                                         |
| `make assemble`                    | Assembles the service bootJar                                                                                                                                             |
| `make blackbox` (via `make build`) | Docker build → Compose up → JBehave black-box stories → migration forward-compat check → Compose down                                                                     |
| `make openapi`                     | Boots the app against H2, captures `/v3/api-docs` → `build/docs/openapi/openapi.json`                                                                                     |
| `make client-jar`                  | Generates a typed Java client from `openapi.json`, compiles and jars it                                                                                                   |
| `make sbom`                        | CycloneDX SBOM (`build/reports/cyclonedx-direct/bom.json` + `.xml`)                                                                                                       |
| `make build`                       | Runs the full chain above and stages all artifacts into `artefacts/`                                                                                                      |
| `make audit`                       | OWASP NVD dependency vulnerability scan — slow on first run (downloads NVD data)                                                                                          |
| `make mutate`                      | PIT mutation testing — slow                                                                                                                                               |
| `make changelog`                   | Regenerate `CHANGELOG.md` from all Conventional Commit tags using git-cliff (auto-downloaded if absent); called automatically by `make release`                           |
| `make release`                     | Interactive semver bump: Claude Haiku analyses commits since the last tag, recommends a bump, user confirms, `build.gradle` + `CHANGELOG.md` updated, commit + tag pushed |

### CI — pull request (`build.yml` + `pr.yml`)

Two workflows run in parallel on every PR push.

#### `pr.yml`

Both workflows cancel any in-progress run on the same PR when a new push arrives.

| Job            | Trigger                           | What it does                                                                                                                                                                                                                                                                                                                                                                                  |
|----------------|-----------------------------------|-----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `describe-pr`  | PR opened (not subsequent pushes) | Claude generates a What / Why / How / Test plan and writes it into the PR description                                                                                                                                                                                                                                                                                                         |
| `pr-review`    | Every PR push                     | Claude orchestrates six sub-agents in parallel: **spelling-checker**, **introduced-bug-detector**, **java-best-practices**, **security-reviewer**, **api-breaking-change-detector** (fixable breaking changes → one-click suggestion blocks), **api-version-bump-required** (structural removals/renames → plain comment requiring `/v2/`). Each finding is posted as an inline diff comment. |
| `openapi-diff` | Every PR push                     | Generates the branch's OpenAPI spec, checks out `main` in a git worktree and generates its spec independently (no artifact dependency), then runs `oasdiff breaking` between them. Posts a PR comment listing any breaking changes with a reminder to introduce a `/v2/` path.                                                                                                                |

#### `build.yml` — job `build`

Runs on every push and pull request.

1. Secret scan (Gitleaks) — findings fail the build; suppressible with `# gitleaks:allow`
2. Apply Spotless formatting — commits `chore: apply Spotless formatting` back to the branch if changes were made
3. Static analysis — SpotBugs + Find-Sec-Bugs + PMD + ArchUnit (advisory; never blocks)
4. Kubernetes manifest lint (kube-linter)
5. Spock test suite
6. JaCoCo coverage gate (≥ 80%)
7. PR checklist auto-tick — ticks `No new SpotBugs` and `Tests pass` items in the PR description
8. Assemble bootJar
9. Upload `analysis-reports` artifact (SpotBugs, PMD, JaCoCo; 14-day retention)

#### `build.yml` — job `blackbox-test` (needs: `build`)

1. Assemble JAR + `docker build`
2. `docker compose up --wait --wait-timeout 210`
3. JBehave black-box test stories
4. `docker compose down` + `docker system prune -af --volumes` (reclaims ~1 GB on the runner)

#### `build.yml` — job `migration-forward-compat` (needs: `blackbox-test`)

Skips entirely when no new `.sql` migration files are introduced. When new migrations are found:

1. Checks out main branch code into the working tree
2. Overlays the new migration files
3. Builds a `vanilla:compat` image from main's code + new schema
4. Starts the full stack and runs JBehave again — verifying the current production binary survives a rolling update to the new schema
5. `docker compose down -v` + `docker system prune -af --volumes`

#### `build.yml` — job `package` (needs: `blackbox-test` + `migration-forward-compat`)

1. Generate OpenAPI spec
2. Generate client JAR
3. Generate SBOM
4. Upload CI artifacts:
   - `openapi-spec` — `openapi.json` (14-day retention)
   - `client-jar` — `vanilla-client-*.jar` (14-day retention)
   - `sbom` — `bom.json` + `bom.xml` (90-day retention)

### CI — post-merge publish (`publish.yml`)

Triggers via `workflow_run` on completion of the build pipeline on `main`. Only fires for PR merges — not direct pushes to main (detected by parent-commit count on the merge commit).

1. **Auto semver version bump** — analyses conventional commits since the last tag: `BREAKING CHANGE`/`!` → major, `feat` → minor, everything else → patch. Strips `-SNAPSHOT`, writes the new version into `build.gradle`, commits `chore(release): vX.Y.Z`, tags `vX.Y.Z`, and pushes. The resulting commit has one parent so `gate-publish` correctly identifies it as a non-PR push and does not retrigger a second publish cycle.
2. **Generate previous OpenAPI spec from source** — checks out `HEAD^1` (main before the merge) in a git worktree, runs `./gradlew generateOpenApiDocs` independently, then removes the worktree. No dependency on previously published artifacts.
3. Submit Gradle dependency graph to the GitHub Dependency Submission API (surfaces CVEs in the Security tab)
4. Publish service JAR → GitHub Packages (`com.vanilla:vanilla:<version>`)
5. Publish client JAR → GitHub Packages (`com.vanilla:vanilla-client:<version>`)
6. Trivy CVE scan — CRITICAL CVEs block publish; HIGH CVEs emit a warning annotation only. Trivy DB cached daily (~150 MB); `scanners: vuln` skips misconfig/secret DBs. `.trivyignore` holds accepted false positives.
7. Build and push Docker images → GHCR with three tags: `:<version>`, `:sha-<sha>`, `:latest`; also builds and pushes the BB runner image (`vanilla-bb`)
8. Attest build provenance — `actions/attest-build-provenance` creates a signed SLSA attestation linking the image digest to the exact source commit and workflow run, stored in GitHub's trust ledger. Verifiable with `gh attestation verify oci://ghcr.io/bohemian/vanilla:latest --repo bohemian/vanilla`
9. Create a GitHub release (`v<version>-sha-<sha>`) and attach `openapi.json`, `sbom.json`, `sbom.xml`, `coverage.xml`; prepends API changelog (from worktree-generated previous spec) to release notes if the spec changed

### CI — tag-triggered release (`release.yml`)

Triggered by a `v*` tag pushed by a human (guarded by `if: "!contains(github.actor, 'github-actions')"` — automated tags from `publish.yml` are ignored to prevent double-publish).

1. Run Spock test suite
2. Assemble + generate client JAR and OpenAPI spec
3. **Generate previous OpenAPI spec from source** — checks out the previous git tag in a worktree, generates its spec independently, removes the worktree
4. Publish service and client JARs to GitHub Packages
5. Build Docker image, Trivy scan (same CRITICAL gate + daily DB cache), push to GHCR (`:version` + `:latest`)
6. Create GitHub release, attach `openapi.json`, prepend API changelog from worktree-generated previous spec if the spec changed

### Docker image

Base image: `eclipse-temurin:25-jre-alpine` (~20 OS packages vs ~300 on Debian). Fewer packages means fewer CVE matches and a ~180 MB smaller pull. `bootJar` MANIFEST.MF includes `Implementation-Title`, `Implementation-Version`, and `Implementation-Vendor` so Trivy can precisely identify the artifact version.

---

## Recommended additions

### ~~1. Changelog generation~~ ✓ done

`make changelog` generates `CHANGELOG.md` using git-cliff, grouped by Conventional Commit type. `make release` calls it automatically before the release commit so every version tag includes an up-to-date changelog.

### ~~2. Contract tests~~ ✓ superseded

Covered by the API versioning policy and the two API-focused PR review agents. All endpoints are versioned under `/v1/`; breaking changes must either be made non-breaking or introduced under a new `/v2/` path. Adding fields to inbound payloads is explicitly non-breaking (`fail-on-unknown-properties: false`). The post-commit hook scaffolds `/v2/` automatically on request. Black-box tests assert all response fields, closing the remaining gap.

### ~~3. Trivy as a build gate~~ ✓ done

CRITICAL CVEs block the publish and release pipelines; HIGH CVEs emit a warning annotation only. `.trivyignore` holds accepted false positives. Trivy DB is cached daily and `scanners: vuln` limits downloads to the vulnerability DB only.

### ~~4. Dependabot for dependency updates~~ ✓ done

`.github/dependabot.yml` runs weekly (Mondays) across three ecosystems: `github-actions` (keeps pinned commit hashes current, grouped into one PR), `gradle` (surfaces vulnerable or outdated dependencies), and `docker` (keeps the Dockerfile base image current). Replaces the need for manual `make audit` runs for routine dependency hygiene.

### 5. Performance baseline

There is no performance regression gate. A brief k6 or Gatling smoke run against the Docker Compose stack after black-box tests would catch throughput regressions before merge. A 30-second run with a p99 latency assertion would add signal the current pipeline lacks entirely.

### 6. Automated post-deploy smoke test

`scripts/k8s-verify.sh` runs `VerificationStories` as a readiness gate on a candidate pod but must be called manually. Wiring it into a CD tool (ArgoCD sync hook, Flux health check, or a `deploy.yml` workflow) would automate the pre-traffic-shift verification.

### ~~7. Dependency graph via GitHub Dependency Submission API~~ ✓ done

`gradle/actions/dependency-submission` runs in `publish.yml` on every merge to main, submitting the full Gradle dependency graph to the GitHub Dependency Submission API. CVE alerts for transitive dependencies now appear in the GitHub Security tab automatically, without a manual `make audit` run.

### 8. Branch protection enforcement

Manual repo settings change — no code required. In **Settings → Branches → Add rule** for `main`:

- Enable **Require a pull request before merging**
- Enable **Require status checks to pass** and add: `build`, `blackbox-test`, `pr-review`
- Enable **Do not allow bypassing the above settings**

This closes the gap where direct pushes to main currently skip the full PR → AI review → CI chain.

---

### ~~9. Concurrency cancellation~~ ✓ done

`build.yml` and `pr.yml` both have `concurrency: cancel-in-progress: true` keyed on the branch/PR ref. Superseded runs are cancelled automatically when a new push arrives, saving runner minutes during rapid iteration. `publish.yml` and `release.yml` are intentionally excluded — those must always run to completion.

### ~~10. SLSA provenance attestation~~ ✓ done

See step 6 of `publish.yml` above.

### ~~11. OpenAPI diff on PR~~ ✓ done

See `openapi-diff` job in `pr.yml` above. Complements the AI-based `api-version-bump-required` agent with a deterministic machine-readable gate.
