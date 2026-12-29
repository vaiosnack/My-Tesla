#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
앱 런처 아이콘 생성 스크립트.

원본 이미지(정면에서 본 진주광택 화이트 테슬라 모델 Y 스타일 이모지)를 받아
Android 리소스로 필요한 다음 아이콘들을 만든다.

  app/src/main/res/
    mipmap-mdpi/ic_launcher.png            48x48   (둥근 사각형, 레거시)
    mipmap-hdpi/ic_launcher.png            72x72
    mipmap-xhdpi/ic_launcher.png           96x96
    mipmap-xxhdpi/ic_launcher.png          144x144
    mipmap-xxxhdpi/ic_launcher.png         192x192
    mipmap-*/ic_launcher_round.png         원형 마스크(레거시)
    mipmap-*/ic_launcher_foreground.png    적응형 아이콘 전경(108dp 캔버스, 자동차가 66dp 안전 영역 안)
    mipmap-anydpi-v26/ic_launcher.xml      적응형 아이콘(배경 #4B93F8 + 전경 비트맵)
    mipmap-anydpi-v26/ic_launcher_round.xml

사용 예:
    python3 scripts/make_icons.py /workspace/downloads/tesla-cam-icon.png
    python3 scripts/make_icons.py input.png --preview build/icon_preview.png

Pillow(PIL)만 사용한다. (`pip install pillow`)
"""

from __future__ import annotations

import argparse
import math
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter

ROOT = Path(__file__).resolve().parent.parent
RES_DIR = ROOT / "app" / "src" / "main" / "res"

# 적응형 아이콘 배경색(이미지 가장자리 파란색과 어울리는 색).
ADAPTIVE_BACKGROUND = (0x4B, 0x93, 0xF8)  # #4B93F8

# 적응형 아이콘 규격: 108dp 캔버스, 가운데 66dp 안전 영역(지름) 안에 주요 내용 배치.
ADAPTIVE_CANVAS_DP = 108
ADAPTIVE_SAFE_DIAMETER_DP = 66

DENSITIES = {
    "mdpi": 1.0,
    "hdpi": 1.5,
    "xhdpi": 2.0,
    "xxhdpi": 3.0,
    "xxxhdpi": 4.0,
}


def is_background_pixel(rgb: tuple[int, int, int]) -> bool:
    """파란 배경(하늘색~파랑 그라데이션)인지 대략 판별한다."""
    r, g, b = rgb
    return b >= 175 and b - r >= 70 and b - g >= 35


def find_subject_bounds(image: Image.Image) -> tuple[int, int, int, int]:
    """배경이 아닌 자동차(그림자 포함) 영역의 경계 상자를 찾는다."""
    rgb = image.convert("RGB")
    w, h = rgb.size
    px = rgb.load()
    min_x, min_y, max_x, max_y = w, h, -1, -1
    # 속도를 위해 2픽셀 간격으로 훑는다.
    for y in range(0, h, 2):
        for x in range(0, w, 2):
            if not is_background_pixel(px[x, y]):
                if x < min_x:
                    min_x = x
                if x > max_x:
                    max_x = x
                if y < min_y:
                    min_y = y
                if y > max_y:
                    max_y = y
    if max_x < 0:
        return (0, 0, w, h)
    return (min_x, min_y, max_x + 1, max_y + 1)


def build_gradient_background(image: Image.Image) -> Image.Image:
    """원본 이미지의 좌우 가장자리 색으로 세로 그라데이션 배경을 만든다.

    원본을 조금 축소해 가운데에 놓아도 이음새가 보이지 않도록,
    가장자리 픽셀 색을 그대로 늘여 전체 크기 배경을 만든다.
    """
    rgb = image.convert("RGB")
    w, h = rgb.size
    px = rgb.load()
    bg = Image.new("RGB", (w, h))
    bg_px = bg.load()
    edge = max(1, w // 128)
    for y in range(h):
        r = g = b = 0
        count = 0
        for x in list(range(0, edge)) + list(range(w - edge, w)):
            pr, pg, pb = px[x, y]
            r += pr
            g += pg
            b += pb
            count += 1
        color = (r // count, g // count, b // count)
        for x in range(w):
            bg_px[x, y] = color
    return bg


def compose_centered(
    source: Image.Image,
    scale: float,
    canvas_size: int,
    subject_center: tuple[float, float],
    feathered_edge: bool = True,
) -> Image.Image:
    """확장된 그라데이션 배경 위에 원본을 scale 비율로 가운데 정렬해 합성한다."""
    bg = build_gradient_background(source).resize(
        (canvas_size, canvas_size), Image.LANCZOS
    ).convert("RGBA")

    scaled_w = max(1, int(round(source.width * scale)))
    scaled_h = max(1, int(round(source.height * scale)))
    scaled = source.convert("RGBA").resize((scaled_w, scaled_h), Image.LANCZOS)

    if feathered_edge:
        # 가장자리 6% 정도를 부드럽게 투명하게 만들어 확장 배경과 자연스럽게 연결한다.
        feather = max(8, int(min(scaled_w, scaled_h) * 0.06))
        mask = Image.new("L", (scaled_w, scaled_h), 255)
        draw = ImageDraw.Draw(mask)
        for inset in range(feather):
            alpha = int(255 * (inset + 1) / (feather + 1))
            draw.rectangle(
                [inset, inset, scaled_w - 1 - inset, scaled_h - 1 - inset],
                outline=alpha,
            )
        mask = mask.filter(ImageFilter.GaussianBlur(radius=feather / 3))
        scaled.putalpha(mask)

    cx = subject_center[0] * scale
    cy = subject_center[1] * scale
    offset_x = int(round(canvas_size / 2 - cx))
    offset_y = int(round(canvas_size / 2 - cy))
    bg.alpha_composite(scaled, (offset_x, offset_y))
    return bg


def subject_radius(source: Image.Image, bounds: tuple[int, int, int, int]) -> float:
    """자동차 영역을 감쌀 수 있는 최소 원의 반지름(픽셀)을 구한다."""
    min_x, min_y, max_x, max_y = bounds
    cx = (min_x + max_x) / 2.0
    cy = (min_y + max_y) / 2.0
    # 경계 상자 네 꼭짓점 중 가장 먼 거리.
    corners = [
        (min_x, min_y),
        (min_x, max_y),
        (max_x, min_y),
        (max_x, max_y),
    ]
    return max(math.hypot(x - cx, y - cy) for x, y in corners)


def make_adaptive_foreground(source: Image.Image, bounds: tuple[int, int, int, int]) -> Image.Image:
    """108dp 캔버스에 자동차가 66dp 안전 영역 안에 들어오도록 배치한 전경 이미지를 만든다."""
    min_x, min_y, max_x, max_y = bounds
    center = ((min_x + max_x) / 2.0, (min_y + max_y) / 2.0)
    radius_src = subject_radius(source, bounds)

    canvas_px = 1024
    # 안전 영역 지름 66dp → 캔버스 1024px 기준 반지름.
    safe_radius_px = canvas_px * (ADAPTIVE_SAFE_DIAMETER_DP / 2.0) / ADAPTIVE_CANVAS_DP
    # 안전 영역 안에 4% 여유를 둔다.
    target_radius = safe_radius_px * 0.96
    scale = target_radius / radius_src
    return compose_centered(source, scale, canvas_px, center, feathered_edge=True)


def make_legacy_base(source: Image.Image, bounds: tuple[int, int, int, int], scale: float) -> Image.Image:
    """레거시 PNG 아이콘용 원본 캔버스(1024px)를 만든다."""
    min_x, min_y, max_x, max_y = bounds
    center = ((min_x + max_x) / 2.0, (min_y + max_y) / 2.0)
    return compose_centered(source, scale, 1024, center, feathered_edge=True)


def rounded_square_mask(size: int, radius_ratio: float = 0.22) -> Image.Image:
    mask = Image.new("L", (size, size), 0)
    draw = ImageDraw.Draw(mask)
    radius = int(round(size * radius_ratio))
    draw.rounded_rectangle([0, 0, size - 1, size - 1], radius=radius, fill=255)
    return mask


def circle_mask(size: int) -> Image.Image:
    mask = Image.new("L", (size, size), 0)
    draw = ImageDraw.Draw(mask)
    draw.ellipse([0, 0, size - 1, size - 1], fill=255)
    return mask


def save_png(image: Image.Image, path: Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path, format="PNG", optimize=True)


def main() -> int:
    parser = argparse.ArgumentParser(description="마이테슬라 앱 런처 아이콘 생성")
    parser.add_argument("source", type=Path, help="원본 아이콘 이미지 경로 (정사각형 권장)")
    parser.add_argument(
        "--preview",
        type=Path,
        default=None,
        help="미리보기 이미지(적응형 원형 마스크 + 레거시 아이콘)를 저장할 경로",
    )
    args = parser.parse_args()

    source = Image.open(args.source).convert("RGB")
    if source.width != source.height:
        side = min(source.width, source.height)
        left = (source.width - side) // 2
        top = (source.height - side) // 2
        source = source.crop((left, top, left + side, top + side))
    if source.width != 1024:
        source = source.resize((1024, 1024), Image.LANCZOS)

    bounds = find_subject_bounds(source)
    min_x, min_y, max_x, max_y = bounds
    print(
        f"자동차 영역: x {min_x}~{max_x}, y {min_y}~{max_y} "
        f"(너비 {max_x - min_x}px, 높이 {max_y - min_y}px)"
    )

    adaptive_master = make_adaptive_foreground(source, bounds)
    legacy_square_master = make_legacy_base(source, bounds, 0.94).convert("RGB")
    legacy_round_master = make_legacy_base(source, bounds, 0.86).convert("RGB")

    square_mask = rounded_square_mask(1024, 0.22)
    round_mask = circle_mask(1024)

    for name, factor in DENSITIES.items():
        folder = RES_DIR / f"mipmap-{name}"

        # 적응형 전경: 108dp × density.
        fg_px = int(round(ADAPTIVE_CANVAS_DP * factor))
        fg = adaptive_master.resize((fg_px, fg_px), Image.LANCZOS)
        save_png(fg, folder / "ic_launcher_foreground.png")

        # 레거시 둥근 사각형 아이콘.
        legacy_px = int(round(48 * factor))
        legacy = legacy_square_master.resize((legacy_px, legacy_px), Image.LANCZOS).convert("RGBA")
        legacy.putalpha(square_mask.resize((legacy_px, legacy_px), Image.LANCZOS))
        save_png(legacy, folder / "ic_launcher.png")

        # 레거시 원형 아이콘.
        round_icon = legacy_round_master.resize((legacy_px, legacy_px), Image.LANCZOS).convert("RGBA")
        round_icon.putalpha(round_mask.resize((legacy_px, legacy_px), Image.LANCZOS))
        save_png(round_icon, folder / "ic_launcher_round.png")

    # 적응형 아이콘 XML (API 26+).
    adaptive_xml = (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
        '    <background android:drawable="@color/ic_launcher_background" />\n'
        '    <foreground android:drawable="@mipmap/ic_launcher_foreground" />\n'
        '</adaptive-icon>\n'
    )
    for filename in ("ic_launcher.xml", "ic_launcher_round.xml"):
        target = RES_DIR / "mipmap-anydpi-v26" / filename
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(adaptive_xml, encoding="utf-8")

    # 예전 벡터 기반 적응형 아이콘 파일은 더 이상 사용하지 않으므로 정리한다.
    legacy_anydpi = RES_DIR / "mipmap-anydpi" / "ic_launcher.xml"
    if legacy_anydpi.exists():
        legacy_anydpi.unlink()
        try:
            legacy_anydpi.parent.rmdir()
        except OSError:
            pass
    old_vector = RES_DIR / "drawable" / "ic_launcher_foreground.xml"
    if old_vector.exists():
        old_vector.unlink()

    print("아이콘 생성 완료:")
    print(f"  - 적응형 전경: mipmap-{{mdpi..xxxhdpi}}/ic_launcher_foreground.png (108dp, 안전 영역 66dp)")
    print(f"  - 적응형 XML : mipmap-anydpi-v26/ic_launcher.xml, ic_launcher_round.xml")
    print(f"  - 레거시 PNG : mipmap-{{mdpi..xxxhdpi}}/ic_launcher.png, ic_launcher_round.png")

    if args.preview is not None:
        # 미리보기: 적응형(원형/둥근사각 마스크) + 레거시 두 종류를 한 장에 배치.
        tile = 256
        preview = Image.new("RGB", (tile * 4 + 40, tile + 20), (245, 245, 245))
        # 적응형 아이콘은 108dp 캔버스 가운데 72dp 영역만 마스크에 보인다.
        visible = int(1024 * 72 / 108)
        visible_crop = adaptive_master.crop(
            ((1024 - visible) // 2, (1024 - visible) // 2, (1024 + visible) // 2, (1024 + visible) // 2)
        ).resize((tile, tile), Image.LANCZOS).convert("RGBA")
        # 원형 마스크
        circle_view = visible_crop.copy()
        circle_view.putalpha(circle_mask(tile))
        preview.paste(circle_view, (0, 20), circle_view)
        # 둥근 사각 마스크
        sq_view = visible_crop.copy()
        sq_view.putalpha(rounded_square_mask(tile, 0.22))
        preview.paste(sq_view, (tile + 10, 20), sq_view)
        # 레거시 아이콘
        legacy_tile = legacy_square_master.resize((tile, tile), Image.LANCZOS).convert("RGBA")
        legacy_tile.putalpha(square_mask.resize((tile, tile), Image.LANCZOS))
        preview.paste(legacy_tile, (tile * 2 + 20, 20), legacy_tile)
        round_tile = legacy_round_master.resize((tile, tile), Image.LANCZOS).convert("RGBA")
        round_tile.putalpha(round_mask.resize((tile, tile), Image.LANCZOS))
        preview.paste(round_tile, (tile * 3 + 30, 20), round_tile)
        args.preview.parent.mkdir(parents=True, exist_ok=True)
        preview.save(args.preview)
        print(f"  - 미리보기: {args.preview}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
