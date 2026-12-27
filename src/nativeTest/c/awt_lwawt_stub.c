/* Liberica NIK on macOS links AWT statically but its loader still opens this dylib. */
int awt_lwawt_stub(void) {
    return 0;
}
