from pathlib import Path
import xml.etree.ElementTree as ET
from xml.sax.saxutils import escape

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "app/src/main/res"
NS = "{http://www.w3.org/2000/svg}"


def tag(node):
    return node.tag.removeprefix(NS)


def attr(value):
    return escape(str(value), {'"': "&quot;"})


def rounded_rect(x, y, w, h, r):
    x, y, w, h, r = map(float, (x, y, w, h, r))
    if not r:
        return f"M{x:g} {y:g}h{w:g}v{h:g}h{-w:g}Z"
    return (f"M{x+r:g} {y:g}H{x+w-r:g}a{r:g} {r:g} 0 0 1 {r:g} {r:g}"
            f"V{y+h-r:g}a{r:g} {r:g} 0 0 1 {-r:g} {r:g}H{x+r:g}"
            f"a{r:g} {r:g} 0 0 1 {-r:g} {-r:g}V{y+r:g}"
            f"a{r:g} {r:g} 0 0 1 {r:g} {-r:g}Z")


def path_xml(node, mono=False):
    if tag(node) == "rect":
        d = rounded_rect(node.get("x", 0), node.get("y", 0), node.get("width"),
                         node.get("height"), node.get("rx", 0))
    else:
        d = node.attrib["d"]
    fill = node.get("fill", "none")
    stroke = node.get("stroke")
    color = "#FFFFFF" if mono else fill
    if fill == "none":
        color = "#00000000"
    fields = [f'android:fillColor="{attr(color)}"', f'android:pathData="{attr(d)}"']
    if stroke:
        fields += [f'android:strokeColor="{attr("#FFFFFF" if mono else stroke)}"',
                   f'android:strokeWidth="{attr(node.get("stroke-width", "1"))}"']
    return "    <path " + " ".join(fields) + " />\n"


def vector(body, w, h, dpw, dph):
    return (f'<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            f'    android:width="{dpw}dp" android:height="{dph}dp"\n'
            f'    android:viewportWidth="{w}" android:viewportHeight="{h}">\n'
            + body + '</vector>\n')


def write(path, content):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")


icon = ET.parse(ROOT / "design/astra_icon.svg").getroot()
mark = next(n for n in icon if n.get("id") == "Generated icon")
paths = [p for group in mark if group.get("id") != "background"
         for p in group.iter() if tag(p) == "path"]
assert len(paths) == 10
for mono, name in [(False, "astra_icon_foreground"), (True, "astra_icon_monochrome")]:
    # Scale the complete mark uniformly about its center to fit the 66dp safe circle.
    body = ('    <group android:pivotX="256" android:pivotY="256" '
            'android:scaleX="0.9" android:scaleY="0.9">\n'
            + "".join(path_xml(p, mono) for p in paths) + "    </group>\n")
    write(RES / f"drawable/{name}.xml", vector(body, 512, 512, 108, 108))

lockup = ET.parse(ROOT / "design/astra_lockup.svg").getroot()
group = next(n for n in lockup.iter() if n.get("id") == "Lockup / Horizontal")


def convert(node):
    kind = tag(node)
    if kind in ("path", "rect"):
        return path_xml(node)
    if kind != "g":
        raise ValueError(f"Unsupported SVG element {kind}")
    body = "".join(convert(c) for c in node)
    if node.get("id") == "Mark":
        clip = rounded_rect(32, 24, 152, 152, 36)
        return (f'    <group>\n    <clip-path android:pathData="{clip}" />\n'
                + body + "    </group>\n")
    return body


write(RES / "drawable/astra_lockup.xml", vector(convert(group), 1152, 200, 1152, 200))
