#!/bin/bash

ORIGIN="./media"
CHANGELOG_DIR="fastlane/metadata/android/en-US/changelogs"

log() {
    echo
    echo "==> $1"
}

fail() {
    echo "ERROR: $1" >&2
    exit 1
}

# ----------------------------------------------------------------------
# 1. Check that we are at the repository root
# ----------------------------------------------------------------------

log "Checking repository root"

[[ -d "$ORIGIN" ]] || fail "media/ directory not found. Run this script from the repository root."
[[ -f "./gradlew" ]] || fail "gradlew not found. Run this script from the repository root."
[[ -f "./release_notes.txt" ]] || fail "release_notes.txt not found in repository root."
[[ -f "$ORIGIN/update_fastlane.sh" ]] || fail "media/update_fastlane.sh not found."
[[ -f "$ORIGIN/screenshots.sh" ]] || fail "media/screenshots.sh not found."
[[ -x "./devscript/capture_screenshots.sh" ]] || fail "devscript/capture_screenshots.sh not found or not executable."

echo "Repository root: $(pwd)"
echo "media/: OK"
echo "gradlew: OK"
echo "release_notes.txt: OK"
echo "media/update_fastlane.sh: OK"

# ----------------------------------------------------------------------
# 2. Take release screenshots
# ----------------------------------------------------------------------

source "$ORIGIN/screenshots.sh"
log "Capturing release screenshots"
./devscript/capture_screenshots.sh || fail "Screenshot capture cancelled or failed."

# ----------------------------------------------------------------------
# 3. Copy release notes to the next changelog number
# ----------------------------------------------------------------------

log "Preparing release notes"

version_code=$(sed -nE 's/^[[:space:]]*versionCode[[:space:]]+([0-9]+).*$/\1/p' app/build.gradle | head -n1)
[[ "$version_code" =~ ^[0-9]+$ ]] || fail "versionCode not found in app/build.gradle."

next_version=$((version_code + 1))
changelog_file="$CHANGELOG_DIR/${next_version}.txt"

echo "Current versionCode: ${version_code}"
echo "Next version: v${next_version}.txt"

log "Copying release notes"

echo "Last changelog: ${last_changelog}.txt"
echo "Next changelog: ${next_changelog}.txt"

cp "./release_notes.txt" "$changelog_file"

echo "Created: $changelog_file"

# ----------------------------------------------------------------------
# 4. Update Fastlane metadata/media
# ----------------------------------------------------------------------

log "Running media/update_fastlane.sh"

./media/update_fastlane.sh || fail "Fastlane update failed."

# 4.1. Saving changes
git add .
git commit -m "update release metadatas"

# ----------------------------------------------------------------------
# 5. Bump version
# ----------------------------------------------------------------------

log "Running Gradle version bump"

./gradlew bumpVersion

# ----------------------------------------------------------------------
# Done
# ----------------------------------------------------------------------

log "Release preparation complete"

echo "Screenshots:"
for screenshot in "${screenshots[@]}"; do
    if [[ -f "$ORIGIN/$screenshot" ]]; then
        echo "  $ORIGIN/$screenshot"
    fi
done

echo "Changelog:"
echo "  $changelog_file"
