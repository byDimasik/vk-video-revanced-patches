.PHONY: all build test test-audit test-e2e test-e2e-static test-e2e-agent test-release-scripts e2e-cold-launch e2e-install-login probe check fetch-apk patch rvp clean

all: build

build:
	./gradlew build

test:
	./gradlew test $(if $(TEST_FILTER),--tests "$(TEST_FILTER)")

test-e2e:
	./gradlew -Dvkvideo.e2e=true :patches:cleanTest :patches:test --tests "app.revanced.patches.vkvideo.e2e.*"

# Structural audit classes only (PR-blocking `smali-audit` CI job): field opcodes,
# register types, conditional polarity and the structural invariants. No device
# and no APK, so it runs on every push.
test-audit:
	./gradlew :patches:cleanTest :patches:test \
		--tests "*FieldOpcodeAuditTest" \
		--tests "*RegisterTypeAuditTest" \
		--tests "*ConditionalPolarityAuditTest" \
		--tests "*E2eStructuralInvariantsTest"

# Deterministic structural suite (PR-blocking, no device, no APK snapshot).
test-e2e-static:
	./gradlew :patches:cleanTest :patches:test --tests "app.revanced.patches.vkvideo.sponsorskip.E2eStructuralInvariantsTest"

# Device layer (scripts/e2e, Samsung default). Run locally/nightly, never in CI.
e2e-cold-launch:
	./scripts/e2e/cold-launch.sh

e2e-install-login:
	./scripts/e2e/install-preserves-login.sh $(APK_DIR)

# Dry-run every agent-judgment scenario (no device). Real runs live in the
# agent playbook: docs/e2e-agent-playbook.md.
test-e2e-agent:
	@set -e; for s in scripts/e2e/agent-scenarios/*.sh; do \
		echo "== $$s"; E2E_DRY_RUN=1 "$$s"; \
	done

# Redesign probe kit; `make probe APK=path/to/base.apk` or dry-run without APK.
probe:
	./scripts/e2e/redesign-probe/probe.sh $(if $(APK),--apk "$(APK)",--dry-run)

check:
	./gradlew check

# Version-discipline unit tests for the tagged release workflow.
test-release-scripts:
	bash scripts/release/tests/verify-version-test.sh

fetch-apk:
	./scripts/fetch-apk.sh

# Patch a base APK. The wrapper fails the step on any CLI SEVERE line, which the
# CLI itself does not (issue #114 baseline).
#   make patch BASE=/path/base.apk [APK_OUT=out/patched.apk] [BUNDLE=tools/vk-video-patches.rvp]
BUNDLE ?= $(CURDIR)/patches/build/libs/vk-video-patches.rvp
APK_OUT ?= $(CURDIR)/out/patched.apk

patch:
	./gradlew rvp
	@mkdir -p "$(dir $(APK_OUT))"
	./scripts/run-cli-strict.sh -p "$(BUNDLE)" -b -o "$(APK_OUT)" "$(BASE)"

rvp:
	./gradlew rvp

clean:
	./gradlew clean
