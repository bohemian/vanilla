# Changelog

All notable changes to this project are documented here.
Commit types follow the [Conventional Commits](https://www.conventionalcommits.org/) specification.

## Unreleased

### Bug fixes
- **build**: fix client-jar and sbom Gradle tasks
- **build**: fix deploy healthcheck and add OWASP audit plugin
- **build**: update SBOM output path for CycloneDX 3.x


### CI/CD
- **pipeline**: gate OpenAPI+SBOM artifacts behind blackbox-test
- **pipeline**: split package (generate) from publish (distribute)
- **pipeline**: build all artifacts from source; no artifact downloads before tests pass
- **pipeline**: remove smoke-test job
- **build**: restructure pipeline with make targets and split workflows
- **build**: split build phase into lint and unit-test targets


### Chores
- **doc**: move pipeline SVGs to doc/ folder
- **build**: fix make target compatibility with macOS Big Sur
- **build**: gitignore artefacts/ staging directory


### Documentation
- remove 'Set up Java 25' step from pipeline diagram
- **pipeline**: regenerate SVG from canonical workflow state
- **pipeline**: remove internal handoff uploads from build diagram
- **pipeline**: correct end-state label to 'artifacts published to registry'
- **pipeline**: add end-to-end pipeline reference with recommendations
- **pipeline**: move pipeline.md from docs/ to doc/


