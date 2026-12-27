#include <stdio.h>
#include "jpeg2000_probe.h"

int main(int argc, char **argv) {
    if (argc != 3) {
        fputs("Expected an input codestream and an output JP2 filename\n", stderr);
        return 1;
    }

    graal_isolatethread_t *thread;
    if (graal_create_isolate(NULL, NULL, &thread) != 0) {
        fputs("Could not create the Native Image isolate\n", stderr);
        return 1;
    }

    int result = jpeg2000_roundtrip(thread, argv[1], argv[2]);
    /* The isolate lives for this process. AWT's disposer stays alive after an interrupt. */
    if (graal_detach_thread(thread) != 0) {
        fputs("Could not detach from the Native Image isolate\n", stderr);
        return 1;
    }
    if (result == 0) {
        puts("Verified lossless JPEG 2000 decoding and JP2 round trip in the native library");
    }
    return result;
}
