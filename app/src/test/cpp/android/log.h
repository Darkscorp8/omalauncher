#pragma once

#define ANDROID_LOG_WARN 5
static inline int __android_log_print(int priority, const char *tag, const char *format, ...) {
    return 0;
}
