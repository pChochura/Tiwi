#!/usr/bin/env bash
set -euo pipefail

# Pushes the Play Store listing (texts, images, details). DRY RUN by default.
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PS_DIR="${SCRIPT_DIR}/play-store"
VENV_DIR="${PS_DIR}/.venv"
REQ_FILE="${PS_DIR}/requirements.txt"

if [[ "${1:-}" == "-h" || "${1:-}" == "--help" ]]; then
    cat <<EOF
Usage: $(basename "$0") [--commit] [--lang LANG]... [--skip-images] [-c KEY.json]
                        [--contact-email E] [--contact-website URL]

Default is a DRY RUN: the edit is validated by Google Play and then deleted.
Pass --commit to publish the listing.

Regenerate images:  ${VENV_DIR}/bin/python ${PS_DIR}/prepare_assets.py
Validate texts:     ${VENV_DIR}/bin/python ${PS_DIR}/listing_text.py
EOF
    exit 0
fi

if [ ! -d "$VENV_DIR" ]; then
    python3 -m venv "$VENV_DIR"
fi
"${VENV_DIR}/bin/pip" install -q -r "$REQ_FILE"

exec "${VENV_DIR}/bin/python" "${PS_DIR}/push_listing.py" "$@"
