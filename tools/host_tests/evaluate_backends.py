"""Optional host diagnostics for ASTRA backends.

Requires numpy, rawpy and opencv-python-headless. No Android dependencies.
Generate synthetic inputs with gen_dng.py DIR 8 be before using --synthetic-dir.
Raw files and generated images should stay outside version control.
"""
import argparse
import json
from pathlib import Path
import struct
import time

import cv2
import numpy as np
import rawpy


def read_cfa(path):
    """Read the uncompressed, single-IFD Android DNG layout used in this test."""
    data = path.read_bytes()
    endian = "<" if data[:2] == b"II" else ">"
    u16 = lambda n: struct.unpack_from(endian + "H", data, n)[0]
    u32 = lambda n: struct.unpack_from(endian + "I", data, n)[0]
    off = u32(4)
    tags = {}
    for i in range(u16(off)):
        p = off + 2 + i * 12
        tags[u16(p)] = (u16(p + 2), u32(p + 4), u32(p + 8))
    def values(tag):
        typ, count, value = tags[tag]
        if count == 1:
            return [value & 65535 if typ == 3 else value]
        if typ != 4:
            raise ValueError("Expected LONG strip arrays")
        return [u32(value + 4 * i) for i in range(count)]
    if values(258) != [16] or values(259) != [1] or values(262) != [32803]:
        raise ValueError("Expected uncompressed 16-bit CFA")
    w, h = values(256)[0], values(257)[0]
    offsets, counts = values(273), values(279)
    if len(offsets) != len(counts):
        raise ValueError("Strip count mismatch")
    return np.frombuffer(b"".join(data[o:o+c] for o, c in zip(offsets, counts)),
                         dtype=endian + "u2").reshape(h, w)


def raw_comparison(folder):
    results = []
    for path in sorted(folder.glob("*.dng")):
        direct = read_cfa(path)
        start = time.perf_counter()
        with rawpy.imread(str(path)) as raw:
            visible = raw.raw_image_visible.copy()
            ms = (time.perf_counter() - start) * 1000
            desc = raw.color_desc.decode("ascii")
            cfa = [[desc[int(v)] for v in row] for row in raw.raw_pattern]
            same = visible.shape == direct.shape and np.array_equal(visible, direct)
            results.append(dict(file=path.name, shape=list(visible.shape),
                                exact_sample_match=bool(same), cfa=cfa,
                                black=raw.black_level_per_channel, white=raw.white_level,
                                decode_copy_ms=round(ms, 1)))
    return results


def synthetic_registration(folder):
    truth = np.load(folder / "truth.npy")
    files = sorted(folder.glob("L_*.dng"))
    if len(files) != len(truth):
        raise ValueError("Synthetic frame count mismatch")
    images = []
    for path in files:
        raw = np.frombuffer(path.read_bytes()[-1200*900*2:], dtype=">u2").reshape(900, 1200)
        # Green sites of the generator's GBRG pattern.
        images.append((raw[0::2, 0::2].astype(np.float32) + raw[1::2, 1::2]) * 0.5)
    lo = float(np.median(images[0]))
    hi = float(np.percentile(images[0], 99.95))
    images = [np.clip((a - lo) * 255 / max(hi - lo, 1), 0, 255).astype(np.uint8) for a in images]
    sift = cv2.SIFT_create(nfeatures=500, contrastThreshold=0.015, edgeThreshold=15)
    features = [sift.detectAndCompute(a, None) for a in images]
    matcher = cv2.BFMatcher(cv2.NORM_L2)
    def transform(i):
        c, s, dx, dy, cx, cy = truth[i]
        m = np.array([[c, -s, cx+dx-c*cx+s*cy],
                      [s, c, cy+dy-s*cx-c*cy], [0, 0, 1]])
        scale = np.array([[2, 0, .5], [0, 2, .5], [0, 0, 1]])
        return np.linalg.inv(scale) @ m @ scale
    ref_k, ref_d = features[0]
    def blobs(image):
        smooth = cv2.GaussianBlur(image, (5, 5), 0.8)
        bg = float(np.median(smooth))
        noise = max(1.0, 1.4826 * float(np.median(np.abs(smooth - bg))))
        binary = (smooth > bg + 5 * noise).astype(np.uint8)
        count, labels, stats, _ = cv2.connectedComponentsWithStats(binary, 8)
        candidates = []
        for label in range(1, count):
            x, y, w, h, area = stats[label]
            if not 2 <= area <= 100:
                continue
            weights = np.maximum(smooth[y:y+h, x:x+w].astype(np.float32) - bg, 0)
            weights *= labels[y:y+h, x:x+w] == label
            m = cv2.moments(weights)
            if m["m00"] > 0:
                candidates.append((m["m00"], x + m["m10"]/m["m00"], y + m["m01"]/m["m00"]))
        return np.float32([v[1:] for v in sorted(candidates, reverse=True)[:150]])

    centers = [blobs(a) for a in images]
    blob_results = []
    points = np.array([[50, 50, 1], [550, 50, 1], [50, 400, 1], [550, 400, 1]]).T
    results = []
    for i in range(1, len(files)):
        ref = centers[0]
        cur = centers[i]
        if len(ref) < 8 or len(cur) < 8:
            blob_results.append(dict(frame=i, estimate_returned=False))
        else:
            delta = ref[None, :, :] - cur[:, None, :]
            bins = np.floor(delta.reshape(-1, 2) / 3).astype(np.int32)
            unique, counts = np.unique(bins, axis=0, return_counts=True)
            peak = unique[np.argmax(counts)]
            nearby = np.all(np.abs(bins - peak) <= 1, axis=1)
            shift = np.median(delta.reshape(-1, 2)[nearby], axis=0)
            dist = np.linalg.norm(cur[:, None, :] + shift - ref[None, :, :], axis=2)
            ri = dist.argmin(axis=1)
            ci = dist.argmin(axis=0)
            good = [j for j in range(len(cur)) if ci[ri[j]] == j and dist[j, ri[j]] < 2.5]
            mat, mask = (None, None)
            if len(good) >= 3:
                mat, mask = cv2.estimateAffinePartial2D(cur[good], ref[ri[good]], method=cv2.RANSAC, ransacReprojThreshold=1.5)
            entry = dict(frame=i, estimate_returned=mat is not None, matches=len(good))
            if mat is not None:
                expected = transform(0) @ np.linalg.inv(transform(i))
                error = np.linalg.norm(mat @ points - (expected @ points)[:2], axis=0)
                entry.update(inliers=int(mask.sum()), mean_corner_error_superpixel=round(float(error.mean()), 4))
            blob_results.append(entry)
        k, d = features[i]
        if d is None or ref_d is None:
            results.append(dict(frame=i, estimate_returned=False))
            continue
        pairs = matcher.knnMatch(d, ref_d, k=2)
        good = [p[0] for p in pairs if len(p) == 2 and p[0].distance < .75 * p[1].distance]
        if len(good) < 3:
            results.append(dict(frame=i, estimate_returned=False, matches=len(good)))
            continue
        src = np.float32([k[m.queryIdx].pt for m in good])
        dst = np.float32([ref_k[m.trainIdx].pt for m in good])
        mat, mask = cv2.estimateAffinePartial2D(src, dst, method=cv2.RANSAC, ransacReprojThreshold=1.5)
        if mat is None:
            results.append(dict(frame=i, estimate_returned=False, matches=len(good)))
            continue
        expected = transform(0) @ np.linalg.inv(transform(i))
        error = np.linalg.norm(mat @ points - (expected @ points)[:2], axis=0)
        results.append(dict(frame=i, estimate_returned=True, matches=len(good), inliers=int(mask.sum()),
                            mean_corner_error_superpixel=round(float(error.mean()), 4)))
    return dict(sift=results, blobs=blob_results)


def gpu_probe():
    rng = np.random.default_rng(7)
    a = rng.random((1500, 2000, 3), dtype=np.float32)
    mat = np.float32([[1, 0, 2.3], [0, 1, 1.7]])
    size = (2000, 1500)
    def measure(fn):
        fn()
        times = []
        for _ in range(8):
            t = time.perf_counter()
            fn()
            times.append((time.perf_counter() - t) * 1000)
        return round(float(np.median(times)), 2)
    cpu = measure(lambda: cv2.warpAffine(a, mat, size))
    result = dict(cpu_warp_ms=cpu, opencl_available=bool(cv2.ocl.haveOpenCL()),
                  opencl_enabled=bool(cv2.ocl.useOpenCL()))
    if cv2.ocl.useOpenCL():
        device = cv2.ocl.Device_getDefault()
        result["device"] = device.name()
        resident = cv2.UMat(a)
        cv2.ocl.finish()
        result["umat_resident_ms"] = measure(lambda: warp_finish(resident, mat, size))
        result["umat_transfer_inclusive_ms"] = measure(lambda: cv2.warpAffine(cv2.UMat(a), mat, size).get())
        got = cv2.warpAffine(resident, mat, size).get()
        result["max_abs_difference"] = float(np.max(np.abs(got - cv2.warpAffine(a, mat, size))))
    return result


def warp_finish(a, mat, size):
    out = cv2.warpAffine(a, mat, size)
    cv2.ocl.finish()
    return out


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--raw-dir", type=Path)
    p.add_argument("--synthetic-dir", type=Path)
    p.add_argument("--gpu", action="store_true")
    args = p.parse_args()
    report = dict(opencv=cv2.__version__, rawpy=rawpy.__version__, libraw=rawpy.libraw_version)
    if args.raw_dir:
        report["raw"] = raw_comparison(args.raw_dir)
    if args.synthetic_dir:
        report["synthetic_registration"] = synthetic_registration(args.synthetic_dir)
    if args.gpu:
        report["gpu_probe"] = gpu_probe()
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
