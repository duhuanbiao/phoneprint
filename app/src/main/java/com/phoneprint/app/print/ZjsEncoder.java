package com.phoneprint.app.print;

/** ZJS 位流编码器（HP LaserJet 1018/1020/1022、P1005–P1008 等）。 */
public final class ZjsEncoder {

    private static final boolean LOADED;

    static {
        boolean ok;
        try {
            System.loadLibrary("xqx");
            ok = true;
        } catch (Throwable t) {
            ok = false;
        }
        LOADED = ok;
    }

    private ZjsEncoder() {
    }

    public static boolean available() {
        return LOADED;
    }

    public static native byte[] docHeader();

    public static native byte[] page(byte[] bitmap, int width, int height,
                                     int res, int paper, int copies);

    public static native byte[] docFooter();
}
