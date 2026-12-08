#!/usr/bin/env python3

import argparse
import json
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path
from xml.parsers import expat

RESOURCE_TYPES = {"string", "string-array", "plurals", "array"}
LOCALE_DIR = re.compile(r"values-(?:[a-z]{2,3}(?:-r[A-Z]{2})?|b\+[A-Za-z0-9+]+)$")


def get_resource_type(tag, attrs):
    return attrs.get("type", "") if tag == "item" else tag


def get_resource_text(element, resource_type):
    if resource_type in {"string-array", "array", "plurals"}:
        parts = []
        for item in element.findall("item"):
            label = item.get("quantity") or item.get("name")
            value = "".join(item.itertext()).strip()
            parts.append(f"{label}: {value}" if label else value)
        return " | ".join(parts)

    return "".join(element.itertext()).strip()


def read_resources(path):
    data = path.read_bytes()
    lines = {}
    parser = expat.ParserCreate()
    depth = 0

    def start(tag, attrs):
        nonlocal depth

        if depth == 1:
            resource_type = get_resource_type(tag, attrs)
            name = attrs.get("name")

            if resource_type in RESOURCE_TYPES and name:
                lines[(resource_type, name)] = parser.CurrentLineNumber

        depth += 1

    def end(tag):
        nonlocal depth
        depth -= 1

    parser.StartElementHandler = start
    parser.EndElementHandler = end
    parser.Parse(data, True)

    root = ET.fromstring(data)
    resources = {}

    for element in root:
        resource_type = get_resource_type(element.tag, element.attrib)
        name = element.get("name")

        if resource_type not in RESOURCE_TYPES or not name:
            continue

        if element.get("translatable", "true").lower() == "false":
            continue

        key = (resource_type, name)
        resources[key] = (
            lines.get(key, 1),
            get_resource_text(element, resource_type)
        )

    return resources


def main():
    arg_parser = argparse.ArgumentParser()
    arg_parser.add_argument(
        "res_dir",
        nargs="?",
        type=Path,
        default=Path("app/src/main/res")
    )
    args = arg_parser.parse_args()

    res_dir = args.res_dir
    reference = res_dir / "values" / "strings.xml"

    if not reference.is_file():
        print(f"Reference file not found: {reference}", file=sys.stderr)
        return 2

    try:
        base_resources = read_resources(reference)
        locale_files = sorted(
            path for path in res_dir.glob("values-*/strings.xml")
            if LOCALE_DIR.fullmatch(path.parent.name)
        )

        missing_count = 0

        for locale_file in locale_files:
            locale_resources = read_resources(locale_file)
            missing = sorted(base_resources.keys() - locale_resources.keys())

            for key in missing:
                line, value = base_resources[key]
                resource_type, name = key
                print(
                    f"{reference}:{line}: "
                    f"missing in {locale_file} "
                    f"[{resource_type}/{name}]: "
                    f"{json.dumps(value, ensure_ascii=False)}"
                )
                missing_count += 1

        if missing_count:
            print(f"\n{missing_count} missing translation(s)")
        else:
            print("All translations are complete.")

        return 1 if missing_count else 0

    except (OSError, ET.ParseError, expat.ExpatError) as error:
        print(f"Error: {error}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
