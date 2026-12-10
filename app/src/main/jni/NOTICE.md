# 第三方代码说明

本目录下的 C 代码用于生成 HP 主机型打印机（XQX 家族）的位流，来源与许可如下：

| 文件 | 来源 | 许可 |
| --- | --- | --- |
| `jbig.c` `jbig.h` `jbig_ar.c` `jbig_ar.h` | jbigkit — Markus Kuhn | GPL-2.0 |
| `xqx.h` | foo2zjs — Rick Richardson | GPL-2.0 |
| `xqx_encode.c` | 基于 foo2zjs `foo2xqx.c` 的页结构改写，去掉文件/全局选项，改为内存缓冲 | GPL-2.0 |
| `xqx_jni.c` | 本项目 | 随项目 |

`COPYING` 为 GPL-2.0 全文。

修改说明：`xqx_encode.c` 保留 foo2xqx 的文档头、页面项、平面切块（BIH 20 字节 + 64 KB 数据块）与 JBIG 参数，
去掉 PJL 的密度/省墨可变项、双面与彩色平面逻辑，宽度补齐规则保持 `(w + 127) & ~127` 不变。
在相同输入下，输出与 `foo2xqx -r600x600 -p9` 的结果去掉 PJL 时间戳后逐字节一致。

若要对外分发包含本目录代码的 APK，请遵守 GPL-2.0：随包提供对应源码，并保留版权声明。
