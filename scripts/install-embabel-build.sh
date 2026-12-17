#!/usr/bin/env bash
# Builds and installs com.embabel.build:embabel-build-parent (and its BOM POMs) from
# public source into ~/.m2/repository using only public Maven Central.
# Fast-paths in <10ms when the expected version is already cached in ~/.m2/repository.
set -euo pipefail

EMBABEL_BUILD_REPO="${EMBABEL_BUILD_REPO:-https://github.com/embabel/embabel-build.git}"
EMBABEL_BUILD_REF="${EMBABEL_BUILD_REF:-main}"
EMBABEL_BUILD_VERSION="${EMBABEL_BUILD_VERSION:-2.0.6-SNAPSHOT}"
M2_REPO="${MAVEN_REPO_LOCAL:-${HOME}/.m2/repository}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
SETTINGS_FILE="${MAVEN_SETTINGS_FILE:-${REPO_ROOT}/.mvn/public-maven-settings.xml}"

MARKER="${M2_REPO}/com/embabel/build/embabel-build-parent/${EMBABEL_BUILD_VERSION}/embabel-build-parent-${EMBABEL_BUILD_VERSION}.pom"
if [[ "${FORCE_INSTALL:-0}" != "1" && -f "${MARKER}" ]]; then
  echo "embabel-build ${EMBABEL_BUILD_VERSION} already present in ${M2_REPO}; skipping source build."
  exit 0
fi

WORK_DIR="$(mktemp -d)"
trap 'rm -rf "${WORK_DIR}"' EXIT

echo "Cloning ${EMBABEL_BUILD_REPO} (${EMBABEL_BUILD_REF})..."
git clone --depth 1 --branch "${EMBABEL_BUILD_REF}" -q "${EMBABEL_BUILD_REPO}" "${WORK_DIR}"

MVN_ARGS=(-B -ntp -Dspotless.check.skip=true -Dspotless.apply.skip=true "-Dmaven.repo.local=${M2_REPO}")
if [[ -f "${SETTINGS_FILE}" ]]; then
  MVN_ARGS+=(-s "${SETTINGS_FILE}")
fi

echo "Installing embabel-build POMs from source into ${M2_REPO}..."
mvn "${MVN_ARGS[@]}" -f "${WORK_DIR}/pom.xml" install
