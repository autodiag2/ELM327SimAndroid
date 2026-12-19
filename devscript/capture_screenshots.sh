#!/bin/bash
set -e

root_dir="$(cd "$(dirname "$0")/.." && pwd)"
media_dir="$root_dir/media"
source "$media_dir/screenshots.sh"

temporary_screenshot=""
trap '[[ -z "$temporary_screenshot" ]] || rm -f "$temporary_screenshot"' EXIT

for screenshot in "${screenshots[@]}"; do
    read -r -p "Navigate to ${screenshot%.png} [Y/i/n]: " answer || exit 1
    case "${answer:-Y}" in
        Y|y)
            temporary_screenshot=$(mktemp "$media_dir/.screenshot.XXXXXX")
            if ! adb exec-out screencap -p > "$temporary_screenshot" || [[ ! -s "$temporary_screenshot" ]]; then
                echo "Screenshot failed: $media_dir/$screenshot" >&2
                exit 1
            fi
            chmod 644 "$temporary_screenshot"
            mv -f "$temporary_screenshot" "$media_dir/$screenshot"
            temporary_screenshot=""
            echo "Saved: $media_dir/$screenshot"
            ;;
        i|I) echo "Skipping $screenshot" ;;
        n|N) echo "Screenshot capture cancelled." >&2; exit 1 ;;
        *) echo "Invalid answer: $answer" >&2; exit 1 ;;
    esac
done
