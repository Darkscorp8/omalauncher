// Ports of FrostCache (widgets/render/Frost.kt) and ui/IconMask.kt, which stay for where the library isn't there; the
// two give the same pixels, which PixelsNativeTest holds them to.
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>

#define FN(name) Java_dev_omalauncher_graphics_PixelsNative_##name

static int clamp(int i, int len) { return i < 0 ? 0 : i >= len ? len - 1 : i; }

enum { MAX_PACKED_RADIUS = (UINT16_MAX / 255 - 1) / 2 };

static inline uint64_t widen(uint32_t p) {
    return (uint64_t)(p & 0xffu) | ((uint64_t)(p & 0xff00u) << 8) |
           ((uint64_t)(p & 0xff0000u) << 16) | ((uint64_t)(p & 0xff000000u) << 24);
}

static inline uint32_t pack(uint64_t sum, const uint8_t *div) {
    return (uint32_t)div[(sum >> 48) & 0xffff] << 24 |
           (uint32_t)div[(sum >> 32) & 0xffff] << 16 |
           (uint32_t)div[(sum >> 16) & 0xffff] << 8 | div[sum & 0xffff];
}

static void box_horizontal(const uint32_t *src, uint32_t *dst, int len, int lines, int r, const uint8_t *div) {
    for (int line = 0; line < lines; line++) {
        const uint32_t *s = src + (size_t)line * len;
        uint32_t *d = dst + (size_t)line * len;
        int end = r < len - 1 ? r : len - 1;
        uint64_t sum = widen(s[0]) * (uint64_t)(r + 1);
        for (int i = 1; i <= end; i++) sum += widen(s[i]);
        sum += widen(s[len - 1]) * (uint64_t)(r - end);
        int left = r < len ? r : len;
        int right = len - r - 1;
        if (right < left) right = left;
        int i = 0;
        for (; i < left; i++) {
            d[i] = pack(sum, div);
            sum = sum - widen(s[0]) + widen(s[clamp(i + r + 1, len)]);
        }
        for (; i < right; i++) {
            d[i] = pack(sum, div);
            sum = sum - widen(s[i - r]) + widen(s[i + r + 1]);
        }
        for (; i < len; i++) {
            d[i] = pack(sum, div);
            sum = sum - widen(s[i - r]) + widen(s[len - 1]);
        }
    }
}

static void box(const uint32_t *src, uint32_t *dst, int len, int lines, int r, int step, int stride, const uint8_t *div) {
    for (int line = 0; line < lines; line++) {
        const uint32_t *s = src + (size_t)line * stride;
        uint32_t *d = dst + (size_t)line * stride;
        int a = 0, red = 0, g = 0, b = 0;
        for (int i = -r; i <= r; i++) {
            uint32_t c = s[(size_t)clamp(i, len) * step];
            a += c >> 24;
            red += (c >> 16) & 0xff;
            g += (c >> 8) & 0xff;
            b += c & 0xff;
        }
        for (int i = 0; i < len; i++) {
            d[(size_t)i * step] = (uint32_t)div[a] << 24 | (uint32_t)div[red] << 16 | (uint32_t)div[g] << 8 | div[b];
            uint32_t out = s[(size_t)clamp(i - r, len) * step], in = s[(size_t)clamp(i + r + 1, len) * step];
            a += (int)(in >> 24) - (int)(out >> 24);
            red += (int)((in >> 16) & 0xff) - (int)((out >> 16) & 0xff);
            g += (int)((in >> 8) & 0xff) - (int)((out >> 8) & 0xff);
            b += (int)(in & 0xff) - (int)(out & 0xff);
        }
    }
}

static void box_vertical(const uint32_t *src, uint32_t *dst, int w, int h, int r, const uint8_t *div) {
    enum { BLOCK = 16 };
    int end = r < h - 1 ? r : h - 1;
    for (int left = 0; left < w; left += BLOCK) {
        int cols = w - left < BLOCK ? w - left : BLOCK;
        uint64_t sum[BLOCK];
        for (int x = 0; x < cols; x++) sum[x] = widen(src[left + x]) * (uint64_t)(r + 1);
        for (int i = 1; i <= end; i++) {
            const uint32_t *row = src + (size_t)i * w + left;
            for (int x = 0; x < cols; x++) sum[x] += widen(row[x]);
        }
        if (r > end) {
            const uint32_t *row = src + (size_t)(h - 1) * w + left;
            for (int x = 0; x < cols; x++) sum[x] += widen(row[x]) * (uint64_t)(r - end);
        }
        for (int y = 0; y < h; y++) {
            uint32_t *d = dst + (size_t)y * w + left;
            const uint32_t *in = src + (size_t)clamp(y + r + 1, h) * w + left;
            const uint32_t *out = src + (size_t)clamp(y - r, h) * w + left;
            for (int x = 0; x < cols; x++) {
                d[x] = pack(sum[x], div);
                sum[x] = sum[x] - widen(out[x]) + widen(in[x]);
            }
        }
    }
}

// FrostCache.blur, in place. False when it couldn't.
JNIEXPORT jboolean JNICALL FN(blur)(JNIEnv *env, jclass cls, jintArray jpx, jint w, jint h, jint radius) {
    if (w <= 0 || h <= 0 || radius < 0 || radius > 1000 || (int64_t)w * h > (*env)->GetArrayLength(env, jpx)) return JNI_FALSE;
    size_t size = (size_t)w * h;
    int n = 2 * radius + 1;
    uint32_t *px = malloc(sizeof(uint32_t) * size), *tmp = malloc(sizeof(uint32_t) * size);
    uint8_t *div = malloc((size_t)255 * n + 1);
    if (!px || !tmp || !div) {
        free(px);
        free(tmp);
        free(div);
        return JNI_FALSE;
    }
    for (int x = 0; x <= 255 * n; x++) div[x] = (uint8_t)(x / n);
    (*env)->GetIntArrayRegion(env, jpx, 0, (jsize)size, (jint *)px);
    for (int k = 0; k < 3; k++) {
        if (radius <= MAX_PACKED_RADIUS) {
            box_horizontal(px, tmp, w, h, radius, div);
            box_vertical(tmp, px, w, h, radius, div);
        } else {
            box(px, tmp, w, h, radius, 1, w, div);
            box(tmp, px, h, w, radius, w, 1, div);
        }
    }
    (*env)->SetIntArrayRegion(env, jpx, 0, (jsize)size, (const jint *)px);
    free(px);
    free(tmp);
    free(div);
    return JNI_TRUE;
}

// IconMask's brightnessToAlpha: 1 with pixels turned into the mask, 0 for a black logo (pixels left as they were), -1
// when it couldn't.
JNIEXPORT jint JNICALL FN(brightnessToAlpha)(JNIEnv *env, jclass cls, jintArray jpx, jint blackLogo) {
    jsize n = (*env)->GetArrayLength(env, jpx);
    uint32_t *px = malloc(sizeof(uint32_t) * (n ? n : 1));
    if (!px) return -1;
    (*env)->GetIntArrayRegion(env, jpx, 0, n, (jint *)px);
    // The same doubles as the Kotlin's 0.3 * r and so on: added in its order, they give its sums.
    double rs[256], gs[256], bs[256];
    for (int c = 0; c < 256; c++) {
        rs[c] = 0.3 * c;
        gs[c] = 0.59 * c;
        bs[c] = 0.11 * c;
    }
    int max = 1;
    for (jsize i = 0; i < n; i++) {
        uint32_t p = px[i];
        int lum = (int)(rs[(p >> 16) & 0xff] + gs[(p >> 8) & 0xff] + bs[p & 0xff]);
        int v = (int)(p >> 24) * lum / 255;
        px[i] = (uint32_t)v;
        if (v > max) max = v;
    }
    int changed = max >= blackLogo;
    if (changed) {
        uint32_t alpha[256];
        for (int v = 0; v < 256; v++) alpha[v] = (uint32_t)(v * 255 / max) << 24 | 0xffffff;
        for (jsize i = 0; i < n; i++) px[i] = alpha[px[i]];
        (*env)->SetIntArrayRegion(env, jpx, 0, n, (const jint *)px);
    }
    free(px);
    return changed;
}
