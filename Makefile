SHELL := /bin/bash -o pipefail
GRADLEW = ./gradlew

# Filter noisy Gradle informational lines (daemon lifecycle, deprecation hints, incubating notices).
# pipefail above ensures the pipeline exit code reflects Gradle's exit code, not grep's.
GRADLE_QUIET = 2>&1 | grep -Ev "^To honour the JVM|^Daemon will be stopped|\[Incubating\]|^Deprecated Gradle|--warning-mode all|^Consider enabling configuration cache|^For more on this"

# Target-specific defaults
KEEP_DAYS ?= 1
VERSION ?= local

.PHONY: all compile feistel-extension lint unit-test build blackbox package publish clean run test test-fast coverage assemble static-analysis k8slint bb-test sec-scan openapi client-jar sbom pub-jar pub-client format review hooks audit mutate clean-gh-runs deploy setup branch release changelog keep-containers-true keep-containers-false

# Ensure a brew-installable tool is present; installs it automatically if missing.
# Usage: $(call ensure-brew,executable,brew-package)
define ensure-brew
@command -v $(1) >/dev/null 2>&1 \
  || { echo "Installing $(2) via Homebrew..."; brew install $(2); }
endef

# Install all dependencies and activate git hooks.
# Requires Homebrew (https://brew.sh). Xcode Command Line Tools must be
# installed first manually: xcode-select --install
setup:
	@echo "==> Checking dependencies"
	@MACOS_MAJOR=$$(sw_vers -productVersion 2>/dev/null | cut -d. -f1 || echo 99); \
	command -v docker >/dev/null 2>&1 || { \
	  if [ "$$MACOS_MAJOR" -lt 12 ]; then \
	    echo "    ⚠️  Docker Desktop requires macOS 12+. On Big Sur, install Docker Desktop ≤4.15 manually from Docker's release archive."; \
	  else \
	    echo "    Installing Docker Desktop..."; brew install --cask docker; \
	  fi; \
	}
	@/usr/libexec/java_home -v 21 >/dev/null 2>&1 \
	  || { echo "    Installing Java 21 (Temurin)..."; brew install --cask temurin@21; }
	@MACOS_MAJOR=$$(sw_vers -productVersion 2>/dev/null | cut -d. -f1 || echo 99); \
	command -v gh >/dev/null 2>&1 || { \
	  if [ "$$MACOS_MAJOR" -lt 12 ]; then \
	    echo "    ⚠️  gh CLI cannot be installed via Homebrew on Big Sur (Go toolchain requires macOS 12+)."; \
	    echo "       Download manually: https://github.com/cli/cli/releases"; \
	  else \
	    echo "    Installing gh via Homebrew..."; brew install gh; \
	  fi; \
	}
	$(call ensure-brew,jq,jq)
	# git-cliff: auto-downloaded on demand by make changelog (works on all macOS versions)
	# kube-linter: auto-downloaded on demand by make k8slint (works on all macOS versions)
	@echo "==> Configuring JAVA_HOME"
	@if ! grep -q 'JAVA_HOME' ~/.zprofile 2>/dev/null; then \
	  echo "export JAVA_HOME=\$$(/usr/libexec/java_home)" >> ~/.zprofile; \
	  echo "    Added JAVA_HOME to ~/.zprofile"; \
	fi
	@echo "==> Activating git hooks"
	$(MAKE) hooks
	@echo ""
	@echo "✅ Setup complete."
	@echo "   Restart your terminal (or: source ~/.zprofile) for JAVA_HOME to take effect."
	@echo "   Then run: make deploy"

# Interactive prompt to create a Conventional Branch (https://conventionalbranch.org).
# Branch types are read from .branch-types (format: type|description).
# Paste a Jira/Linear title directly — spaces and special chars are converted to hyphens.
branch:
	@if [ -f .branch-types ]; then \
	  DATA=$$(cat .branch-types); \
	else \
	  DATA=$$(printf 'feat|new feature\nfix|bug fix\nchore|maintenance (deps, docs, config)\nhotfix|urgent production fix\nai|AI-assisted change'); \
	fi; \
	echo ""; \
	echo "Create a conventional branch"; \
	echo ""; \
	printf '%s\n' "$$DATA" | awk -F'|' '/^[[:space:]]*#/{next} /^[[:space:]]*$$/{next} \
	  {i++; printf "  %d) %-8s — %s\n", i, $$1, $$2}'; \
	COUNT=$$(printf '%s\n' "$$DATA" | awk -F'|' '/^[[:space:]]*#/{next} /^[[:space:]]*$$/{next} {i++} END{print i+0}'); \
	echo ""; \
	printf "Type [1-$$COUNT]: "; read -r n </dev/tty; \
	echo "$$n" | grep -qE '^[0-9]+$$' || { echo "Invalid selection '$$n'" >&2; exit 1; }; \
	[ "$$n" -ge 1 ] && [ "$$n" -le "$$COUNT" ] \
	  || { echo "Invalid selection '$$n'" >&2; exit 1; }; \
	type=$$(printf '%s\n' "$$DATA" | awk -F'|' -v sel="$$n" '/^[[:space:]]*#/{next} /^[[:space:]]*$$/{next} {i++} i==sel{print $$1; exit}'); \
	echo ""; \
	printf "Description: "; read -r desc </dev/tty; \
	slug=$$(echo "$$desc" \
	  | tr '[:upper:]' '[:lower:]' \
	  | tr -cs 'a-z0-9.' '-' \
	  | sed 's/^[-.]*//; s/[-.]*$$//'); \
	[ -z "$$slug" ] && echo "Description cannot be empty" >&2 && exit 1; \
	branch="$$type/$$slug"; \
	echo ""; \
	printf "Create branch \"%s\"? [Y/n] " "$$branch"; read -r confirm </dev/tty; \
	case "$$confirm" in [nN]*) echo "Aborted." && exit 0 ;; esac; \
	git checkout -b "$$branch"

# Analyse commits since last release tag, suggest a semver bump via Claude,
# confirm with the user, update build.gradle, commit, tag, and push.
# The release.yml CI workflow triggers on the pushed tag to publish all artefacts.
release:
	@echo "==> Analysing commits since last tag"
	@bash scripts/release.sh

# Generate or update CHANGELOG.md from all Conventional Commit tags using git-cliff.
# git-cliff is auto-downloaded (binary from GitHub releases) if not present.
# Called automatically by make release before the release commit.
GIT_CLIFF_VERSION = 2.7.0
changelog:
	@echo "==> Generating CHANGELOG.md"
	@if ! command -v git-cliff >/dev/null 2>&1; then \
	  echo "    Downloading git-cliff v$(GIT_CLIFF_VERSION)..."; \
	  ARCH=$$(uname -m); \
	  [ "$$ARCH" = "arm64" ] && ARCH="aarch64" || ARCH="x86_64"; \
	  curl -sL "https://github.com/orhun/git-cliff/releases/download/v$(GIT_CLIFF_VERSION)/git-cliff-$(GIT_CLIFF_VERSION)-$$ARCH-apple-darwin.tar.gz" \
	    | tar -xz -C /usr/local/bin/ --strip-components=1 "git-cliff-$(GIT_CLIFF_VERSION)/git-cliff"; \
	fi
	@git cliff -o CHANGELOG.md
	@echo "    CHANGELOG.md updated"

all: build

format:
	@echo "==> Applying Spotless formatting"
	@$(GRADLEW) spotlessApply $(GRADLE_QUIET)

# Secret scan — no prereqs (CI uses gitleaks-action; this is for local dev)
sec-scan:
	@echo "==> Secret scan (Gitleaks)"
	$(call ensure-brew,gitleaks,gitleaks)
	@gitleaks detect --source . --verbose

# Leave Docker containers running after tests (useful during active development).
# State persists until explicitly toggled off.
keep-containers-true:
	@touch .keep-containers
	@echo "Containers will be kept running after test runs (make keep-containers-false to revert)."

keep-containers-false:
	@rm -f .keep-containers
	@echo "Containers will be stopped after test runs."

test:
	@echo "==> Running unit tests"
	@$(GRADLEW) test $(GRADLE_QUIET)
	@if [ ! -f .keep-containers ]; then \
	    docker stop vanilla-postgres-test 2>/dev/null || true; \
	    docker rm   vanilla-postgres-test 2>/dev/null || true; \
	fi

# Fast test loop for TDD — skips JaCoCo report generation (saves ~2s per run).
# Use `make test` for the full run with coverage; use `make test-fast` during active development.
test-fast:
	@echo "==> Running tests (no coverage report)"
	@$(GRADLEW) test -x jacocoTestReport $(GRADLE_QUIET)

# Coverage gate — test must pass first; Gradle skips :test if already up-to-date
coverage: test
	@echo "==> Coverage gate (JaCoCo ≥ 80%)"
	@$(GRADLEW) jacocoTestCoverageVerification $(GRADLE_QUIET)

# Compile and assemble JARs (no tests)
assemble:
	@echo "==> Assembling JARs"
	@$(GRADLEW) assemble $(GRADLE_QUIET)

# Run only the black-box test task (services must already be running)
bb-test:
	@echo "==> Running black-box tests"
	@$(GRADLEW) blackboxTest $(GRADLE_QUIET)

# Generate OpenAPI spec (boots app against H2).
# --no-configuration-cache: springdoc's forked-boot tasks are not config-cache compatible;
# this task starts a full app so there's no meaningful cache benefit anyway.
openapi:
	@echo "==> Generating OpenAPI spec"
	@$(GRADLEW) generateOpenApiDocs --no-configuration-cache $(GRADLE_QUIET)

# Generate client JAR from the OpenAPI spec.
# --no-configuration-cache: clientJar depends on generateOpenApiDocs (springdoc forked tasks).
client-jar: openapi
	@echo "==> Generating client JAR"
	@$(GRADLEW) clientJar --no-configuration-cache $(GRADLE_QUIET)

# Generate SBOM (CycloneDX JSON + XML)
sbom:
	@echo "==> Generating SBOM"
	@$(GRADLEW) cyclonedxBom $(GRADLE_QUIET)

# Publish service JAR to GitHub Packages
pub-jar:
	@echo "==> Publishing service JAR to GitHub Packages"
	@GITHUB_ACTOR=$${GITHUB_ACTOR:-$$(gh api user -q .login)} \
	 GITHUB_TOKEN=$${GITHUB_TOKEN:-$$(gh auth token)} \
	 $(GRADLEW) publishBootPublicationToGitHubPackagesRepository $(GRADLE_QUIET)

# Publish client JAR to GitHub Packages (generates client-jar first if needed)
pub-client: client-jar
	@echo "==> Publishing client JAR to GitHub Packages"
	@GITHUB_ACTOR=$${GITHUB_ACTOR:-$$(gh api user -q .login)} \
	 GITHUB_TOKEN=$${GITHUB_TOKEN:-$$(gh auth token)} \
	 $(GRADLEW) publishClientPublicationToGitHubPackagesRepository $(GRADLE_QUIET)

# Compile the Feistel PostgreSQL extension (.so) via PGXS.
# PGXS requires its own Makefile alongside the source; this target delegates to it.
feistel-extension:
	$(MAKE) -C src/main/db/extensions/feistel feistel.so

# Compile main source set — required by targets that analyse or run bytecode.
compile:
	@echo "==> Compiling"
	@$(GRADLEW) classes $(GRADLE_QUIET)

# Static analysis: formatting, secret scan, k8s manifests, bytecode analysis.
# No compile prereq here — static-analysis declares its own dependency on compile.
lint:
	$(MAKE) format
	# sec-scan disabled: gitleaks cannot be installed via Homebrew on macOS Big Sur
	# (the Go 1.22+ build toolchain it requires enforces macOS 12+). The sec-scan
	# target is preserved for use on macOS 12+ or systems with gitleaks pre-installed.
	# CI secret scanning is handled by gitleaks-action regardless.
	# $(MAKE) sec-scan
	$(MAKE) k8slint
	$(MAKE) static-analysis

# Unit tests and coverage gate.
unit-test: compile
	$(MAKE) coverage

# Full local pipeline — runs everything through package; prerequisites handle the rest.
build: package

# Package distributable artefacts: OpenAPI spec, client JAR, SBOM, Feistel extension.
# artefacts/ contains everything needed for a release.
package: blackbox
	$(MAKE) feistel-extension
	$(MAKE) openapi
	$(MAKE) client-jar
	$(MAKE) sbom
	@echo "==> Staging artefacts"
	@rm -rf artefacts && mkdir -p artefacts
	@find build/libs -name 'vanilla-[0-9]*.jar' ! -name '*-plain.jar' -exec cp {} artefacts/ \;
	@find build/libs -name 'vanilla-client-*.jar' -exec cp {} artefacts/ \;
	@cp build/docs/openapi/openapi.json artefacts/
	@cp build/reports/cyclonedx-direct/bom.json artefacts/sbom.json
	@cp build/reports/cyclonedx-direct/bom.xml artefacts/sbom.xml
	@cp build/reports/jacoco/test/jacocoTestReport.xml artefacts/coverage.xml
	@cp src/main/db/extensions/feistel/feistel.so artefacts/feistel.so
	@echo "==> artefacts/ ready: $$(ls artefacts/ | tr '\n' ' ')"

# Publish all artefacts to GitHub Packages + GHCR and create a GitHub release.
# Requires: gh auth login (or GITHUB_ACTOR + GITHUB_TOKEN env vars)
publish: package
	@echo "==> Publishing JARs to GitHub Packages"
	$(MAKE) pub-jar
	$(MAKE) pub-client
	@echo "==> Publishing Docker images to GHCR"
	@set -e; \
	 VERSION=$$($(GRADLEW) properties -q 2>/dev/null | grep '^version:' | awk '{print $$2}'); \
	 SHA=$$(git rev-parse --short HEAD); \
	 TOKEN=$${GITHUB_TOKEN:-$$(gh auth token)}; \
	 ACTOR=$${GITHUB_ACTOR:-$$(gh api user -q .login)}; \
	 echo "$$TOKEN" | docker login ghcr.io -u "$$ACTOR" --password-stdin; \
	 docker build -t ghcr.io/bohemian/vanilla:$$VERSION \
	              -t ghcr.io/bohemian/vanilla:sha-$$SHA \
	              -t ghcr.io/bohemian/vanilla:latest .; \
	 docker build -f Dockerfile.bb \
	              -t ghcr.io/bohemian/vanilla-bb:$$VERSION \
	              -t ghcr.io/bohemian/vanilla-bb:sha-$$SHA \
	              -t ghcr.io/bohemian/vanilla-bb:latest .; \
	 docker push ghcr.io/bohemian/vanilla:$$VERSION; \
	 docker push ghcr.io/bohemian/vanilla:sha-$$SHA; \
	 docker push ghcr.io/bohemian/vanilla:latest; \
	 docker push ghcr.io/bohemian/vanilla-bb:$$VERSION; \
	 docker push ghcr.io/bohemian/vanilla-bb:sha-$$SHA; \
	 docker push ghcr.io/bohemian/vanilla-bb:latest
	@echo "==> Creating GitHub release"
	@VERSION=$$($(GRADLEW) properties -q 2>/dev/null | grep '^version:' | awk '{print $$2}'); \
	 SHA=$$(git rev-parse --short HEAD); \
	 TAG="v$$VERSION-sha-$$SHA"; \
	 gh release create "$$TAG" --title "$$TAG" --generate-notes \
	   "artefacts/openapi.json#openapi.json" \
	   "artefacts/sbom.json#sbom.json" \
	   "artefacts/sbom.xml#sbom.xml" \
	   "artefacts/coverage.xml#coverage.xml" \
	   "artefacts/feistel.so#feistel.so"

clean:
	@echo "==> Cleaning build outputs"
	@$(GRADLEW) clean $(GRADLE_QUIET)

run:
	@echo "==> Starting app"
	@java -jar $$(find . -name "vanilla-*.jar") --spring.profiles.active=local

# Bytecode static analysis — requires compiled classes.
# SpotBugs includes Find-Sec-Bugs; architectureCheck runs ArchUnit rules.
static-analysis: compile
	@echo "==> Running static analysis (SpotBugs + Find-Sec-Bugs + PMD + ArchUnit)"
	@$(GRADLEW) spotbugsMain pmdMain architectureCheck $(GRADLE_QUIET)

# Kubernetes manifest linting — checks security context, resource limits, PDB, and NetworkPolicy.
# Template files (*.yaml.tpl) contain envsubst variables and are skipped automatically.
# Auto-downloads kube-linter v0.6.8 binary if missing (works on macOS and Linux, all versions).
# Brew install is intentionally avoided: the formula tracks latest (not v0.6.8) and its Go
# toolchain dependency fails on macOS Big Sur.
k8slint:
	@echo "==> Linting Kubernetes manifests (kube-linter)"
	@if ! command -v kube-linter >/dev/null 2>&1; then \
	  echo "    Downloading kube-linter v0.6.8..."; \
	  case "$$(uname -s)" in \
	    Darwin) OS=darwin ;; \
	    *)      OS=linux  ;; \
	  esac; \
	  curl -sL "https://github.com/stackrox/kube-linter/releases/download/v0.6.8/kube-linter-$${OS}.tar.gz" \
	    | tar -xz -C /usr/local/bin/ kube-linter; \
	fi
	@kube-linter lint k8s/ --config .kube-linter.yaml --do-not-auto-add-defaults

# Black-box test cycle: standard bb tests + migration forward-compat (when new migrations exist).
# Uses a git worktree for the compat overlay so the working tree is never modified.
blackbox: lint unit-test
	@echo "==> Tearing down any existing services"
	docker compose down -v >/dev/null 2>&1; true
	$(MAKE) assemble
	@echo "==> Building Docker image"
	docker build -t vanilla:blackbox . -q
	@echo "==> Starting services"
	VANILLA_IMAGE=vanilla:blackbox docker compose up --no-build --wait --wait-timeout 210 >/dev/null \
	  || { echo "==> App failed to become healthy — container logs:"; docker compose logs app; docker compose down -v >/dev/null 2>&1; exit 1; }
	$(MAKE) bb-test || { docker compose down -v >/dev/null 2>&1; exit 1; }
	docker compose down -v >/dev/null 2>&1
	@echo "==> Migration forward-compat check"
	@git fetch origin main --depth=1 2>/dev/null; \
	NEW=$$(git diff origin/main..HEAD --name-only --diff-filter=A \
	  -- 'src/main/resources/db/migration/*.sql' 2>/dev/null); \
	if [ -z "$$NEW" ]; then \
	  echo "    No new migrations — skipping forward-compat test"; \
	else \
	  echo "    New migrations detected — running forward-compat test"; \
	  WORKTREE=$$(mktemp -d); \
	  git worktree add --detach "$$WORKTREE" origin/main; \
	  echo "$$NEW" | xargs -I{} cp -- {} "$$WORKTREE/src/main/resources/db/migration/"; \
	  chmod +x "$$WORKTREE/gradlew"; \
	  (cd "$$WORKTREE" && ./gradlew assemble $(GRADLE_QUIET)); \
	  docker build -t vanilla:compat "$$WORKTREE"; \
	  VANILLA_IMAGE=vanilla:compat docker compose up --no-build --wait --wait-timeout 210 >/dev/null \
	    || { echo "==> Compat app failed — container logs:"; docker compose logs app; \
	         docker compose down -v >/dev/null 2>&1; \
	         git worktree remove "$$WORKTREE" --force 2>/dev/null; exit 1; }; \
	  $(MAKE) bb-test; EXIT=$$?; \
	  docker compose down -v >/dev/null 2>&1; \
	  git worktree remove "$$WORKTREE" --force 2>/dev/null; \
	  exit $$EXIT; \
	fi

review:
	@echo "==> Running local PR review"
	@./scripts/pr-review.sh

# Activate hooks and ensure all hook scripts are executable
hooks:
	@echo "==> Activating git hooks"
	chmod +x .githooks/pre-commit .githooks/commit-msg .githooks/pre-push .githooks/post-commit .githooks/post-checkout
	git config core.hooksPath .githooks
	@echo "    pre-commit, commit-msg, pre-push, post-commit, post-checkout"

# Run OWASP dependency vulnerability scan (slow — downloads NVD data)
audit:
	@echo "==> Running OWASP dependency vulnerability scan"
	@$(GRADLEW) dependencyCheckAnalyze $(GRADLE_QUIET)

# Run PIT mutation testing (slow — reruns tests with code mutations)
mutate:
	@echo "==> Running PIT mutation tests"
	@$(GRADLEW) pitest $(GRADLE_QUIET)

# Deploy locally using Docker Compose.
# VERSION=local (default): builds the JAR and Docker image locally.
# VERSION=<tag>:           pulls ghcr.io/bohemian/vanilla:<tag> from GitHub Container Registry.
# Postgres → localhost:5432, App → http://localhost:8080, Debugger → localhost:5005.
# Ctrl+C to stop.
deploy:
	@if [ "$(VERSION)" = "local" ]; then \
	    echo "==> Building JAR and Docker image"; \
	    $(GRADLEW) bootJar $(GRADLE_QUIET); \
	    echo "==> Starting services (local build)"; \
	    VANILLA_IMAGE=vanilla:local docker compose -f compose.yml -f compose.debug.yml up --build --wait; \
	  else \
	    echo "==> Starting services (image: ghcr.io/bohemian/vanilla:$(VERSION))"; \
	    VANILLA_IMAGE=ghcr.io/bohemian/vanilla:$(VERSION) docker compose -f compose.yml -f compose.debug.yml up --no-build --wait; \
	  fi
	@echo ""
	@echo "Postgres → localhost:5432  (user: vanilla  pass: vanilla  db: vanilla)"
	@echo "App      → http://localhost:8080"
	@echo "Debugger → localhost:5005  (JDWP — attach via IntelliJ Run > Attach to Process)"
	@echo ""
	@echo "Run 'docker compose down' to stop."

# Delete completed GitHub Actions runs older than KEEP_DAYS days (default: 1).
# Use KEEP_DAYS=0 or KEEP_DAYS=NONE to delete all completed runs.
clean-gh-runs:
	@echo "==> Deleting completed GitHub Actions runs older than $(KEEP_DAYS) day(s)"
	$(call ensure-brew,gh,gh)
	$(call ensure-brew,jq,jq)
	@days="$(KEEP_DAYS)"; \
	[ "$$days" = "NONE" ] && days=0; \
	cutoff=$$(($$days * 86400)); \
	gh run list --limit 100 --status completed --json databaseId,createdAt \
		| jq -r --argjson cutoff "$$cutoff" \
		  '.[] | select(.createdAt < (now - $$cutoff | todate)) | .databaseId' \
		| xargs -P 8 -I {} gh run delete {}
