# Pipeline

End-to-end reference: everything that happens from writing code to publishing artifacts, plus recommended additions.

## Current workflow

### Local — git hooks

| Hook            | Trigger            | What it does                                                                                                                                                                                                                                     |
|-----------------|--------------------|--------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `post-checkout` | Branch switch      | Warns if the branch name doesn't follow Conventional Branch format (`<type>/<slug>`); never blocks                                                                                                                                               |
| `pre-commit`    | `git commit`       | Spotless formatting check (`./gradlew spotlessCheck`); Gitleaks secret scan on staged files if installed                                                                                                                                         |
| `commit-msg`    | `git commit`       | Enforces Conventional Commit format: `<type>(<scope>): <description>` — valid types: `feat fix chore docs style refactor test perf ci build revert`                                                                                              |
| `post-commit`   | After every commit | Claude Haiku scans the Java/Groovy diff for bugs; in `CLAUDE_SESSION=1` mode (used by Claude Code) prints findings as JSON for the caller to review and optionally fold into an amend; in an interactive terminal prompts the developer directly |
| `pre-push`      | `git push`         | Runs the full Spock test suite (`./gradlew test`); skipped automatically in CI (`CI=true`)                                                                                                                                                       |

Hooks are activated by `make hooks` (called automatically by `make setup`). Any hook can be bypassed with `--no-verify`.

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

| Job           | Trigger                           | What it does                                                                                                                                                                                                          |
|---------------|-----------------------------------|-----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `describe-pr` | PR opened (not subsequent pushes) | Claude generates a What / Why / How / Test plan and writes it into the PR description                                                                                                                                 |
| `pr-review`   | Every PR push                     | Claude orchestrates four sub-agents in parallel — spelling checker, bug detector, Java/Spring best-practices, security reviewer — and posts each finding as an inline diff comment with one-click `suggestion` blocks |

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
4. `docker compose down`

#### `build.yml` — job `migration-forward-compat` (needs: `blackbox-test`)

Skips entirely when no new `.sql` migration files are introduced. When new migrations are found:

1. Checks out main branch code into the working tree
2. Overlays the new migration files
3. Builds a `vanilla:compat` image from main's code + new schema
4. Starts the full stack and runs JBehave again — verifying the current production binary survives a rolling update to the new schema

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

1. Publish service JAR → GitHub Packages (`com.vanilla:vanilla:1.0.0-SNAPSHOT`)
2. Publish client JAR → GitHub Packages (`com.vanilla:vanilla-client:1.0.0-SNAPSHOT`)
3. Trivy CVE scan — advisory only (`exit-code: 0`), emits a warning annotation for CRITICAL/HIGH findings
4. Build and push Docker images → GHCR with three tags: `:<version>`, `:sha-<sha>`, `:latest`
5. Create a GitHub release (`v<version>-sha-<sha>`) and attach `openapi.json`, `sbom.json`, `sbom.xml`, `coverage.xml`

### CI — tag-triggered release (`release.yml`)

Triggered by a `v*` tag (pushed by `make release`).

1. Run Spock test suite
2. Assemble + generate client JAR and OpenAPI spec
3. Publish service and client JARs to GitHub Packages
4. Build Docker image, Trivy scan, push to GHCR (`:version` + `:latest`)
5. Create GitHub release and attach `openapi.json`

---

## Recommended additions

### ~~1. Changelog generation~~ ✓ done

`make changelog` generates `CHANGELOG.md` using git-cliff, grouped by Conventional Commit type. `make release` calls it automatically before the release commit so every version tag includes an up-to-date changelog.

### ~~2. Contract tests~~ superseded

Covered by the API versioning policy and the `api-breaking-change-detector` PR review agent (see `pr-review` job). All endpoints are versioned under `/v1/`; breaking changes must either be made non-breaking or introduced under a new `/v2/` path. Adding fields to inbound payloads is explicitly non-breaking (`fail-on-unknown-properties: false`). Black-box tests assert all response fields, closing the remaining gap.

### ~~3. Trivy as a build gate~~ ✓ done

CRITICAL CVEs block the publish and release pipelines; HIGH CVEs emit a warning annotation only. `.trivyignore` holds accepted false positives. Both `publish.yml` and `release.yml` use the same pattern: one Trivy scan to JSON, then a "Gate on CRITICAL CVEs" step that parses the results and fails the job if any are found.

### 4. Dependabot / Renovate for dependency updates

The OWASP audit is a manual, slow pull that downloads the full NVD dataset each run. Dependabot or Renovate would surface vulnerable or outdated dependencies as PRs automatically. The existing SBOM output (`bom.json`) could also feed a tool like Dependency-Track for continuous monitoring without the NVD download cost.

### 5. Performance baseline

There is no performance regression gate. A brief k6 or Gatling smoke run against the Docker Compose stack after black-box tests would catch throughput regressions before merge. A 30-second run with a p99 latency assertion would add signal the current pipeline lacks entirely.

### 6. Automated post-deploy smoke test

`scripts/k8s-verify.sh` runs `VerificationStories` as a readiness gate on a candidate pod but must be called manually. Wiring it into a CD tool (ArgoCD sync hook, Flux health check, or a `deploy.yml` workflow) would automate the pre-traffic-shift verification.

### 7. SBOM consumption via GitHub Dependency Submission API

The SBOM is generated and attached to releases but nothing consumes it automatically. Submitting it to the [GitHub Dependency Submission API](https://docs.github.com/en/code-security/supply-chain-security/understanding-your-software-supply-chain/using-the-dependency-submission-api) would surface CVEs in the GitHub Security tab on every merge, without a manual audit step.

### 8. Branch protection enforcement

The publish pipeline notes a bypassed `Changes must be made through a pull request` rule. Direct pushes to main currently skip the full PR → AI review → CI chain. Enabling required status checks and required reviews in the branch protection rule would close this gap.
