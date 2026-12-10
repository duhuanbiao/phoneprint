/*
 * ZJS 位流编码器（HP LaserJet 1018/1020/1022、P1005–P1008 等 ZJS 机型）。
 *
 * 结构对齐 foo2zjs 的 foo2zjs.c（GPL-2.0+），JBIG 复用 jbigkit。
 * 仅实现单色（nbie = 1）、MODEL_HP1020 的文档/页面布局。
 */
#include <stdlib.h>
#include <stdio.h>
#include <string.h>
#include <stdint.h>
#include <time.h>

#include "jbig.h"
#include "zjs_encode.h"

#define PAGE_DENSITY 3
#define PADTO 4
#define EXTRA_PAD 16

/* ZJS 常量（取自 zjs.h） */
#define ZJT_START_DOC   0
#define ZJT_END_DOC     1
#define ZJT_START_PAGE  2
#define ZJT_END_PAGE    3
#define ZJT_JBIG_BIH    4
#define ZJT_JBIG_BID    5
#define ZJT_END_JBIG    6
#define ZJT_START_PLANE 9
#define ZJT_END_PLANE   10

#define ZJI_PAGECOUNT       0
#define ZJI_DMCOLLATE       1
#define ZJI_DMDUPLEX        2
#define ZJI_DMPAPER         3
#define ZJI_DMCOPIES        4
#define ZJI_DMDEFAULTSOURCE 5
#define ZJI_DMMEDIATYPE     6
#define ZJI_NBIE            7
#define ZJI_RESOLUTION_X    8
#define ZJI_RESOLUTION_Y    9
#define ZJI_RASTER_X        12
#define ZJI_RASTER_Y        13
#define ZJI_VIDEO_BPP       16
#define ZJI_VIDEO_X         17
#define ZJI_VIDEO_Y         18
#define ZJI_PLANE           20
#define ZJI_ECONOMODE       23

typedef struct {
    unsigned char *data;
    size_t len, cap;
} Buf;

static int reserve(Buf *b, size_t extra)
{
    if (b->len + extra <= b->cap) return 0;
    size_t cap = b->cap ? b->cap : 65536;
    while (cap < b->len + extra) cap <<= 1;
    unsigned char *p = (unsigned char *)realloc(b->data, cap);
    if (!p) return -1;
    b->data = p;
    b->cap = cap;
    return 0;
}

static int put(Buf *b, const void *src, size_t n)
{
    if (reserve(b, n) != 0) return -1;
    memcpy(b->data + b->len, src, n);
    b->len += n;
    return 0;
}

static int put8(Buf *b, unsigned v) { unsigned char c = (unsigned char)v; return put(b, &c, 1); }

static int put16(Buf *b, uint32_t v)
{
    unsigned char t[2] = { (unsigned char)(v >> 8), (unsigned char)v };
    return put(b, t, 2);
}

static int put32(Buf *b, uint32_t v)
{
    unsigned char t[4] = { (unsigned char)(v >> 24), (unsigned char)(v >> 16),
                           (unsigned char)(v >> 8), (unsigned char)v };
    return put(b, t, 4);
}

/* ZJ_HEADER: type(4) items(4) size(4) rsvd(2) sig(2) */
static int chunk(Buf *b, uint32_t type, uint32_t items, uint32_t payload, uint32_t rsvd)
{
    if (put32(b, 16 + payload) != 0) return -1;
    if (put32(b, type) != 0) return -1;
    if (put32(b, items) != 0) return -1;
    if (put16(b, rsvd) != 0) return -1;
    return put16(b, 0x5a5a);
}

/* ZJ_ITEM_UINT32: size(4)=12 item(2) type(1)=1 param(1)=0 value(4) */
static int item32(Buf *b, uint32_t item, uint32_t value)
{
    if (put32(b, 12) != 0) return -1;
    if (put16(b, item) != 0) return -1;
    if (put8(b, 1) != 0) return -1;
    if (put8(b, 0) != 0) return -1;
    return put32(b, value);
}

typedef struct { unsigned char *data; size_t len; } Sink;

static void jbig_out(unsigned char *start, size_t len, void *arg)
{
    Sink *s = (Sink *)arg;
    unsigned char *p = (unsigned char *)realloc(s->data, s->len + len);
    if (!p) return;
    memcpy(p + s->len, start, len);
    s->data = p;
    s->len += len;
}

static int put_pjl(Buf *b)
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
    if (put(b, head, strlen(head)) != 0) return -1;
    if (put8(b, 0) != 0) return -1;
    const char *tail = "\033%-12345X";
    if (put(b, tail, strlen(tail)) != 0) return -1;
    return put(b, "JZJZ", 4);
}

int zjs_doc_header(unsigned char **out, int *out_len)
{
    if (!out || !out_len) return -1;
    Buf b = {NULL, 0, 0};
    int rc = put_pjl(&b);
    rc |= chunk(&b, ZJT_START_DOC, 3, 3 * 12, 0x24);
    rc |= item32(&b, ZJI_DMCOLLATE, 0);
    rc |= item32(&b, ZJI_DMDUPLEX, 1);
    rc |= item32(&b, ZJI_PAGECOUNT, 0);
    if (rc != 0) { free(b.data); return -1; }
    *out = b.data;
    *out_len = (int)b.len;
    return 0;
}

int zjs_page(const unsigned char *bitmap, int width, int height,
             int res_x, int res_y, int paper_code, int copies,
             unsigned char **out, int *out_len)
{
    if (!bitmap || width <= 0 || height <= 0 || !out || !out_len) return -1;
    if (copies < 1) copies = 1;

    int real_w = width;
    int padded_w = (width + 127) & ~127;
    size_t src_bpl = (size_t)((width + 7) / 8);
    size_t dst_bpl = (size_t)(padded_w / 8);
    unsigned char *padded = (unsigned char *)calloc(dst_bpl * (size_t)height, 1);
    if (!padded) return -1;
    for (int y = 0; y < height; y++)
        memcpy(padded + dst_bpl * (size_t)y, bitmap + src_bpl * (size_t)y, src_bpl);

    unsigned char **rows = (unsigned char **)malloc(sizeof(unsigned char *) * (size_t)height);
    if (!rows) { free(padded); return -1; }
    for (int y = 0; y < height; y++) rows[y] = padded + dst_bpl * (size_t)y;

    struct jbg_enc_state se;
    Sink sink = {NULL, 0};
    jbg_enc_init(&se, (unsigned long)padded_w, (unsigned long)height, 1, rows, jbig_out, &sink);
    jbg_enc_options(&se,
                    JBG_ILEAVE | JBG_SMID,
                    JBG_DELAY_AT | JBG_LRLTWO | JBG_TPDON | JBG_TPBON | JBG_DPON,
                    128, 16, 0);
    jbg_enc_out(&se);
    jbg_enc_free(&se);
    free(rows);
    free(padded);

    if (!sink.data || sink.len < 20) { free(sink.data); return -1; }

    Buf b = {NULL, 0, 0};
    int rc = 0;
    rc |= chunk(&b, ZJT_START_PAGE, 13, 13 * 12, 0x9c);
    rc |= item32(&b, ZJI_ECONOMODE, 0);
    rc |= item32(&b, ZJI_VIDEO_X, (uint32_t)real_w);
    rc |= item32(&b, ZJI_VIDEO_Y, (uint32_t)height);
    rc |= item32(&b, ZJI_VIDEO_BPP, 1);
    rc |= item32(&b, ZJI_RASTER_X, (uint32_t)real_w);
    rc |= item32(&b, ZJI_RASTER_Y, (uint32_t)height);
    rc |= item32(&b, ZJI_NBIE, 1);
    rc |= item32(&b, ZJI_RESOLUTION_X, (uint32_t)res_x);
    rc |= item32(&b, ZJI_RESOLUTION_Y, (uint32_t)res_y);
    rc |= item32(&b, ZJI_DMDEFAULTSOURCE, 7);
    rc |= item32(&b, ZJI_DMCOPIES, (uint32_t)copies);
    rc |= item32(&b, ZJI_DMPAPER, (uint32_t)paper_code);
    rc |= item32(&b, ZJI_DMMEDIATYPE, 1);

    /* 平面：START_PLANE + BIH + BID... + END_JBIG + END_PLANE */
    rc |= chunk(&b, ZJT_START_PLANE, 1, 12, 0);
    rc |= item32(&b, ZJI_PLANE, 4);
    rc |= chunk(&b, ZJT_JBIG_BIH, 0, 20, 0);
    rc |= put(&b, sink.data, 20);

    size_t off = 20;
    while (off < sink.len) {
        size_t n = sink.len - off;
        if (n > 65536) n = 65536;
        int last = (off + n >= sink.len);
        size_t pad = 0;
        if (last) {
            pad = EXTRA_PAD + PADTO * ((n + PADTO - 1) / PADTO) - n;
        }
        rc |= chunk(&b, ZJT_JBIG_BID, 0, (uint32_t)(n + pad), 0);
        rc |= put(&b, sink.data + off, n);
        for (size_t i = 0; i < pad; i++) rc |= put8(&b, 0);
        off += n;
    }
    free(sink.data);

    rc |= chunk(&b, ZJT_END_JBIG, 0, 0, 0);
    rc |= chunk(&b, ZJT_END_PLANE, 0, 0, 0);
    rc |= chunk(&b, ZJT_END_PAGE, 0, 0, 0);

    if (rc != 0) { free(b.data); return -1; }
    *out = b.data;
    *out_len = (int)b.len;
    return 0;
}

int zjs_doc_footer(unsigned char **out, int *out_len)
{
    if (!out || !out_len) return -1;
    Buf b = {NULL, 0, 0};
    int rc = chunk(&b, ZJT_END_DOC, 0, 0, 0);
    const char *eoj = "\033%-12345X@PJL EOJ\n\033%-12345X";
    rc |= put(&b, eoj, strlen(eoj));
    if (rc != 0) { free(b.data); return -1; }
    *out = b.data;
    *out_len = (int)b.len;
    return 0;
}
