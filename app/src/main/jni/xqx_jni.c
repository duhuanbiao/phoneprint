#include <jni.h>
#include <stdlib.h>
#include "xqx_encode.h"

static jbyteArray to_array(JNIEnv *env, unsigned char *data, int len)
{
    if (!data || len <= 0) {
        free(data);
        return NULL;
    }
    jbyteArray arr = (*env)->NewByteArray(env, len);
    if (arr)
        (*env)->SetByteArrayRegion(env, arr, 0, len, (const jbyte *)data);
    free(data);
    return arr;
}

JNIEXPORT jbyteArray JNICALL
Java_com_phoneprint_app_print_XqxEncoder_docHeader(JNIEnv *env, jclass cls)
{
    (void)cls;
    unsigned char *out = NULL;
    int len = 0;
    if (xqx_doc_header(&out, &len) != 0)
        return NULL;
    return to_array(env, out, len);
}

JNIEXPORT jbyteArray JNICALL
Java_com_phoneprint_app_print_XqxEncoder_page(JNIEnv *env, jclass cls,
                                               jbyteArray bitmap, jint width, jint height,
                                               jint res, jint paper, jint copies)
{
    (void)cls;
    if (width <= 0 || height <= 0)
        return NULL;
    jsize need = (jsize)(((width + 7) / 8) * height);
    if ((*env)->GetArrayLength(env, bitmap) < need)
        return NULL;

    jbyte *buf = (*env)->GetByteArrayElements(env, bitmap, NULL);
    if (!buf)
        return NULL;
    unsigned char *out = NULL;
    int len = 0;
    int rc = xqx_page((const unsigned char *)buf, width, height, res, res, paper, copies, &out, &len);
    (*env)->ReleaseByteArrayElements(env, bitmap, buf, JNI_ABORT);
    if (rc != 0)
        return NULL;
    return to_array(env, out, len);
}

JNIEXPORT jbyteArray JNICALL
Java_com_phoneprint_app_print_XqxEncoder_docFooter(JNIEnv *env, jclass cls)
{
    (void)cls;
    unsigned char *out = NULL;
    int len = 0;
    if (xqx_doc_footer(&out, &len) != 0)
        return NULL;
    return to_array(env, out, len);
}
