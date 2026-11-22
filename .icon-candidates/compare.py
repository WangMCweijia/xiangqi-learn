from PIL import Image, ImageDraw
import os

src = "/workspace/.icon-candidates/gen"
names = ["g1", "g2", "g3", "g4"]
col, pad = 300, 20
sheet = Image.new("RGB", (col * 4 + pad * 5, col + 130 + pad * 2), (238, 236, 232))
mask = Image.new("L", (col, col), 0)
ImageDraw.Draw(mask).rounded_rectangle([0, 0, col - 1, col - 1], radius=66, fill=255)
for i, n in enumerate(names):
    im = Image.open(f"{src}/{n}.jpg").convert("RGB").resize((col, col), Image.LANCZOS)
    x = pad + i * (col + pad)
    sheet.paste(im, (x, pad), mask)
    small = im.resize((48, 48), Image.LANCZOS)
    sheet.paste(small, (x + col // 2 - 24, pad + col + 40))
sheet.save("/workspace/icon-gen-compare.png")
print("ok")
