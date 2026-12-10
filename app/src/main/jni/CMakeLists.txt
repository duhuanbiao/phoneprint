cmake_minimum_required(VERSION 3.18)
project(xqx C)

add_library(xqx SHARED
        xqx_encode.c
        xqx_jni.c
        zjs_encode.c
        zjs_jni.c
        jbig.c
        jbig_ar.c)

target_compile_options(xqx PRIVATE -O2 -fvisibility=hidden)
