package com.phoneprint.app.core.doc;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 最小可用的 OLE2/CFB 读取器：只为了把 .doc 里的 WordDocument / 1Table 取出来。
 * 支持常规扇区与迷你流（小于 4096 字节的流走 miniFAT）。
 */
final class Cfb {

    private static final int END = -2;   // 0xFFFFFFFE
    private static final int FREE = -1;  // 0xFFFFFFFF

    private final byte[] data;
    private final int sectorSize;
    private final int miniSectorSize;
    private int[] fat = new int[0];
    private int[] miniFat = new int[0];
    private byte[] miniStream = new byte[0];
    private final Map<String, Entry> entries = new HashMap<>();

    private static final class Entry {
        String name;
        int type;
        int start;
        int size;
    }

    private Cfb(byte[] data) throws IOException {
        if (data.length < 512
                || (data[0] & 0xFF) != 0xD0 || (data[1] & 0xFF) != 0xCF
                || (data[2] & 0xFF) != 0x11 || (data[3] & 0xFF) != 0xE0) {
            throw new IOException("不是 OLE2 复合文档");
        }
        this.data = data;
        this.sectorSize = 1 << u16(0x1E);
        this.miniSectorSize = 1 << u16(0x20);
        loadFat();
        loadDirectory();
    }

    static Cfb open(byte[] data) throws IOException {
        Cfb cfb = new Cfb(data);
        cfb.loadMini();
        return cfb;
    }

    byte[] stream(String name) {
        Entry e = entries.get(name);
        if (e == null || e.size <= 0) return null;
        try {
            if (e.size < 4096) {
                return readMini(e.start, e.size);
            }
            return readRegular(e.start, e.size);
        } catch (Exception ex) {
            return null;
        }
    }

    boolean has(String name) {
        Entry e = entries.get(name);
        return e != null && e.size > 0;
    }

    private long sectorOffset(int sector) {
        return (long) (sector + 1) * sectorSize;
    }

    private void loadFat() {
        List<Integer> fatSectors = new ArrayList<>();
        for (int i = 0; i < 109; i++) {
            int s = u32(0x4C + 4 * i);
            if (s != FREE && s != END) fatSectors.add(s);
        }
        int next = u32(0x44);
        int count = u32(0x48);
        int per = sectorSize / 4 - 1;
        while (count > 0 && next != FREE && next != END) {
            long base = sectorOffset(next);
            for (int i = 0; i < per; i++) {
                int s = u32((int) base + 4 * i);
                if (s != FREE && s != END) fatSectors.add(s);
            }
            next = u32((int) base + 4 * per);
            count--;
        }
        fat = new int[fatSectors.size() * (sectorSize / 4)];
        int p = 0;
        for (int s : fatSectors) {
            long base = sectorOffset(s);
            for (int i = 0; i < sectorSize / 4; i++) fat[p++] = u32((int) base + 4 * i);
        }
    }

    private void loadMini() {
        int next = u32(0x3C);
        int count = u32(0x40);
        List<Integer> list = new ArrayList<>();
        while (count > 0 && next != FREE && next != END) {
            list.add(next);
            int v = next < fat.length ? fat[next] : END;
            next = v;
            count--;
        }
        miniFat = new int[list.size() * (sectorSize / 4)];
        int p = 0;
        for (int s : list) {
            long base = sectorOffset(s);
            for (int i = 0; i < sectorSize / 4; i++) miniFat[p++] = u32((int) base + 4 * i);
        }
        Entry root = entries.get("Root Entry");
        if (root != null && root.size > 0) {
            byte[] mini = readRegular(root.start, root.size);
            if (mini != null) miniStream = mini;
        }
    }

    private void loadDirectory() {
        int start = u32(0x30);
        byte[] dir = readRegular(start, 1 << 20);
        if (dir == null) return;
        for (int off = 0; off + 128 <= dir.length; off += 128) {
            int nameLen = u16(dir, off + 64);
            int type = dir[off + 66] & 0xFF;
            if (type == 0 || nameLen < 2 || nameLen > 64) continue;
            Entry e = new Entry();
            e.type = type;
            e.name = new String(dir, off, nameLen - 2, java.nio.charset.StandardCharsets.UTF_16LE);
            e.start = u32(dir, off + 116);
            e.size = u32(dir, off + 120);
            if (!entries.containsKey(e.name)) entries.put(e.name, e);
        }
    }

    private byte[] readRegular(int start, int size) {
        byte[] out = new byte[size];
        int written = 0;
        int sector = start;
        int guard = 0;
        while (written < size && sector >= 0 && sector < fat.length && guard++ < 200000) {
            long base = sectorOffset(sector);
            if (base + sectorSize > data.length) break;
            int n = Math.min(sectorSize, size - written);
            System.arraycopy(data, (int) base, out, written, n);
            written += n;
            sector = fat[sector];
        }
        if (written < size) {
            byte[] trimmed = new byte[written];
            System.arraycopy(out, 0, trimmed, 0, written);
            return trimmed;
        }
        return out;
    }

    private byte[] readMini(int start, int size) {
        byte[] out = new byte[size];
        int written = 0;
        int sector = start;
        int guard = 0;
        while (written < size && sector >= 0 && sector < miniFat.length && guard++ < 200000) {
            int base = sector * miniSectorSize;
            if (base + miniSectorSize > miniStream.length) {
                int n = Math.min(size - written, miniStream.length - base);
                if (n > 0) System.arraycopy(miniStream, base, out, written, n);
                written += Math.max(0, n);
                break;
            }
            int n = Math.min(miniSectorSize, size - written);
            System.arraycopy(miniStream, base, out, written, n);
            written += n;
            sector = miniFat[sector];
        }
        if (written < size) {
            byte[] trimmed = new byte[written];
            System.arraycopy(out, 0, trimmed, 0, written);
            return trimmed;
        }
        return out;
    }

    private int u16(int off) {
        return u16(data, off);
    }

    private int u32(int off) {
        return u32(data, off);
    }

    private static int u16(byte[] b, int off) {
        if (off + 2 > b.length) return 0;
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8);
    }

    private static int u32(byte[] b, int off) {
        if (off + 4 > b.length) return 0;
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8)
                | ((b[off + 2] & 0xFF) << 16) | ((b[off + 3] & 0xFF) << 24);
    }
}
