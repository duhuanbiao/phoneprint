#ifndef ZJS_ENCODE_H
#define ZJS_ENCODE_H

#ifdef __cplusplus
extern "C" {
#endif

int zjs_doc_header(unsigned char **out, int *out_len);

int zjs_page(const unsigned char *bitmap, int width, int height,
             int res_x, int res_y, int paper_code, int copies,
             unsigned char **out, int *out_len);

int zjs_doc_footer(unsigned char **out, int *out_len);

#ifdef __cplusplus
}
#endif

#endif
