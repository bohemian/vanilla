# automation/

Machine-readable files maintained automatically by CI and git hooks.
Do not edit manually — all files here are regenerated on every commit.

| File                    | Owner                  | Description                                                                                                                                   |
|-------------------------|------------------------|-----------------------------------------------------------------------------------------------------------------------------------------------|
| `badge.svg`             | `.githooks/pre-commit` | Coverage badge SVG rendered in `README.md`. Colour-coded: green ≥ 80%, amber 60–79%, red < 60%.                                               |
| `coverage.json`         | `.githooks/pre-commit` | Latest coverage snapshot: `{coverage, sha, date}`. Read by the CI coverage regression check on PRs to compare branch coverage against `main`. |
| `coverage-history.json` | `.githooks/pre-commit` | Append-only array of `{coverage, sha, date}` entries, one per commit. Used as the data source for the trend chart at `doc/coverage.html`.     |

## Ownership

All three files are written by the `pre-commit` hook (`.githooks/pre-commit`) on the developer's
machine, using the JaCoCo line-coverage report produced by `./gradlew test`.
If no JaCoCo report is present at commit time the hook skips regeneration and prints an advisory.

The CI pipeline (`.github/workflows/build.yml`) reads `coverage.json` on pull requests to emit
a warning annotation when branch coverage is below `main`'s recorded value. CI never writes to
this folder.
