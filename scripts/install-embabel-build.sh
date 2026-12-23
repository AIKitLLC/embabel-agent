#!/usr/bin/env bash
# Builds and installs com.embabel.build:embabel-build-parent (and its BOM POMs) from
# public source into ~/.m2/repository using only public Maven Central.
# Auto-detects the required parent version from pom.xml and resolves the matching commit/tag
# in embabel/embabel-build even after upstream main advances to the next SNAPSHOT iteration.
# Fast-paths in <10ms when the expected version is already cached in ~/.m2/repository.
set -euo pipefail

EMBABEL_BUILD_REPO="${EMBABEL_BUILD_REPO:-https://github.com/embabel/embabel-build.git}"
EMBABEL_BUILD_REF="${EMBABEL_BUILD_REF:-main}"
M2_REPO="${MAVEN_REPO_LOCAL:-${HOME}/.m2/repository}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
TARGET_POM="${TARGET_POM:-${REPO_ROOT}/pom.xml}"
SETTINGS_FILE="${MAVEN_SETTINGS_FILE:-${REPO_ROOT}/.mvn/public-maven-settings.xml}"

if [[ -z "${EMBABEL_BUILD_VERSION:-}" && -f "${TARGET_POM}" ]]; then
  EMBABEL_BUILD_VERSION="$(awk '/<artifactId>embabel-build-parent<\/artifactId>/{f=1;next} f && /<version>/{gsub(/.*<version>|<\/version>.*/,""); gsub(/^[[:space:]]+|[[:space:]]+$/,""); print; exit}' "${TARGET_POM}")"
fi
EMBABEL_BUILD_VERSION="${EMBABEL_BUILD_VERSION:-2.0.6-SNAPSHOT}"

MARKER="${M2_REPO}/com/embabel/build/embabel-build-parent/${EMBABEL_BUILD_VERSION}/embabel-build-parent-${EMBABEL_BUILD_VERSION}.pom"
if [[ "${FORCE_INSTALL:-0}" != "1" && -z "${EMBABEL_BUILD_DEPLOY_REPO:-}" && -f "${MARKER}" ]]; then
  echo "embabel-build ${EMBABEL_BUILD_VERSION} already present in ${M2_REPO}; skipping source build."
  exit 0
fi

WORK_DIR="$(mktemp -d)"
trap 'rm -rf "${WORK_DIR}"' EXIT

echo "Cloning ${EMBABEL_BUILD_REPO} (${EMBABEL_BUILD_REF}) for version ${EMBABEL_BUILD_VERSION}..."
git clone --depth 30 --branch "${EMBABEL_BUILD_REF}" -q "${EMBABEL_BUILD_REPO}" "${WORK_DIR}"

MATCHED_REF=""
if grep -q "<version>${EMBABEL_BUILD_VERSION}</version>" "${WORK_DIR}/pom.xml"; then
  MATCHED_REF="HEAD"
else
  for candidate_tag in "v${EMBABEL_BUILD_VERSION}" "embabel-build-parent-${EMBABEL_BUILD_VERSION}"; do
    if git -C "${WORK_DIR}" fetch --depth 1 -q origin "refs/tags/${candidate_tag}:refs/tags/${candidate_tag}" 2>/dev/null; then
      git -C "${WORK_DIR}" checkout -q "tags/${candidate_tag}"
      if grep -q "<version>${EMBABEL_BUILD_VERSION}</version>" "${WORK_DIR}/pom.xml"; then
        MATCHED_REF="${candidate_tag}"
        break
      fi
    fi
  done
  if [[ -z "${MATCHED_REF}" ]]; then
    for sha in $(git -C "${WORK_DIR}" log --format=%H -n 30); do
      pom_txt="$(git -C "${WORK_DIR}" show "${sha}:pom.xml" 2>/dev/null || true)"
      if [[ "${pom_txt}" == *"<version>${EMBABEL_BUILD_VERSION}</version>"* ]]; then
        git -C "${WORK_DIR}" checkout -q "${sha}"
        MATCHED_REF="${sha}"
        break
      fi
    done
  fi
fi

if [[ -z "${MATCHED_REF}" ]]; then
  echo "ERROR: Could not locate embabel-build commit/tag matching version ${EMBABEL_BUILD_VERSION}" >&2
  exit 1
fi
echo "Resolved embabel-build ${EMBABEL_BUILD_VERSION} at ${MATCHED_REF}"

find "${M2_REPO}" -name '*.lastUpdated' -delete 2>/dev/null || true

MVN_ARGS=(
  -B -ntp
  -Dspotless.check.skip=true
  -Dspotless.apply.skip=true
  -Daether.transport.http.retryHandler.count=6
  -Daether.transport.http.retryHandler.interval=2000
  -Daether.transport.http.retryHandler.intervalMax=15000
  -Daether.transport.http.retryHandler.serviceUnavailable=429,503
  -Daether.transport.http.maxConnectionsPerRoute=4
  -Daether.connector.basic.threads=2
  "-Dmaven.repo.local=${M2_REPO}"
)
if [[ -f "${SETTINGS_FILE}" ]]; then
  MVN_ARGS+=(-s "${SETTINGS_FILE}")
fi

if [[ -n "${EMBABEL_BUILD_DEPLOY_REPO:-}" ]]; then
  echo "Installing & deploying embabel-build ${EMBABEL_BUILD_VERSION} POMs to ${EMBABEL_BUILD_DEPLOY_REPO}..."
  mvn "${MVN_ARGS[@]}" "-DaltDeploymentRepository=${EMBABEL_BUILD_DEPLOY_REPO}" -f "${WORK_DIR}/pom.xml" deploy
else
  echo "Installing embabel-build ${EMBABEL_BUILD_VERSION} POMs from source into ${M2_REPO}..."
  mvn "${MVN_ARGS[@]}" -f "${WORK_DIR}/pom.xml" install
fi
