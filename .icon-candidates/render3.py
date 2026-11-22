from PIL import Image, ImageDraw, ImageFont
import os

S = 1024
OUT = "/workspace/.icon-candidates/pil"
os.makedirs(OUT, exist_ok=True)

CANDIDATES = [
    "/usr/share/fonts/opentype/noto/NotoSerifCJK-Bold.ttc",
    "/usr/share/fonts/opentype/noto/NotoSerifCJK-SemiBold.ttc",
    "/usr/share/fonts/opentype/noto/NotoSerifCJK-Medium.ttc",
    "/usr/share/fonts/opentype/noto-cjk-otf/NotoSerifCJKsc-Regular.otf",
]
SERIF = next(p for p in CANDIDATES if os.path.exists(p))

RED = (176, 58, 46)
IVORY = (246, 241, 231)
PAPER = (233, 224, 210)
INK = (23, 22, 26)


def canvas(bg):
    img = Image.new("RGB", (S, S), bg)
    return img, ImageDraw.Draw(img)


def fit_char(d, ch, cx, cy, target_h, fill):
    lo, hi = 10, 1000
    for _ in range(22):
        mid = (lo + hi) // 2
        f = ImageFont.truetype(SERIF, mid)
        b = d.textbbox((0, 0), ch, font=f)
        if (b[3] - b[1]) < target_h:
            lo = mid
        else:
            hi = mid
    f = ImageFont.truetype(SERIF, lo)
    b = d.textbbox((0, 0), ch, font=f)
    w, h = b[2] - b[0], b[3] - b[1]
    d.text((cx - w / 2 - b[0], cy - h / 2 - b[1]), ch, font=f, fill=fill)


def piece(d, cx, cy, r, body, line, ring_ratio=0.83, ring_w=13):
    d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=body)
    ri = int(r * ring_ratio)
    d.ellipse([cx - ri, cy - ri, cx + ri, cy + ri], outline=line, width=ring_w)


def save(img, name):
    img.save(f"{OUT}/{name}.png")
    print("saved", name)


# A 红底白子
img, d = canvas(RED)
piece(d, 512, 512, 342, IVORY, RED, 0.84, 13)
fit_char(d, "兵", 512, 512, 342, RED)
save(img, "A_piece")

# B 纸白底：红书摊开 + 墨子压角
img, d = canvas(IVORY)
d.rounded_rectangle([140, 286, 636, 834], radius=14, fill=RED)
d.line([388, 310, 388, 810], fill=IVORY, width=11)
for y in (382, 428, 474):
    d.line([178, y, 356, y], fill=IVORY, width=9)
    d.line([420, y, 598, y], fill=IVORY, width=9)
piece(d, 706, 700, 228, INK, IVORY, 0.83, 9)
fit_char(d, "兵", 706, 700, 226, IVORY)
save(img, "B_book")

# C 墨底：一摞棋书 + 红子悬于其上
img, d = canvas(INK)
d.rounded_rectangle([142, 798, 882, 906], radius=16, fill=IVORY)
d.rounded_rectangle([206, 700, 818, 802], radius=16, fill=IVORY)
d.line([236, 751, 788, 751], fill=PAPER, width=8)
piece(d, 512, 466, 212, RED, IVORY, 0.82, 10)
fit_char(d, "兵", 512, 466, 210, IVORY)
save(img, "C_book_stack")

# D 墨底：粗台阶 + 红子
img, d = canvas(INK)
d.rounded_rectangle([96, 878, 928, 978], radius=14, fill=IVORY)
d.rounded_rectangle([212, 772, 812, 866], radius=14, fill=IVORY)
d.rounded_rectangle([330, 666, 694, 760], radius=14, fill=IVORY)
piece(d, 512, 420, 244, RED, IVORY, 0.82, 11)
fit_char(d, "兵", 512, 420, 242, IVORY)
save(img, "D_steps")

# 预览拼图（含圆角遮罩效果）
names = ["A_piece", "B_book", "C_book_stack", "D_steps"]
tile = S // 2
sheet = Image.new("RGB", (S, S), (255, 255, 255))
mask = Image.new("L", (tile, tile), 0)
ImageDraw.Draw(mask).rounded_rectangle([0, 0, tile - 1, tile - 1], radius=110, fill=255)
for i, n in enumerate(names):
    im = Image.open(f"{OUT}/{n}.png").resize((tile, tile), Image.LANCZOS)
    sheet.paste(im, ((i % 2) * tile, (i // 2) * tile), mask)
sheet.save("/workspace/icon-options.png")
print("ok")
