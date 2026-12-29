#pragma once

#include <stdint.h>

typedef struct ANativeWindow ANativeWindow;
typedef struct {
    int32_t left, top, right, bottom;
} ARect;
typedef struct {
    int32_t width, height, stride, format;
    void *bits;
    uint32_t reserved[6];
} ANativeWindow_Buffer;

#define WINDOW_FORMAT_RGBA_8888 1
#define WINDOW_FORMAT_RGBX_8888 2

static inline int32_t ANativeWindow_setBuffersGeometry(ANativeWindow *window, int32_t w, int32_t h, int32_t format) { return -1; }
static inline void ANativeWindow_release(ANativeWindow *window) {}
static inline int32_t ANativeWindow_lock(ANativeWindow *window, ANativeWindow_Buffer *buffer, ARect *bounds) { return -1; }
static inline int32_t ANativeWindow_unlockAndPost(ANativeWindow *window) { return -1; }
