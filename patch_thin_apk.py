"""Chuyen OpenMU-Android (Glace678/OPEN-MU-transform) thanh APK mong:
- Go bo rang buoc bat buoc assets/game-data.zip trong game-app/build.gradle
- Gan BuildConfig.GAME_DATA_VERSION = "tag:<data_tag>"
- Them commons-compress:1.27.1 de giai nen .tar.gz + kiem tra SHA-256
- Chuyen LAUNCHER sang DataBootstrapActivity de tai Data/ + fonts/ ve filesDir/game/
  va ghi marker .openmu-data-version khop voi MobilePreferences.isGameDataReady().

Dung:
  python3 patch_thin_apk.py <src_root> <overlay_dir> <data_tag> <data_url> <sha256_url>
"""
import pathlib
import re
import shutil
import sys
import xml.etree.ElementTree as ET


ANDROID_NS = "http://schemas.android.com/apk/res/android"
ET.register_namespace("android", ANDROID_NS)


def attr(name: str) -> str:
    return f"{{{ANDROID_NS}}}{name}"


def patch_gradle(gradle_path: pathlib.Path, data_tag: str) -> None:
    text = gradle_path.read_text(encoding="utf-8")

    # 1. Replace mandatory game-data.zip existence & SHA-256 block with data_tag version
    pattern = re.compile(
        r"def gameDataArchive\s*=\s*file\('src/main/assets/game-data\.zip'\)"
        r".*?"
        r"def gameDataVersion\s*=\s*[^\n]+",
        re.DOTALL,
    )
    if not pattern.search(text):
        sys.exit(f"Khong tim thay block gameDataArchive/gameDataVersion trong {gradle_path}")
    replacement = (
        f"def gameDataVersion = 'tag:{data_tag}'"
    )
    text = pattern.sub(replacement, text, count=1)

    # 2. Fix buildConfigField GAME_DATA_VERSION (avoid double 'sha256:' prefix)
    old_field = "buildConfigField 'String', 'GAME_DATA_VERSION', '\"sha256:' + gameDataVersion + '\"'"
    new_field = "buildConfigField 'String', 'GAME_DATA_VERSION', '\"' + gameDataVersion + '\"'"
    if old_field in text:
        text = text.replace(old_field, new_field, 1)
    elif new_field not in text:
        sys.exit(f"Khong tim thay buildConfigField GAME_DATA_VERSION trong {gradle_path}")

    # 3. Add commons-compress dependency for .tar.gz extraction
    dep = "    implementation 'org.apache.commons:commons-compress:1.27.1'"
    if "org.apache.commons:commons-compress" not in text:
        m = re.search(r"dependencies\s*\{", text)
        if not m:
            sys.exit(f"Khong tim thay block dependencies {{}} trong {gradle_path}")
        idx = m.end()
        text = text[:idx] + "\n" + dep + text[idx:]

    gradle_path.write_text(text, encoding="utf-8")
    print("build.gradle: da bo rang buoc game-data.zip, dat GAME_DATA_VERSION=tag:" + data_tag + ", them commons-compress:1.27.1")


def patch_manifest(manifest_path: pathlib.Path) -> str:
    tree = ET.parse(manifest_path)
    root = tree.getroot()
    pkg = "net.munique.openmu.game"
    app = root.find("application")
    if app is None:
        sys.exit("AndroidManifest.xml thieu the <application>")

    target_activity_name = None
    target_intent_filter = None
    target_activity_el = None

    for act in app.findall("activity"):
        name = act.attrib.get(attr("name"), "")
        for intent_filter in act.findall("intent-filter"):
            has_main = any(
                a.attrib.get(attr("name")) == "android.intent.action.MAIN"
                for a in intent_filter.findall("action")
            )
            has_launcher = any(
                c.attrib.get(attr("name")) == "android.intent.category.LAUNCHER"
                for c in intent_filter.findall("category")
            )
            if has_main and has_launcher:
                if name.startswith("."):
                    target_activity_name = pkg + name
                elif "." not in name:
                    target_activity_name = pkg + "." + name
                else:
                    target_activity_name = name
                target_intent_filter = intent_filter
                target_activity_el = act
                break
        if target_activity_name:
            break

    if not target_activity_name or target_intent_filter is None or target_activity_el is None:
        sys.exit("Khong tim thay Activity MAIN/LAUNCHER trong AndroidManifest.xml")

    if not target_activity_name.endswith(".DataBootstrapActivity"):
        target_activity_el.remove(target_intent_filter)
        boot_el = ET.SubElement(
            app,
            "activity",
            {
                attr("name"): ".DataBootstrapActivity",
                attr("exported"): "true",
                attr("screenOrientation"): "sensorLandscape",
                attr("configChanges"): "orientation|screenSize|keyboardHidden",
            },
        )
        boot_el.append(target_intent_filter)

    existing_perms = {
        el.attrib.get(attr("name")) for el in root.findall("uses-permission")
    }
    for perm in ("android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE"):
        if perm not in existing_perms:
            el = ET.Element("uses-permission", {attr("name"): perm})
            root.insert(0, el)

    tree.write(manifest_path, encoding="utf-8", xml_declaration=True)
    print(f"AndroidManifest.xml: chuyen LAUNCHER -> DataBootstrapActivity (target: {target_activity_name})")
    return target_activity_name


def main() -> None:
    if len(sys.argv) != 6:
        sys.exit(
            "Dung: patch_thin_apk.py <src_root> <overlay_dir> <data_tag> <data_url> <sha256_url>"
        )

    src_root = pathlib.Path(sys.argv[1])
    overlay_dir = pathlib.Path(sys.argv[2])
    data_tag = sys.argv[3].strip()
    data_url = sys.argv[4].strip()
    sha256_url = sys.argv[5].strip()

    game_app = src_root / "OpenMU-Android/game-app"
    java_dst = game_app / "src/main/java/net/munique/openmu/game"
    assets_dst = game_app / "src/main/assets"
    manifest_path = game_app / "src/main/AndroidManifest.xml"
    gradle_path = game_app / "build.gradle"

    if not manifest_path.exists():
        sys.exit(f"Khong tim thay {manifest_path}")
    if not gradle_path.exists():
        sys.exit(f"Khong tim thay {gradle_path}")

    patch_gradle(gradle_path, data_tag)

    java_dst.mkdir(parents=True, exist_ok=True)
    for fname in ("DataBootstrapActivity.java", "GitHubDataDownloader.java"):
        src_file = overlay_dir / fname
        if not src_file.exists():
            sys.exit(f"Thieu file overlay: {src_file}")
        shutil.copy2(src_file, java_dst / fname)
        print(f"Da chep {fname}")

    target_activity = patch_manifest(manifest_path)

    assets_dst.mkdir(parents=True, exist_ok=True)
    ini_content = (
        "[DATA_SOURCE]\n"
        f"DataTag={data_tag}\n"
        f"DataUrl={data_url}\n"
        f"Sha256Url={sha256_url}\n"
        f"TargetActivity={target_activity}\n"
    )
    (assets_dst / "data_source.ini").write_text(ini_content, encoding="utf-8")
    print("Da ghi assets/data_source.ini")


if __name__ == "__main__":
    main()
