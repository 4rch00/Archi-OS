package app.onetube.tv.vlc;

/** Loads the bundled libVLC native libraries into the host app process. */
public final class VlcEngineLoader {
    public static final int PROTOCOL_VERSION = 1;
    private VlcEngineLoader() {}

    public static String load() {
        try {
            System.loadLibrary("c++_shared");
        } catch (Throwable ignored) {
            // libvlc.so also declares libc++_shared; the explicit preload matches libvlc-all.
        }
        System.loadLibrary("vlc");
        System.loadLibrary("vlcjni");
        return "1.0";
    }

    public static int protocolVersion() {
        return PROTOCOL_VERSION;
    }
}
