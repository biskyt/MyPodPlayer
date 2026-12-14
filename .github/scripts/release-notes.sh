#!/usr/bin/env bash
# Prints a version's own section of CHANGELOG.md (the lines under "## <version>", up to the next "## "). The GitHub
# release and Play's "What's new" both use it, so that they always have the same notes.
# Usage: release-notes.sh <version>   (fails when the section is missing or empty)
set -euo pipefail
notes=$(awk -v v="## $1" '$0 == v {f = 1; next} /^## / {if (f) exit} f' CHANGELOG.md)
[ -n "$(printf '%s' "$notes" | tr -d '[:space:]')" ] || { echo "CHANGELOG.md has no section for $1" >&2; exit 1; }
printf '%s\n' "$notes"
