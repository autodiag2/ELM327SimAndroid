#!/bin/bash
set -e

media_dir="$(cd "$(dirname "$0")" && pwd)"
root_dir="$(cd "$media_dir/.." && pwd)"
destination="$root_dir/fastlane/metadata/android/en-US/images"

source "$media_dir/screenshots.sh"

if [[ ! -d "$destination" ]]; then
    echo "Fastlane images directory not found: $destination" >&2
    exit 1
fi

# Check every input before changing the existing Fastlane images.
for image in "logo/logo.png" "${screenshots[@]}"; do
    if [[ ! -s "$media_dir/$image" ]]; then
        echo "Missing or empty image: $media_dir/$image" >&2
        exit 1
    fi
done

mkdir -p "$destination/phoneScreenshots"
cp -f "$media_dir/logo/logo.png" "$destination/icon.png"

index=1
for screenshot in "${screenshots[@]}"; do
    cp -f "$media_dir/$screenshot" "$destination/phoneScreenshots/$index.png"
    index=$((index + 1))
done

# Remove the two obsolete slots from the previous five-screen layout.
rm -f "$destination/phoneScreenshots/4.png" "$destination/phoneScreenshots/5.png"

echo "Fastlane images updated"
