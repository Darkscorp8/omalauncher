#define _GNU_SOURCE
#include "../../main/cpp/wlbridge.c"

JNIEXPORT void JNICALL Java_dev_omalauncher_wayland_WaylandNativeDamageTest_render(
    JNIEnv *env, jobject self, jintArray jpixels, jint width, jint height, jint stride,
    jboolean translucent, jint background, jintArray jdirty, jintArray jfills,
    jintArray jlens, jintArray jsource, jboolean replace_first) {
    jint *pixels = (*env)->GetIntArrayElements(env, jpixels, NULL);
    Window win = {
        .buf = {.bits = pixels, .width = width, .height = height, .stride = stride},
        .locked = 1, .translucent = translucent
    };
    FN(windowClear)(env, NULL, (jlong) (intptr_t) &win,
                     jdirty, (*env)->GetArrayLength(env, jdirty) / 4,
                     jfills, (*env)->GetArrayLength(env, jfills) / 4, background);
    int layers = (*env)->GetArrayLength(env, jlens) / 8;
    jint *lens = (*env)->GetIntArrayElements(env, jlens, NULL);
    for (int i = 0; i < layers; i++) {
        int *l = lens + i * 8;
        jlong p = FN(storeAlloc)(env, NULL, l[1], l[2]);
        Store *st = (Store *) (intptr_t) p;
        if (!st) abort();
        st->translucent = !l[7];
        (*env)->GetIntArrayRegion(env, jsource, l[0], l[1] * l[2], (jint *) st->px);
        if (i == 0 && replace_first && !l[7]) {
            FN(windowReplaceTransparent)(env, NULL, (jlong) (intptr_t) &win, p, l[3], l[4], l[5], l[6]);
        } else {
            FN(windowBlit)(env, NULL, (jlong) (intptr_t) &win, p, l[3], l[4], l[5], l[6], l[7]);
        }
        FN(storeFree)(env, NULL, p);
    }
    (*env)->ReleaseIntArrayElements(env, jlens, lens, JNI_ABORT);
    (*env)->ReleaseIntArrayElements(env, jpixels, pixels, 0);
}
