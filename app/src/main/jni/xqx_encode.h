#ifndef XQX_ENCODE_H
#define XQX_ENCODE_H

#ifdef __cplusplus
extern "C" {
#endif

/*
 * XQX 位流编码（HP LaserJet M1132/M1136、M1120 等基于主机的机型）。
 * 位图格式：每行 (width+7)/8 字节，MSB 在左，1 = 黑。
 * 所有返回的缓冲区由调用方 free()。
 */

/* 文档头：PJL + ",XQX" + START_DOC */
int xqx_doc_header(unsigned char **out, int *out_len);

/* 单页：START_PAGE + 平面 + END_PAGE（宽度内部补齐到 128 的倍数） */
int xqx_page(const unsigned char *bitmap, int width, int height,
             int res_x, int res_y, int paper_code, int copies,
             unsigned char **out, int *out_len);

/* 文档尾：END_DOC + PJL EOJ */
int xqx_doc_footer(unsigned char **out, int *out_len);

/* 便捷函数：头 + 单页 + 尾 */
int xqx_encode_page(const unsigned char *bitmap, int width, int height,
                    int res_x, int res_y, int paper_code, int copies,
                    int density, unsigned char **out, int *out_len);

#ifdef __cplusplus
}
#endif

#endif
