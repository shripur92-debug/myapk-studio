#!/usr/bin/env python3
"""Apply app-config.json, icon.png, optional splash.png, and assets/ to android-template."""

from __future__ import annotations

import json
import os
import re
import shutil
import sys
from pathlib import Path
from xml.sax.saxutils import escape as xml_escape

from PIL import Image, ImageDraw

REPO_ROOT = Path(__file__).resolve().parents[2]
TEMPLATE_DIR = REPO_ROOT / "android-template"
APP_DIR = TEMPLATE_DIR / "app"
MAIN_DIR = APP_DIR / "src" / "main"
RES_DIR = MAIN_DIR / "res"
ASSETS_DIR = MAIN_DIR / "assets"
WWW_DIR = ASSETS_DIR / "www"

DEFAULT_COLORS = {
    "primary": "#6366F1",
    "status_bar": "#0F172A",
    "nav_bar": "#0F172A",
    "splash_bg": "#0F172A",
    "splash_text": "#F8FAFC",
    "icon_bg": "#0F172A",
}

LEGACY_ICON_SIZES = {
    "mipmap-mdpi": 48,
    "mipmap-hdpi": 72,
    "mipmap-xhdpi": 96,
    "mipmap-xxhdpi": 144,
    "mipmap-xxxhdpi": 192,
}

ADAPTIVE_FOREGROUND_SIZES = {
    "mipmap-mdpi": 108,
    "mipmap-hdpi": 162,
    "mipmap-xhdpi": 216,
    "mipmap-xxhdpi": 324,
    "mipmap-xxxhdpi": 432,
}


def sanitize_hex_color(value: object, fallback: str) -> str:
    if isinstance(value, str):
        candidate = value.strip()
        if re.fullmatch(r"#[0-9a-fA-F]{6}", candidate):
            return candidate.upper()
        if re.fullmatch(r"#[0-9a-fA-F]{8}", candidate):
            return candidate.upper()
        if re.fullmatch(r"#[0-9a-fA-F]{3}", candidate):
            r, g, b = candidate[1], candidate[2], candidate[3]
            return f"#{r}{r}{g}{g}{b}{b}".upper()
    return fallback


def sanitize_package_id(value: object, fallback: str = "com.studio.myapp") -> str:
    if not isinstance(value, str):
        return fallback
    cleaned = value.strip().lower()
    if re.fullmatch(r"[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+", cleaned):
        return cleaned
    parts = [re.sub(r"[^a-z0-9_]", "", p) for p in cleaned.split(".")]
    parts = [p for p in parts if p]
    fixed = []
    for p in parts:
        if p[0].isdigit():
            p = f"a{p}"
        fixed.append(p)
    if len(fixed) < 2:
        return fallback
    return ".".join(fixed)


def sanitize_version_name(value: object, fallback: str = "1.0.0") -> str:
    if not isinstance(value, str):
        return fallback
    cleaned = re.sub(r"[^0-9A-Za-z._-]", "", value.strip())
    return cleaned[:32] if cleaned else fallback


def sanitize_version_code(value: object, fallback: int = 1) -> int:
    try:
        code = int(value)
        return max(1, min(code, 2100000000))
    except (TypeError, ValueError):
        return fallback


def sanitize_filename_slug(name: str) -> str:
    slug = re.sub(r"[^A-Za-z0-9]+", "-", name.strip()).strip("-")
    return slug[:48] if slug else "MyApp"


def hex_to_rgba(hex_color: str) -> tuple[int, int, int, int]:
    h = hex_color.lstrip("#")
    if len(h) == 8:
        return (int(h[2:4], 16), int(h[4:6], 16), int(h[6:8], 16), int(h[0:2], 16))
    return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16), 255)


def is_color_light(hex_color: str) -> bool:
    r, g, b, _ = hex_to_rgba(hex_color)
    lum = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0
    return lum > 0.58


def escape_gradle_string(value: str) -> str:
    return value.replace("\\", "\\\\").replace('"', '\\"').replace("$", "\\$")


def escape_android_string_xml(value: str) -> str:
    # Escape characters significant to both XML and Android string resources
    escaped = xml_escape(value)
    escaped = escaped.replace("'", "\\'").replace('"', '\\"')
    if escaped.startswith("@") or escaped.startswith("?"):
        escaped = "\\" + escaped
    return escaped


def create_rounded_mask(size: int, shape: str) -> Image.Image:
    mask = Image.new("L", (size, size), 0)
    draw = ImageDraw.Draw(mask)
    if shape == "circle":
        draw.ellipse((0, 0, size - 1, size - 1), fill=255)
    elif shape == "squircle":
        radius = int(size * 0.28)
        draw.rounded_rectangle((0, 0, size - 1, size - 1), radius=radius, fill=255)
    else:
        radius = int(size * 0.18)
        draw.rounded_rectangle((0, 0, size - 1, size - 1), radius=radius, fill=255)
    return mask


def generate_fallback_icon(path: Path, bg_hex: str, primary_hex: str) -> None:
    size = 512
    img = Image.new("RGBA", (size, size), hex_to_rgba(bg_hex))
    draw = ImageDraw.Draw(img)
    p = hex_to_rgba(primary_hex)
    # Clean geometric studio badge
    draw.rounded_rectangle((68, 68, size - 68, size - 68), radius=96, fill=p)
    draw.rounded_rectangle((132, 132, size - 132, size - 132), radius=48, outline=(255, 255, 255, 235), width=20)
    # Minimal "play / code" chevron
    draw.polygon([(222, 198), (324, 256), (222, 314)], fill=(255, 255, 255, 245))
    path.parent.mkdir(parents=True, exist_ok=True)
    img.save(path, "PNG")


def compose_icon_layer(src_img: Image.Image, canvas_size: int, padding_pct: int) -> Image.Image:
    padding_pct = max(0, min(padding_pct, 35))
    inner_size = max(16, int(round(canvas_size * (1.0 - (padding_pct / 100.0) * 1.4))))
    resized = src_img.convert("RGBA").resize((inner_size, inner_size), Image.Resampling.LANCZOS)
    layer = Image.new("RGBA", (canvas_size, canvas_size), (0, 0, 0, 0))
    offset = ((canvas_size - inner_size) // 2, (canvas_size - inner_size) // 2)
    layer.paste(resized, offset, resized)
    return layer


def generate_icons(icon_path: Path, bg_hex: str, shape: str, padding_pct: int, splash_src: Path | None) -> None:
    src = Image.open(icon_path).convert("RGBA")
    bg_rgba = hex_to_rgba(bg_hex)

    # Generate adaptive foregrounds (safe zone is inner ~66%)
    for folder, size in ADAPTIVE_FOREGROUND_SIZES.items():
        out_dir = RES_DIR / folder
        out_dir.mkdir(parents=True, exist_ok=True)
        # Keep artwork comfortably inside adaptive safe zone
        safe_inner = int(round(size * 0.66 * (1.0 - max(0, min(padding_pct, 30)) / 100.0 * 0.6)))
        safe_inner = max(16, min(safe_inner, size))
        resized = src.resize((safe_inner, safe_inner), Image.Resampling.LANCZOS)
        fg = Image.new("RGBA", (size, size), (0, 0, 0, 0))
        offset = ((size - safe_inner) // 2, (size - safe_inner) // 2)
        fg.paste(resized, offset, resized)
        fg.save(out_dir / "ic_launcher_foreground.png", "PNG")

    # Generate legacy square/shaped + round icons
    for folder, size in LEGACY_ICON_SIZES.items():
        out_dir = RES_DIR / folder
        out_dir.mkdir(parents=True, exist_ok=True)

        base = Image.new("RGBA", (size, size), bg_rgba)
        fg = compose_icon_layer(src, size, padding_pct)
        base.alpha_composite(fg)

        shaped = Image.new("RGBA", (size, size), (0, 0, 0, 0))
        shaped.paste(base, (0, 0), create_rounded_mask(size, shape))
        shaped.save(out_dir / "ic_launcher.png", "PNG")

        rounded = Image.new("RGBA", (size, size), (0, 0, 0, 0))
        rounded.paste(base, (0, 0), create_rounded_mask(size, "circle"))
        rounded.save(out_dir / "ic_launcher_round.png", "PNG")

    # Generate splash_logo.png in drawable-nodpi
    splash_out_dir = RES_DIR / "drawable-nodpi"
    splash_out_dir.mkdir(parents=True, exist_ok=True)
    if splash_src and splash_src.exists():
        sp_img = Image.open(splash_src).convert("RGBA")
        sp_img.thumbnail((512, 512), Image.Resampling.LANCZOS)
        sp_img.save(splash_out_dir / "splash_logo.png", "PNG")
    else:
        base = Image.new("RGBA", (512, 512), bg_rgba)
        fg = compose_icon_layer(src, 512, padding_pct)
        base.alpha_composite(fg)
        shaped = Image.new("RGBA", (512, 512), (0, 0, 0, 0))
        shaped.paste(base, (0, 0), create_rounded_mask(512, shape))
        shaped.save(splash_out_dir / "splash_logo.png", "PNG")


def update_build_gradle(package_id: str, version_code: int, version_name: str) -> None:
    gradle_path = APP_DIR / "build.gradle.kts"
    content = gradle_path.read_text(encoding="utf-8")
    content = re.sub(
        r'applicationId\s*=\s*"[^"]*"',
        f'applicationId = "{escape_gradle_string(package_id)}"',
        content,
        count=1,
    )
    content = re.sub(
        r"versionCode\s*=\s*\d+",
        f"versionCode = {version_code}",
        content,
        count=1,
    )
    content = re.sub(
        r'versionName\s*=\s*"[^"]*"',
        f'versionName = "{escape_gradle_string(version_name)}"',
        content,
        count=1,
    )
    gradle_path.write_text(content, encoding="utf-8")


def update_values(
    app_name: str,
    primary_hex: str,
    status_bar_hex: str,
    nav_bar_hex: str,
    splash_bg_hex: str,
    splash_text_hex: str,
    icon_bg_hex: str,
    light_status_icons: bool,
) -> None:
    values_dir = RES_DIR / "values"
    values_dir.mkdir(parents=True, exist_ok=True)

    strings_xml = f"""<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="app_name">{escape_android_string_xml(app_name)}</string>
</resources>
"""
    (values_dir / "strings.xml").write_text(strings_xml, encoding="utf-8")

    colors_xml = f"""<?xml version="1.0" encoding="utf-8"?>
<resources>
    <color name="app_primary">{primary_hex}</color>
    <color name="app_status_bar">{status_bar_hex}</color>
    <color name="app_nav_bar">{nav_bar_hex}</color>
    <color name="app_splash_bg">{splash_bg_hex}</color>
    <color name="app_splash_text">{splash_text_hex}</color>
    <color name="ic_launcher_background">{icon_bg_hex}</color>
</resources>
"""
    (values_dir / "colors.xml").write_text(colors_xml, encoding="utf-8")

    light_flag = "true" if light_status_icons else "false"
    themes_xml = f"""<?xml version="1.0" encoding="utf-8"?>
<resources>
    <style name="Theme.MyApkApp" parent="Theme.AppCompat.DayNight.NoActionBar">
        <item name="colorPrimary">@color/app_primary</item>
        <item name="colorPrimaryDark">@color/app_status_bar</item>
        <item name="colorAccent">@color/app_primary</item>
        <item name="android:windowBackground">@color/app_splash_bg</item>
        <item name="android:statusBarColor">@color/app_status_bar</item>
        <item name="android:navigationBarColor">@color/app_nav_bar</item>
        <item name="android:windowLightStatusBar">{light_flag}</item>
    </style>
</resources>
"""
    (values_dir / "themes.xml").write_text(themes_xml, encoding="utf-8")

    values_v28_dir = RES_DIR / "values-v28"
    values_v28_dir.mkdir(parents=True, exist_ok=True)
    themes_v28_xml = f"""<?xml version="1.0" encoding="utf-8"?>
<resources>
    <style name="Theme.MyApkApp" parent="Theme.AppCompat.DayNight.NoActionBar">
        <item name="colorPrimary">@color/app_primary</item>
        <item name="colorPrimaryDark">@color/app_status_bar</item>
        <item name="colorAccent">@color/app_primary</item>
        <item name="android:windowBackground">@color/app_splash_bg</item>
        <item name="android:statusBarColor">@color/app_status_bar</item>
        <item name="android:navigationBarColor">@color/app_nav_bar</item>
        <item name="android:windowLayoutInDisplayCutoutMode">shortEdges</item>
        <item name="android:windowLightStatusBar">{light_flag}</item>
    </style>
</resources>
"""
    (values_v28_dir / "themes.xml").write_text(themes_v28_xml, encoding="utf-8")


def update_manifest(orientation: str, perms: dict, source_mode: str) -> None:
    manifest_path = MAIN_DIR / "AndroidManifest.xml"
    content = manifest_path.read_text(encoding="utf-8")

    offline_only = bool(perms.get("offlineOnly", True))
    if source_mode == "url":
        # Website URL mode requires INTERNET permission
        offline_only = False

    lines = []
    if not offline_only:
        lines.append('    <uses-permission android:name="android.permission.INTERNET" />')
        lines.append('    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />')

    if perms.get("camera", False):
        lines.append('    <uses-permission android:name="android.permission.CAMERA" />')
        lines.append('    <uses-feature android:name="android.hardware.camera" android:required="false" />')

    if perms.get("microphone", False):
        lines.append('    <uses-permission android:name="android.permission.RECORD_AUDIO" />')
        lines.append('    <uses-permission android:name="android.permission.MODIFY_AUDIO_SETTINGS" />')

    if perms.get("location", False):
        lines.append('    <uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />')
        lines.append('    <uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION" />')

    if perms.get("vibration", True):
        lines.append('    <uses-permission android:name="android.permission.VIBRATE" />')

    if perms.get("storage", True):
        lines.append(
            '    <uses-permission\n'
            '        android:name="android.permission.WRITE_EXTERNAL_STORAGE"\n'
            '        android:maxSdkVersion="28" />'
        )
        lines.append(
            '    <uses-permission\n'
            '        android:name="android.permission.READ_EXTERNAL_STORAGE"\n'
            '        android:maxSdkVersion="32" />'
        )

    perm_block = (
        "<!-- CONFIG_PERMISSIONS_START -->\n"
        + ("\n".join(lines) + "\n" if lines else "")
        + "    <!-- CONFIG_PERMISSIONS_END -->"
    )
    content = re.sub(
        r"<!-- CONFIG_PERMISSIONS_START -->.*?<!-- CONFIG_PERMISSIONS_END -->",
        perm_block,
        content,
        flags=re.DOTALL,
    )

    android_orientation = {
        "portrait": "portrait",
        "landscape": "sensorLandscape",
        "auto": "unspecified",
    }.get(orientation, "portrait")
    content = re.sub(
        r'android:screenOrientation="[^"]*"',
        f'android:screenOrientation="{android_orientation}"',
        content,
        count=1,
    )

    cleartext = "false" if offline_only else "true"
    content = re.sub(
        r'android:usesCleartextTraffic="[^"]*"',
        f'android:usesCleartextTraffic="{cleartext}"',
        content,
        count=1,
    )

    manifest_path.write_text(content, encoding="utf-8")


def sync_web_assets(source_dir_name: str, entry_file: str, source_mode: str) -> None:
    if WWW_DIR.exists():
        shutil.rmtree(WWW_DIR)
    WWW_DIR.mkdir(parents=True, exist_ok=True)

    src_assets = REPO_ROOT / source_dir_name
    if source_mode != "url" and src_assets.exists() and src_assets.is_dir():
        for root, _, files in os.walk(src_assets):
            rel = Path(root).relative_to(src_assets)
            dest_root = WWW_DIR / rel
            dest_root.mkdir(parents=True, exist_ok=True)
            for fname in files:
                shutil.copy2(Path(root) / fname, dest_root / fname)

    entry_path = WWW_DIR / entry_file.lstrip("/")
    if source_mode != "url" and not entry_path.exists():
        fallback_html = """<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width,initial-scale=1">
  <title>MyAPK Studio App</title>
  <style>
    body{margin:0;min-height:100vh;display:grid;place-items:center;font-family:system-ui,sans-serif;background:#0f172a;color:#f8fafc;padding:24px;text-align:center}
    .card{max-width:420px;background:#1e293b;border-radius:16px;padding:24px;border:1px solid #334155}
  </style>
</head>
<body>
  <div class="card">
    <h1>No index.html found</h1>
    <p>Upload an HTML file or ZIP package in MyAPK Studio and rebuild.</p>
  </div>
</body>
</html>
"""
        entry_path.parent.mkdir(parents=True, exist_ok=True)
        entry_path.write_text(fallback_html, encoding="utf-8")


def main() -> int:
    config_path = REPO_ROOT / "app-config.json"
    if not config_path.exists():
        print(f"ERROR: Missing {config_path}", file=sys.stderr)
        return 1

    raw_cfg = json.loads(config_path.read_text(encoding="utf-8"))

    app_name = str(raw_cfg.get("appName", "My Utility App")).strip() or "My Utility App"
    package_id = sanitize_package_id(raw_cfg.get("packageId", "com.studio.myapp"))
    version_name = sanitize_version_name(raw_cfg.get("versionName", "1.0.0"))
    version_code = sanitize_version_code(raw_cfg.get("versionCode", 1))

    source = raw_cfg.get("source") or {}
    source_mode = str(source.get("mode", "html")).strip().lower()
    if source_mode not in {"html", "zip", "url"}:
        source_mode = "html"
    entry_file = str(source.get("entryFile", "index.html")).strip() or "index.html"
    assets_dir_name = str(source.get("assetsDir", "assets")).strip() or "assets"

    icon_cfg = raw_cfg.get("icon") or {}
    icon_shape = str(icon_cfg.get("shape", "squircle")).strip().lower()
    if icon_shape not in {"circle", "squircle", "rounded"}:
        icon_shape = "squircle"
    icon_bg_hex = sanitize_hex_color(icon_cfg.get("bgColor"), DEFAULT_COLORS["icon_bg"])
    icon_padding = int(icon_cfg.get("padding", 10) or 0)

    theme_cfg = raw_cfg.get("theme") or {}
    primary_hex = sanitize_hex_color(theme_cfg.get("primaryColor"), DEFAULT_COLORS["primary"])
    status_bar_hex = sanitize_hex_color(theme_cfg.get("statusBarColor"), DEFAULT_COLORS["status_bar"])
    nav_bar_hex = sanitize_hex_color(theme_cfg.get("navigationBarColor"), DEFAULT_COLORS["nav_bar"])
    status_icons_mode = str(theme_cfg.get("statusBarIcons", "light")).strip().lower()
    light_status_icons = status_icons_mode == "dark"

    splash_cfg = raw_cfg.get("splash") or {}
    splash_bg_hex = sanitize_hex_color(splash_cfg.get("bgColor"), DEFAULT_COLORS["splash_bg"])
    default_splash_text = "#0F172A" if is_color_light(splash_bg_hex) else "#F8FAFC"
    splash_text_hex = sanitize_hex_color(splash_cfg.get("textColor"), default_splash_text)
    use_custom_splash_logo = bool(splash_cfg.get("useCustomLogo", False))

    display_cfg = raw_cfg.get("display") or {}
    orientation = str(display_cfg.get("orientation", "portrait")).strip().lower()
    perms_cfg = raw_cfg.get("permissions") or {}

    # Normalize config written inside APK assets
    normalized = dict(raw_cfg)
    normalized["appName"] = app_name
    normalized["packageId"] = package_id
    normalized["versionName"] = version_name
    normalized["versionCode"] = version_code
    normalized.setdefault("theme", {})
    normalized["theme"]["primaryColor"] = primary_hex
    normalized["theme"]["statusBarColor"] = status_bar_hex
    normalized["theme"]["navigationBarColor"] = nav_bar_hex
    normalized["theme"]["statusBarIcons"] = "dark" if light_status_icons else "light"
    normalized.setdefault("splash", {})
    normalized["splash"]["bgColor"] = splash_bg_hex
    normalized["splash"]["textColor"] = splash_text_hex
    normalized.setdefault("source", {})
    normalized["source"]["mode"] = source_mode
    normalized["source"]["entryFile"] = entry_file
    normalized["source"]["assetsDir"] = assets_dir_name
    if source_mode == "url":
        normalized.setdefault("permissions", {})
        normalized["permissions"]["offlineOnly"] = False

    ASSETS_DIR.mkdir(parents=True, exist_ok=True)
    (ASSETS_DIR / "app-config.json").write_text(
        json.dumps(normalized, indent=2), encoding="utf-8"
    )

    update_build_gradle(package_id, version_code, version_name)
    update_values(
        app_name=app_name,
        primary_hex=primary_hex,
        status_bar_hex=status_bar_hex,
        nav_bar_hex=nav_bar_hex,
        splash_bg_hex=splash_bg_hex,
        splash_text_hex=splash_text_hex,
        icon_bg_hex=icon_bg_hex,
        light_status_icons=light_status_icons,
    )
    update_manifest(orientation, normalized.get("permissions") or perms_cfg, source_mode)
    sync_web_assets(assets_dir_name, entry_file, source_mode)

    icon_path = REPO_ROOT / "icon.png"
    if not icon_path.exists():
        generate_fallback_icon(icon_path, icon_bg_hex, primary_hex)

    splash_path = REPO_ROOT / "splash.png"
    generate_icons(
        icon_path=icon_path,
        bg_hex=icon_bg_hex,
        shape=icon_shape,
        padding_pct=icon_padding,
        splash_src=splash_path if (use_custom_splash_logo and splash_path.exists()) else None,
    )

    # Emit build metadata for GitHub Actions
    safe_slug = sanitize_filename_slug(app_name)
    apk_filename = f"{safe_slug}-v{version_name}.apk"
    github_output = os.environ.get("GITHUB_OUTPUT")
    if github_output:
        with open(github_output, "a", encoding="utf-8") as fh:
            fh.write(f"app_name={app_name}\n")
            fh.write(f"package_id={package_id}\n")
            fh.write(f"version_name={version_name}\n")
            fh.write(f"version_code={version_code}\n")
            fh.write(f"apk_filename={apk_filename}\n")

    print(f"Configured: {app_name} ({package_id}) v{version_name} ({version_code})")
    print(f"Mode: {source_mode} | OfflineOnly: {normalized.get('permissions', {}).get('offlineOnly', True)}")
    print(f"APK Filename: {apk_filename}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
