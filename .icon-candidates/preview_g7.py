from PIL import Image, ImageDraw
import os

OUT = "/workspace/.icon-candidates/final-g7"
RES = "/workspace/app/src/main/res/mipmap-xxxhdpi"

master = Image.open(f"{OUT}/master_1024.png").convert("RGB")

# 模拟自适应图标：背景 + 前景，圆形裁切
bg = Image.open(f"{RES}/ic_launcher_background.png").convert("RGBA")
fg = Image.open(f"{RES}/ic_launcher_foreground.png").convert("RGBA")
comp = Image.alpha_composite(bg, fg)
round_mask = Image.new("L", comp.size, 0)
ImageDraw.Draw(round_mask).ellipse([0, 0, comp.size[0] - 1, comp.size[1] - 1], fill=255)
adaptive = comp.resize((600, 600), Image.LANCZOS)
adaptive.putalpha(round_mask.resize((600, 600), Image.LANCZOS))

tile, pad = 320, 22
sheet = Image.new("RGB", (tile * 3 + pad * 4, tile + 140 + pad * 2), (238, 236, 232))
mask = Image.new("L", (tile, tile), 0)
ImageDraw.Draw(mask).rounded_rectangle([0, 0, tile - 1, tile - 1], radius=72, fill=255)

legacy = master.resize((tile, tile), Image.LANCZOS)
sheet.paste(legacy, (pad, pad), mask)

rd = Image.open(f"{RES}/ic_launcher_round.png").convert("RGBA").resize((tile, tile), Image.LANCZOS)
rdm = Image.new("L", (tile, tile), 0)
ImageDraw.Draw(rdm).ellipse([0, 0, tile - 1, tile - 1], fill=255)
sheet.paste(rd, (pad * 2 + tile, pad), rdm)

sheet.paste(adaptive.resize((tile, tile), Image.LANCZOS), (pad * 3 + tile * 2, pad), mask)

for i, im in enumerate([legacy, rd, adaptive.resize((tile, tile), Image.LANCZOS)]):
    small = im.resize((48, 48), Image.LANCZOS)
    sheet.paste(small, (pad + i * (tile + pad) + tile // 2 - 24, pad + tile + 52))

sheet.save("/workspace/icon-final-g7.png")
print("ok")
