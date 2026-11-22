from PIL import Image, ImageDraw, ImageFilter
import numpy as np
import os, shutil

SRC = "/workspace/.icon-candidates/gen/g7.jpg"
RES = "/workspace/app/src/main/res"
OUT = "/workspace/.icon-candidates/final-g7"
BAK = "/workspace/.icon-candidates/backup-res"
os.makedirs(OUT, exist_ok=True)
os.makedirs(BAK, exist_ok=True)

# 1. 去水印：只铺右下角，不碰右上方的带子
im = Image.open(SRC).convert("RGB")
w, h = im.size
d = ImageDraw.Draw(im)
for y in range(1560, h):
    c = im.getpixel((1455, y))
    d.line([(1462, y), (w - 1, y)], fill=c)
im = im.filter(ImageFilter.GaussianBlur(0.4))
master = im.resize((1024, 1024), Image.LANCZOS)
master.save(f"{OUT}/master_1024.png")

# 2. 自适应背景纯色（左上角墨色）
bg_color = im.getpixel((40, 40))
print("bg", bg_color)

# 3. 自适应前景：墨底抠透明
arr = np.array(im).astype(np.float32)
lum = arr.max(axis=2)
alpha = np.clip((lum - 58) / 32.0, 0, 1) * 255
alpha = np.array(Image.fromarray(alpha.astype(np.uint8)).filter(ImageFilter.MedianFilter(3))).astype(np.float32)
fg = Image.fromarray(np.dstack([arr, alpha]).astype(np.uint8), "RGBA")

SIZES = {"mdpi": (48, 108), "hdpi": (72, 162), "xhdpi": (96, 216),
         "xxhdpi": (144, 324), "xxxhdpi": (192, 432)}
LD = {"ldpi": 36}

for name, (legacy, adaptive) in SIZES.items():
    d = f"{RES}/mipmap-{name}"
    os.makedirs(f"{BAK}/mipmap-{name}", exist_ok=True)
    for f in ("ic_launcher.png", "ic_launcher_round.png",
              "ic_launcher_foreground.png", "ic_launcher_background.png"):
        if os.path.exists(f"{d}/{f}"):
            shutil.copy2(f"{d}/{f}", f"{BAK}/mipmap-{name}/{f}")

    sq = master.resize((legacy, legacy), Image.LANCZOS)
    sq.save(f"{d}/ic_launcher.png")

    mask = Image.new("L", (legacy * 4, legacy * 4), 0)
    ImageDraw.Draw(mask).ellipse([0, 0, legacy * 4 - 1, legacy * 4 - 1], fill=255)
    mask = mask.resize((legacy, legacy), Image.LANCZOS)
    rd = Image.new("RGBA", (legacy, legacy), (0, 0, 0, 0))
    rd.paste(sq.convert("RGBA"), (0, 0), mask)
    rd.save(f"{d}/ic_launcher_round.png")

    inner = int(adaptive * 0.86)
    off = (adaptive - inner) // 2
    fg_layer = Image.new("RGBA", (adaptive, adaptive), (0, 0, 0, 0))
    scaled = fg.resize((inner, inner), Image.LANCZOS)
    fg_layer.paste(scaled, (off, off), scaled)
    fg_layer.save(f"{d}/ic_launcher_foreground.png")

    Image.new("RGB", (adaptive, adaptive), bg_color).save(f"{d}/ic_launcher_background.png")

for name, legacy in LD.items():
    d = f"{RES}/mipmap-{name}"
    sq = master.resize((legacy, legacy), Image.LANCZOS)
    sq.save(f"{d}/ic_launcher.png")
    mask = Image.new("L", (legacy * 4, legacy * 4), 0)
    ImageDraw.Draw(mask).ellipse([0, 0, legacy * 4 - 1, legacy * 4 - 1], fill=255)
    mask = mask.resize((legacy, legacy), Image.LANCZOS)
    rd = Image.new("RGBA", (legacy, legacy), (0, 0, 0, 0))
    rd.paste(sq.convert("RGBA"), (0, 0), mask)
    rd.save(f"{d}/ic_launcher_round.png")

master.save(f"{OUT}/preview_1024.png")
print("done")
