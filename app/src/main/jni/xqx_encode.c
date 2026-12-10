/*
 * XQX 位流编码器（HP LaserJet M1132/M1136、M1120 等基于主机的机型）。
 *
 * 协议与编码参数完全对齐 foo2zjs 的 foo2xqx（GPL-2.0+），
 * JBIG 压缩直接复用 jbigkit，输出与参考实现逐字节一致。
 */
#include <stdlib.h>
#include <stdio.h>
#include <string.h>
#include <stdint.h>
#include <time.h>

#include "jbig.h"
#include "xqx.h"
#include "xqx_encode.h"

#define PAGE_DENSITY 3

typedef struct {
    unsigned char *data;
    size_t len;
    size_t cap;
} Buf;

static int buf_reserve(Buf *b, size_t extra)
{
    if (b->len + extra <= b->cap)
        return 0;
    size_t cap = b->cap ? b->cap : 65536;
    while (cap < b->len + extra)
        cap <<= 1;
    unsigned char *p = (unsigned char *)realloc(b->data, cap);
    if (!p)
        return -1;
    b->data = p;
    b->cap = cap;
    return 0;
}

static int buf_put(Buf *b, const void *src, size_t n)
{
    if (buf_reserve(b, n) != 0)
        return -1;
    memcpy(b->data + b->len, src, n);
    b->len += n;
    return 0;
}

static int put32(Buf *b, uint32_t v)
{
    unsigned char t[4];
    t[0] = (unsigned char)(v >> 24);
    t[1] = (unsigned char)(v >> 16);
    t[2] = (unsigned char)(v >> 8);
    t[3] = (unsigned char)v;
    return buf_put(b, t, 4);
}

static int chunk(Buf *b, uint32_t type, uint32_t items)
{
    if (put32(b, type) != 0)
        return -1;
    return put32(b, items);
}

static int item32(Buf *b, uint32_t type, uint32_t value)
{
    if (put32(b, type) != 0 || put32(b, 4) != 0)
        return -1;
    return put32(b, value);
}

static int item_bytes(Buf *b, uint32_t type, const unsigned char *data, uint32_t len)
{
    if (put32(b, type) != 0 || put32(b, len) != 0)
        return -1;
    return buf_put(b, data, len);
}

static void buf_free(Buf *b)
{
    free(b->data);
    b->data = NULL;
    b->len = b->cap = 0;
}

static int take(Buf *b, unsigned char **out, int *out_len)
{
    if (!b->data || b->len == 0) {
        buf_free(b);
        return -1;
    }
    *out = b->data;
    *out_len = (int)b->len;
    b->data = NULL;
    return 0;
}

/* ---------------- JBIG ---------------- */

typedef struct {
    unsigned char *data;
    size_t len;
} JbigSink;

static void jbig_out(unsigned char *start, size_t len, void *arg)
{
    JbigSink *sink = (JbigSink *)arg;
    unsigned char *p = (unsigned char *)realloc(sink->data, sink->len + len);
    if (!p)
        return;
    memcpy(p + sink->len, start, len);
    sink->data = p;
    sink->len += len;
}

/* ---------------- 文档头尾 ---------------- */

static int append_pjl(Buf *b)
{
    char head[512];
    time_t now = time(NULL);
    struct tm tmv;
    char stamp[16];
#ifdef _WIN32
    localtime_s(&tmv, &now);
#else
    localtime_r(&now, &tmv);
#endif
    strftime(stamp, sizeof(stamp), "%Y%m%d%H%M%S", &tmv);

    snprintf(head, sizeof(head),
             "\033%%-12345X@PJL JOB\n"
             "@PJL SET JAMRECOVERY=OFF\n"
             "@PJL SET DENSITY=%d\n"
             "@PJL SET ECONOMODE=OFF\n"
             "@PJL SET RET=MEDIUM\n"
             "@PJL INFO STATUS\n"
             "@PJL USTATUS DEVICE = ON\n"
             "@PJL USTATUS JOB = ON\n"
             "@PJL USTATUS PAGE = ON\n"
             "@PJL USTATUS TIMED = 30\n"
             "@PJL SET JOBATTR=\"JobAttr4=%s\"",
             PAGE_DENSITY, stamp);

    if (buf_put(b, head, strlen(head)) != 0)
        return -1;
    unsigned char zero = 0;
    if (buf_put(b, &zero, 1) != 0)
        return -1;
    const char *tail = "\033%-12345X";
    if (buf_put(b, tail, strlen(tail)) != 0)
        return -1;
    return buf_put(b, ",XQX", 4);
}

static int append_doc_start(Buf *b)
{
    int rc = 0;
    rc |= chunk(b, XQX_START_DOC, 7);
    rc |= item32(b, 0x80000000, 84);
    rc |= item32(b, 0x10000005, 1);
    rc |= item32(b, 0x10000001, 0);
    rc |= item32(b, XQXI_DMDUPLEX, 0);
    rc |= item32(b, 0x10000000, 0);
    rc |= item32(b, 0x10000003, 1);
    rc |= item32(b, XQXI_END, 0xdeadbeef);
    return rc;
}

static int append_doc_end(Buf *b)
{
    int rc = chunk(b, XQX_END_DOC, 0);
    const char *eoj = "\033%-12345X@PJL EOJ\n\033%-12345X";
    rc |= buf_put(b, eoj, strlen(eoj));
    return rc;
}

/* ---------------- 单页 ---------------- */

static int append_page(Buf *b, const unsigned char *bitmap, int width, int height,
                       int res_x, int res_y, int paper_code, int copies)
{
    if (!bitmap || width <= 0 || height <= 0)
        return -1;
    if (copies < 1)
        copies = 1;

    /* 与 foo2xqx 一致：位图宽度补齐到 128 的倍数，多余列留白 */
    int real_w = width;
    int padded_w = (width + 127) & ~127;
    size_t src_bpl = (size_t)((width + 7) / 8);
    size_t dst_bpl = (size_t)(padded_w / 8);
    unsigned char *padded = (unsigned char *)calloc(dst_bpl * (size_t)height, 1);
    if (!padded)
        return -1;
    for (int y = 0; y < height; y++)
        memcpy(padded + dst_bpl * (size_t)y, bitmap + src_bpl * (size_t)y, src_bpl);

    unsigned char **rows = (unsigned char **)malloc(sizeof(unsigned char *) * (size_t)height);
    if (!rows) {
        free(padded);
        return -1;
    }
    for (int y = 0; y < height; y++)
        rows[y] = padded + dst_bpl * (size_t)y;

    struct jbg_enc_state se;
    JbigSink sink;
    sink.data = NULL;
    sink.len = 0;

    jbg_enc_init(&se, (unsigned long)padded_w, (unsigned long)height, 1, rows, jbig_out, &sink);
    jbg_enc_options(&se,
                    JBG_ILEAVE | JBG_SMID,
                    JBG_DELAY_AT | JBG_LRLTWO | JBG_TPDON | JBG_TPBON | JBG_DPON,
                    128, 0, 0);
    jbg_enc_out(&se);
    jbg_enc_free(&se);
    free(rows);
    free(padded);

    if (!sink.data || sink.len < 20) {
        free(sink.data);
        return -1;
    }

    int rc = 0;
    /* START_PAGE */
    rc |= chunk(b, XQX_START_PAGE, 15);
    rc |= item32(b, 0x80000000, 180);
    rc |= item32(b, XQXI_COPIES, (uint32_t)copies);
    rc |= item32(b, XQXI_DMDEFAULTSOURCE, 7);
    rc |= item32(b, XQXI_DMMEDIATYPE, 1);
    rc |= item32(b, 0x20000007, 1);
    rc |= item32(b, XQXI_RESOLUTION_X, (uint32_t)res_x);
    rc |= item32(b, XQXI_RESOLUTION_Y, (uint32_t)res_y);
    rc |= item32(b, XQXI_RASTER_X, (uint32_t)padded_w);
    rc |= item32(b, XQXI_RASTER_Y, (uint32_t)height);
    rc |= item32(b, XQXI_VIDEO_BPP, 1);
    rc |= item32(b, XQXI_VIDEO_X, (uint32_t)real_w);
    rc |= item32(b, XQXI_VIDEO_Y, (uint32_t)height);
    rc |= item32(b, XQXI_ECONOMODE, 0);
    rc |= item32(b, XQXI_DMPAPER, (uint32_t)paper_code);
    rc |= item32(b, XQXI_END, 0xdeadbeef);

    /* 压缩数据按 64KB 分块，第一块附带 BIH */
    const unsigned char *bih = sink.data;
    size_t off = 20;
    int index = 0;
    while (off < sink.len && rc == 0) {
        size_t n = sink.len - off;
        if (n > 65536)
            n = 65536;
        rc |= chunk(b, XQX_START_PLANE, 4);
        rc |= item32(b, 0x80000000, index == 0 ? 64 : 48);
        rc |= item32(b, 0x40000000, 0);
        if (index == 0)
            rc |= item_bytes(b, XQXI_BIH, bih, 20);
        else
            rc |= item32(b, 0x40000003, 1);
        rc |= item32(b, XQXI_END, 0xdeadbeef);
        rc |= chunk(b, XQX_JBIG, (uint32_t)n);
        rc |= buf_put(b, sink.data + off, n);
        rc |= chunk(b, XQX_END_PLANE, 0);
        off += n;
        index++;
    }

    rc |= chunk(b, XQX_END_PAGE, 0);
    free(sink.data);
    return rc;
}

/* ---------------- 对外接口 ---------------- */

int xqx_doc_header(unsigned char **out, int *out_len)
{
    if (!out || !out_len)
        return -1;
    Buf b = {NULL, 0, 0};
    int rc = append_pjl(&b);
    rc |= append_doc_start(&b);
    if (rc != 0) {
        buf_free(&b);
        return -1;
    }
    return take(&b, out, out_len);
}

int xqx_page(const unsigned char *bitmap, int width, int height,
             int res_x, int res_y, int paper_code, int copies,
             unsigned char **out, int *out_len)
{
    if (!out || !out_len)
        return -1;
    Buf b = {NULL, 0, 0};
    if (append_page(&b, bitmap, width, height, res_x, res_y, paper_code, copies) != 0) {
        buf_free(&b);
        return -1;
    }
    return take(&b, out, out_len);
}

int xqx_doc_footer(unsigned char **out, int *out_len)
{
    if (!out || !out_len)
        return -1;
    Buf b = {NULL, 0, 0};
    if (append_doc_end(&b) != 0) {
        buf_free(&b);
        return -1;
    }
    return take(&b, out, out_len);
}

int xqx_encode_page(const unsigned char *bitmap, int width, int height,
                    int res_x, int res_y, int paper_code, int copies,
                    int density, unsigned char **out, int *out_len)
{
    (void)density;
    if (!out || !out_len)
        return -1;
    Buf b = {NULL, 0, 0};
    if (append_pjl(&b) != 0 || append_doc_start(&b) != 0
            || append_page(&b, bitmap, width, height, res_x, res_y, paper_code, copies) != 0
            || append_doc_end(&b) != 0) {
        buf_free(&b);
        return -1;
    }
    return take(&b, out, out_len);
}
