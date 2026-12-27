/* macOS Liberica NIK links AWT statically but still dlopens this name. */
int awt_loader_marker(void) {
    return 0;
}