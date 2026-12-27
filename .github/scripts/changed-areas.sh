#!/usr/bin/env bash
# Reads the names of changed files, one per line, and says which parts of the project need testing.
# A file nobody has thought of here gets everything tested.
set -euo pipefail

app=false backend=false site=false
while IFS= read -r file; do
  case "$file" in
    "") ;;
    # The backend tests read these positions as well.
    app/src/test/resources/region/*) app=true backend=true ;;
    app/*) app=true ;;
    *.md | docs/* | LICENSE | .impeccable/* | .github/FUNDING.yml) ;;
    backend/*) backend=true ;;
    site/*) site=true ;;
    scripts/* | gradle/* | gradlew | gradlew.bat | gradle.properties | *.gradle.kts) app=true ;;
    *) app=true backend=true site=true ;;
  esac
done
printf 'app=%s\nbackend=%s\nsite=%s\n' "$app" "$backend" "$site"
