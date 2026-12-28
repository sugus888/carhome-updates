"""Makes res/drawable-nodpi/flame.webp: 24 frames of a nitrous flame from an exhaust, blowing to the right, that repeat without a jump.

Hot gas is blown into still air and simulated (stable fluids: advect, swirl, make divergence free). Some runs lie behind
each other, because one flat slice looks like paint and not like fire.   py -3.12 tools/flame.py [folder for previews]
"""
import sys
from multiprocessing import Pool
from pathlib import Path

import cv2
import numpy as np
from PIL import Image

H, W, PAD = 160, 384, 48
FRAMES, COLUMNS, WARM_UP, LAYERS = 24, 4, 60, 4
MID = PAD + H // 2
WIND = 7.5


def run(seed):
    rng = np.random.default_rng(seed)
    h, w = H + 2 * PAD, W + 2 * PAD
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    ky, kx = np.fft.fftfreq(h)[:, None], np.fft.rfftfreq(w)[None]
    k2 = kx**2 + ky**2
    k2[0, 0] = 1
    u = np.zeros((h, w), np.float32)
    v, heat, fuel = u.copy(), u.copy(), u.copy()
    nozzle = np.exp(-(((yy - MID) / 8.5) ** 4)) * (np.abs(xx - PAD) < 7)
    edge = np.clip(np.minimum.reduce([xx, w - 1 - xx, yy, h - 1 - yy]) / 30, 0, 1)
    phase = rng.uniform(0, 6.3, 6)
    out = []
    for step in range((WARM_UP + 2 * FRAMES) * 2):
        t = step / 2
        gust = 1 + 0.22 * np.sin(t * 0.9 + phase[0]) + 0.16 * np.sin(t * 2.3 + phase[1]) + rng.normal(0, 0.1)
        side = 1.3 * np.sin(t * 1.3 + phase[2]) + 1.0 * np.sin(t * 3.1 + phase[3]) + rng.normal(0, 0.6)
        u += nozzle * (12.5 * gust - u)
        v += nozzle * (side - v)
        fuel = np.maximum(fuel, nozzle * np.clip(gust, 0.5, 1.3))
        heat = np.maximum(heat, nozzle * 0.55)
        # Rough air, so that the edge tears instead of rolling up neatly
        rough = cv2.GaussianBlur(rng.normal(0, 1, (h, w)).astype(np.float32), (0, 0), 3.5)
        rough2 = cv2.GaussianBlur(rng.normal(0, 1, (h, w)).astype(np.float32), (0, 0), 3.5)
        u += rough * 7 * (heat > 0.05) * 0.5
        v += rough2 * 7 * (heat > 0.05)
        # Swirls that the coarse grid swallows are given back
        curl = np.gradient(v, axis=1) - np.gradient(u, axis=0)
        gy, gx = np.gradient(np.abs(curl))
        n = np.hypot(gx, gy) + 1e-4
        u += 0.32 * gy / n * curl
        v -= 0.32 * gx / n * curl
        fu, fv = np.fft.rfft2(u), np.fft.rfft2(v)
        div = (kx * fu + ky * fv) / k2
        u = np.fft.irfft2(fu - kx * div, (h, w)).astype(np.float32) * edge
        v = np.fft.irfft2(fv - ky * div, (h, w)).astype(np.float32) * edge
        # The car drives, so the air streams past as well
        mx, my = xx - (u + WIND) * 0.5, yy - v * 0.5
        u, v, heat, fuel = (cv2.remap(a, mx, my, cv2.INTER_LINEAR, borderValue=0) for a in (u, v, heat, fuel))
        # Fuel burns where it meets air, hot gas cools the faster the hotter it is
        mixed = cv2.GaussianBlur(fuel, (0, 0), 1.6)
        burnt = np.minimum(fuel, 0.075 * fuel + 0.05 * np.abs(mixed - fuel))
        fuel -= burnt
        heat = np.clip(heat + burnt * 3.2, 0, 1.6)
        heat -= 0.016 + 0.05 * heat**3
        heat = np.clip(heat, 0, None)
        if t >= WARM_UP:
            out.append((heat * edge)[PAD:-PAD, PAD:-PAD])
    # Two steps in each frame: a camera smears as well
    out = np.array(out)
    return (out[::2] + out[1::2]) / 2


def colour(heat, x):
    """Nitrous burns clear and blue: white-hot in the pipe, then blue, and violet where it thins out."""
    e = heat[..., None] ** np.array([2.3, 1.9, 1.15]) * np.array([1.0, 1.0, 1.75])
    violet = heat[..., None] ** 1.1 * np.array([0.42, 0.24, 0.75]) * np.clip(x[..., None] * 1.5, 0, 1)
    return 1 - np.exp(-(e + violet) * 1.25)


def loop(heat):
    """The second half fades into the first, so the last frame leads to the first."""
    share = (np.arange(FRAMES) / FRAMES)[:, None, None]
    return heat[:FRAMES] * share + heat[FRAMES:] * (1 - share)


def save(name, rgb, alpha, columns):
    n, h, w, _ = rgb.shape
    straight = np.where(alpha > 0.004, rgb / np.maximum(alpha, 0.004), 0).clip(0, 1)
    rgba = (np.concatenate([straight, alpha], -1) * 255).round().astype(np.uint8)
    sheet = rgba.reshape(n // columns, columns, h, w, 4).transpose(0, 2, 1, 3, 4).reshape(n // columns * h, columns * w, 4)
    target = Path(__file__).parents[1] / f"app/src/main/res/drawable-nodpi/{name}.webp"
    Image.fromarray(sheet).save(target, quality=88, method=6)
    print(name, target.stat().st_size // 1024, "KB", sheet.shape)
    if len(sys.argv) > 1:
        a = sheet[: 2 * h, ..., 3:] / 255
        Image.fromarray(np.vstack([sheet[: 2 * h, ..., :3] * a + c * (1 - a) for c in (24, 215)]).astype(np.uint8)).save(f"{sys.argv[1]}/{name}.png")


def smear(frame):
    """The gas leaves faster than a camera can freeze it, so it shows as streaks along its way."""
    trail = np.exp(-np.arange(37) / 13.0).astype(np.float32)
    kernel = np.concatenate([np.zeros(36, np.float32), trail])[None]
    return cv2.GaussianBlur(cv2.filter2D(frame.astype(np.float32), -1, kernel / kernel.sum(), borderType=cv2.BORDER_REPLICATE), (0, 0), 1.3)


def side(layers):
    heat = loop(sum(layers) / LAYERS + np.max(layers, 0) * 0.25)
    heat = np.array([smear(f) for f in heat])
    x = np.linspace(0, 1, W)[None, None]
    y = np.abs(np.arange(H) - H / 2)[None, :, None]
    # It thins out towards the end and never shows the edge of the picture
    heat = heat * np.clip((1 - x) / 0.75, 0, 1) ** 0.8 * np.clip((H / 2 - y) / 24, 0, 1)
    rgb = colour(heat, np.broadcast_to(x, heat.shape))
    core = np.exp(-((x * W / 85) ** 1.5) - (y / (6 + x * 26)) ** 2)[..., None] * np.array([0.85, 0.93, 1.0])
    rgb = 1 - (1 - rgb) * (1 - core * 0.95)
    # Clear at the edge of the pipe too, not cut off
    rgb = rgb * np.clip(x * W / 5, 0, 1)[..., None]
    save("flame", rgb, rgb.max(-1, keepdims=True) * 0.96, COLUMNS)


def main():
    with Pool(LAYERS) as pool:
        side(pool.map(run, range(LAYERS)))


if __name__ == "__main__":
    main()
