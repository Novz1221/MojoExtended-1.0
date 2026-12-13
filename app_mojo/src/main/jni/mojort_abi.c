// Glue tipis untuk bagian Rust dari libmojort: nilai konstanta dan struct yang bergantung pada header NDK.
// Semua logika ada di src/main/rust/mojocore.
#include <dlfcn.h>
#include <signal.h>
#include <stdio.h>
#include <stdint.h>
#include <unistd.h>
#include <sys/syscall.h>
#include <linux/futex.h>
#ifdef __ANDROID__
#include <android/api-level.h>
#endif

int mojo_rtld_now(void) { return RTLD_NOW; }
int mojo_rtld_global(void) { return RTLD_GLOBAL | RTLD_LAZY; } // glibc menolak mode tanpa LAZY/NOW
int mojo_rtld_noload(void) { return RTLD_NOLOAD | RTLD_LAZY; } // glibc butuh LAZY/NOW

int mojo_api_level(void) {
#ifdef __ANDROID__
    return android_get_device_api_level();
#else
    return 99;
#endif
}

// Kosongkan semua handler sinyal supaya JVM bisa memasang miliknya (sama dengan prepareSignalHandlers lama).
void mojo_reset_signals(void) {
    struct sigaction clean_sa;
    for (size_t i = 0; i < sizeof(clean_sa); i++) ((char *) &clean_sa)[i] = 0;
    for (int sigid = SIGHUP; sigid < NSIG; sigid++) {
        // Android memeriksa SIGSEGV yang di-set ke SIG_DFL, jadi pakai SIG_IGN (handler sementara).
        clean_sa.sa_handler = (sigid == SIGSEGV) ? SIG_IGN : SIG_DFL;
        sigaction(sigid, &clean_sa, NULL);
    }
}

void mojo_stdio_setup(void) {
    setvbuf(stdout, 0, _IOLBF, 0); // stdout per baris
    setvbuf(stderr, 0, _IONBF, 0); // stderr tanpa buffer
}

long mojo_futex_wait(uint32_t *word, uint32_t val) {
    return syscall(SYS_futex, word, FUTEX_WAIT, val, NULL);
}

long mojo_futex_wake(uint32_t *word, int n) {
    return syscall(SYS_futex, word, FUTEX_WAKE, n, NULL);
}
