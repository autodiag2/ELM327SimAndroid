#!/usr/bin/env python3
"""Regenerate compat drawable fallbacks. Requires rsvg-convert on PATH."""

from pathlib import Path
import re
import subprocess
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "app/src/main/res"
OUT = ROOT / "app/src/compat/res"
ANDROID = "{http://schemas.android.com/apk/res/android}"

COLORS = {
    "?attr/colorControlNormal": ("#657b83", "#839496"),
    "?attr/android:textColor": ("#657b83", "#839496"),
    "?attr/android:textColorSecondary": ("#586e75", "#586e75"),
    "?android:attr/textColorPrimary": ("#de000000", "#ffffffff"),
    "@android:color/transparent": ("#00000000", "#00000000"),
}
for color in ET.parse(RES / "values/colors.xml").getroot():
    if color.tag == "color" and color.text and color.text.startswith("#"):
        COLORS["@color/" + color.attrib["name"]] = (color.text, color.text)

SHAPE_COLORS = {
    "?attr/colorControlNormal": "@color/compat_control_normal",
    "?attr/colorPrimary": "@color/compat_primary",
    "?attr/colorAccent": "@color/sol_blue",
    "?android:attr/colorBackground": "@color/compat_background",
    "?attr/android:colorBackground": "@color/compat_background",
    "?attr/android:textColor": "@color/compat_text",
}


def svg_color(value, night):
    color = COLORS[value][night] if value in COLORS else value
    if re.fullmatch(r"#[0-9a-fA-F]{8}", color):
        alpha, rgb = color[1:3], color[3:]
        return "#" + rgb, int(alpha, 16) / 255
    if color.startswith("#"):
        return color, 1
    raise ValueError(f"Unsupported vector color {value}")


def vector_svg(path, night):
    root = ET.parse(path).getroot()
    width = float(root.attrib[ANDROID + "width"].removesuffix("dp"))
    height = float(root.attrib[ANDROID + "height"].removesuffix("dp"))
    viewport = f"0 0 {root.attrib[ANDROID + 'viewportWidth']} {root.attrib[ANDROID + 'viewportHeight']}"
    svg = ET.Element("svg", xmlns="http://www.w3.org/2000/svg", viewBox=viewport,
                     width=str(round(width * 2)), height=str(round(height * 2)))
    tint = root.get(ANDROID + "tint")
    for item in root:
        if item.tag != "path":
            raise ValueError(f"Unsupported vector element in {path}: {item.tag}")
        attrs = {"d": item.attrib[ANDROID + "pathData"]}
        for android, key in (("fillColor", "fill"), ("strokeColor", "stroke")):
            value = item.get(ANDROID + android)
            if value is None:
                attrs[key] = "none"
                continue
            color, opacity = svg_color(value, night)
            if opacity == 0:
                attrs[key] = "none"
            else:
                if tint:
                    color, opacity = svg_color(tint, night)
                attrs[key] = color
                attrs[key + "-opacity"] = str(opacity)
        for android, key in (("strokeWidth", "stroke-width"), ("strokeLineCap", "stroke-linecap"),
                             ("strokeLineJoin", "stroke-linejoin")):
            if ANDROID + android in item.attrib:
                attrs[key] = item.attrib[ANDROID + android]
        ET.SubElement(svg, "path", attrs)
    return ET.tostring(svg)


def main():
    for vector in sorted((RES / "drawable-anydpi-v21").glob("*.xml")):
        light = vector_svg(vector, False)
        dark = vector_svg(vector, True)
        for qualifier, svg in (("drawable-xhdpi", light), ("drawable-night-xhdpi", dark)):
            if qualifier == "drawable-night-xhdpi" and dark == light:
                (OUT / qualifier / (vector.stem + ".png")).unlink(missing_ok=True)
                continue
            directory = OUT / qualifier
            directory.mkdir(parents=True, exist_ok=True)
            subprocess.run(["rsvg-convert", "-o", str(directory / (vector.stem + ".png"))],
                           input=svg, check=True)

    for drawable in sorted((RES / "drawable-v21").glob("*.xml")):
        content = drawable.read_text()
        if "?" not in content:
            continue
        if drawable.stem == "sim_overview_header_button":
            content = """<selector xmlns:android="http://schemas.android.com/apk/res/android">
    <item android:state_selected="true">
        <shape><solid android:color="@color/sol_blue" /><corners android:radius="8dp" /></shape>
    </item>
    <item android:state_pressed="true">
        <shape><solid android:color="@color/compat_highlight" /><corners android:radius="8dp" /></shape>
    </item>
    <item>
        <shape><solid android:color="@android:color/transparent" /><corners android:radius="8dp" /></shape>
    </item>
</selector>
"""
        else:
            for value, replacement in SHAPE_COLORS.items():
                content = content.replace(value, replacement)
            if re.search(r"""=["']\?""", content):
                raise ValueError(f"Unmapped theme attribute in {drawable}")
        (RES / "drawable" / drawable.name).write_text(content)


if __name__ == "__main__":
    main()
