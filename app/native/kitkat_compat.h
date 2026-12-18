#pragma once

// Keep the autodiag submodule unchanged while building against the API 19 libc.
#if defined(__ANDROID__) && __ANDROID_API__ < 21
#include <errno.h>
#include <fcntl.h>
#include <locale.h>
#include <stdlib.h>
#include <sys/ioctl.h>

// Mongoose's poll backend works on KitKat, which lacks epoll_create1.
#define MG_ENABLE_EPOLL 0
#define MG_ENABLE_POLL 1

static inline int kitkat_posix_openpt(int flags) {
    return open("/dev/ptmx", flags | O_NOCTTY);
}

#define posix_openpt(flags) kitkat_posix_openpt(flags)

// Bionic on KitKat uses the C numeric locale and has no thread-local locales.
#define newlocale(mask, name, base) ((locale_t)0)
#define uselocale(locale) ((locale_t)0)
#define freelocale(locale) ((void)0)
#endif
