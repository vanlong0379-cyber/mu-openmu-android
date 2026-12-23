"""Doi cau hinh mac dinh cua app Android sang tieng Viet. Bao loi neu ma nguon da khac."""
import pathlib
import sys

path = pathlib.Path(sys.argv[1]) / "OpenMU-Android/game-app/src/main/java/net/munique/openmu/game/MobilePreferences.java"
data = path.read_bytes()
for old, new in ((b"Language=Chs", b"Language=Eng"), (b"Locale=zh-CN", b"Locale=vi")):
    if data.count(old) != 1:
        sys.exit(f"Khong va duoc {old!r} trong {path.name}")
    data = data.replace(old, new)
path.write_bytes(data)
print("Da dat mac dinh: Locale=vi, Language=Eng")
