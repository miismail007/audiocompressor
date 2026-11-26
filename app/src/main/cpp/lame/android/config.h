/* Hand-written stand-in for the autoconf-generated config.h (Android NDK, clang). */
#ifndef LAME_ANDROID_CONFIG_H
#define LAME_ANDROID_CONFIG_H

#define STDC_HEADERS 1
#define HAVE_STDINT_H 1
#define HAVE_INTTYPES_H 1
#define HAVE_STRING_H 1
#define HAVE_STDLIB_H 1
#define HAVE_ERRNO_H 1
#define HAVE_FCNTL_H 1
#define HAVE_LIMITS_H 1
#define HAVE_UNISTD_H 1

/* TAKEHIRO_IEEE754_HACK / USE_FAST_LOG are deliberately not defined: LAME's own
   configure only enables them on x86/PowerPC, never on ARM. */

typedef float ieee754_float32_t;
typedef double ieee754_float64_t;

#endif
