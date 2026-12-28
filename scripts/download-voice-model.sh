#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 SuKey contributors
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Downloads the official offline Mandarin Vosk ASR model (vosk-model-small-cn-0.22)
# into app/src/main/assets/voice-model/cn/ so SuKey builds with bundled offline voice input.

set -euo pipefail

MODEL_URL="${MODEL_URL:-https://alphacephei.com/vosk/models/vosk-model-small-cn-0.22.zip}"
MODEL_DIR_NAME="${MODEL_DIR_NAME:-vosk-model-small-cn-0.22}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
TARGET_DIR="${REPO_ROOT}/app/src/main/assets/voice-model/cn"
MARKER_FILE="${TARGET_DIR}/am/final.mdl"

if [[ -f "${MARKER_FILE}" && "${1:-}" != "--force" ]]; then
  echo "Offline voice model already present at ${TARGET_DIR} (pass --force to re-download)."
  exit 0
fi

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "${TMP_DIR}"' EXIT

echo "Downloading ${MODEL_URL} ..."
curl -fL "${MODEL_URL}" -o "${TMP_DIR}/${MODEL_DIR_NAME}.zip"

echo "Extracting archive ..."
unzip -q "${TMP_DIR}/${MODEL_DIR_NAME}.zip" -d "${TMP_DIR}/extracted"

if [[ ! -d "${TMP_DIR}/extracted/${MODEL_DIR_NAME}" ]]; then
  echo "Error: expected directory '${MODEL_DIR_NAME}' inside archive." >&2
  exit 1
fi

rm -rf "${TARGET_DIR}"
mkdir -p "${TARGET_DIR}"
cp -R "${TMP_DIR}/extracted/${MODEL_DIR_NAME}/." "${TARGET_DIR}/"

if [[ ! -f "${MARKER_FILE}" ]]; then
  echo "Error: verification failed (missing ${MARKER_FILE})." >&2
  exit 1
fi

echo "Successfully installed offline voice model to ${TARGET_DIR}"
