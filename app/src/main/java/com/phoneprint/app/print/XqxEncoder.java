package com.phoneprint.app.print;

/**
 * XQX 位流编码器（HP LaserJet M1132/M1136 这类基于主机的机型）。
 * 底层是 jbigkit + foo2xqx 的编码逻辑，输出与 Linux 参考实现一致。
 */
public final class XqxEncoder {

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

    private XqxEncoder() {
    }

    public static boolean available() {
        return LOADED;
    }

    /** 文档头：PJL + ",XQX" + START_DOC */
    public static native byte[] docHeader();

    /** 单页：位图为 1bpp，每行 (width+7)/8 字节，1 = 黑 */
    public static native byte[] page(byte[] bitmap, int width, int height,
                                     int res, int paper, int copies);

    /** 文档尾：END_DOC + PJL EOJ */
    public static native byte[] docFooter();
}
