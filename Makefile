.PHONY: all build test test-e2e test-e2e-static e2e-cold-launch e2e-install-login check fetch-apk rvp clean

all: build

build:
	./gradlew build

test:
	./gradlew test $(if $(TEST_FILTER),--tests "$(TEST_FILTER)")

test-e2e:
	./gradlew -Dvkvideo.e2e=true :patches:cleanTest :patches:test --tests "app.revanced.patches.vkvideo.e2e.*"

# Deterministic structural suite (PR-blocking, no device, no APK snapshot).
test-e2e-static:
	./gradlew :patches:cleanTest :patches:test --tests "app.revanced.patches.vkvideo.sponsorskip.E2eStructuralInvariantsTest"

# Device layer (scripts/e2e, Samsung default). Run locally/nightly, never in CI.
e2e-cold-launch:
	./scripts/e2e/cold-launch.sh

e2e-install-login:
	./scripts/e2e/install-preserves-login.sh $(APK_DIR)

check:
	./gradlew check

fetch-apk:
	./scripts/fetch-apk.sh

rvp:
	./gradlew rvp

clean:
	./gradlew clean
