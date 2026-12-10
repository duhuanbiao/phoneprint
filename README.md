# 手机打印 · PhonePrint

把手机里的文件直接送到同一 Wi-Fi 下的打印机：PDF、Word、Excel、PPT、图片、网页、纯文本都能打。
不需要电脑中转，不依赖厂商 App。

这是一个原生 Android 工程（Java，零第三方依赖），核心是一条手写的 **IPP/2.0 打印协议栈**：
mDNS 发现打印机 → 查询能力 → 本地排版成 A4 PDF → IPP `Print-Job` 直传。

![首页](screenshots/01-home.png)

## 先说清楚：和 PrintHand 的关系

你给的 APK 是 PrintHand 14.9.2。拆包后它的能力大致是：

| 模块 | PrintHand 的做法 |
| --- | --- |
| 打印机驱动 | 内置 `drv_gutenprint.dat` / `drv_hplip.dat` / `drv_splix.dat` / `drv_escpr.dat`，把文档转成各品牌私有语言（PCL、ESC/P-R、SPL…） |
| 连接方式 | Wi-Fi（IPP / LPD / JetDirect / BJNP / SMB）、蓝牙 SPP、USB OTG、Wi-Fi Direct |
| 内容来源 | 文件、图片、网页、邮件、联系人、通话记录、日历、剪贴板 |
| 扫描 | 基于 SANE 的扫描库，支持 ADF 双面 |
| 商业模块 | Premium 内购、云打印、打印机共享 |

**它那几套驱动库是十几年积累的 C 代码（Gutenprint 本身就是几十万行），无法在这里复刻。**
所以这个工程换了条更现代的路：**用 IPP 直传 PDF**（AirPrint / Mopria 的标准做法），
覆盖 2013 年之后绝大多数网络打印机；实在不支持 PDF 的机器，一键转交 Android 系统打印框架（调用 Mopria / 厂商插件）兜底。

对应关系：

| 能力 | PrintHand | 本工程 |
| --- | --- | --- |
| PDF 打印 | ✅ | ✅ PDF 直传，保留矢量文字 |
| 图片 / 文本 / 网页 | ✅ | ✅ |
| Word (.docx) | ✅ 原版式 | 样式/段落/表格/图片/编号/页眉页脚（见 docs/Word打印能力.md） |
| Word (.doc) | ✅ 接近原版式 | 基于 Apache POI HWPF：字符样式、缩进、段间距、行距、分页、图片、编号、表格（含横/纵向合并）、页眉页脚与页码 |
| Excel | ✅ 内容重排 | 取首张工作表，等宽列 + 表头重复 |
| PPT (.pptx) | ✅ **原版式** | 形状/文字/表格/图片/组合/主题色/项目符号，逐行误差 ≤0.8pt（见 docs/PPT打印能力.md） |
| 纸张 / 方向 / 缩放 / 份数 / 页码 | ✅ | ✅ |
| 黑白 / 双面 / 质量 | ✅ | ✅ 作为 IPP 参数下发 |
| 自动发现打印机 | ✅ | ✅ mDNS + 网段扫描 |
| 手动 IP 添加 | ✅ | ✅ 支持 IPP / IPPS、自定义路径 |
| 打印到 PDF | ✅ | ✅ 保存到「下载/PhonePrint」 |
| 蓝牙 / USB / 并口打印 | ✅ | ❌ 走系统打印服务 |
| 扫描 | ✅ | ❌ |
| 云打印 / 打印机共享 | ✅ | ❌ |
| 旧版 .doc/.xls/.ppt | ✅ | ❌ 提示另存为新格式 |

如果你要的是"把 APK 原样复制一份"——那不可能，也不合法；如果你要的是"手机上能真正打印东西的同类应用"，这个工程就是。

## 功能

- **PPT 讲义打印**：一张纸放 1/2/4/6 页幻灯片，省纸

- **接收一切**：系统分享、其他 App 的「打开方式」、内置文件选择器；支持多选图片/PDF 合并成一份文档
- **预览**：逐页渲染、双指缩放、双击放大、翻页、跳页，预览与最终 PDF 完全同源
- **打印选项**：份数（1–99）、页码范围（`1-3,5`）、8 种纸张、方向（自动/纵/横）、缩放（适合纸张/实际大小/10–200%）、黑白、单双面、草稿/标准/高质量
- **打印机管理**：自动发现（`_ipp._tcp` / `_ipps._tcp` + `/24` 网段 631 探测）、**CUPS 队列自动发现**、手动添加、在线状态、能力集、测试页、删除
- **RAW 9100 直连**：内置 **XQX / ZJS 双驱动**（jbigkit + foo2xqx/foo2zjs 编码逻辑），手机端把页面渲染成 600dpi 位图直接推给 9100，支持 HP LaserJet M1132/M1136、M1120、P1005–P1008 这类"基于主机"的机型，路由器只需跑 `p910nd` 转发
- **记录**：最近打印、成功/失败原因、清空
- **兜底**：导出 PDF、交给系统打印服务

| 预览 | 选项 | 网页 |
| --- | --- | --- |
| ![](screenshots/02-pdf-preview.png) | ![](screenshots/03-options.png) | ![](screenshots/04-web.png) |

## 构建

环境：JDK 11、Android SDK Platform 33、Build-Tools 33+、Gradle 7.5。

```bash
# 指向本机 SDK
echo "sdk.dir=/path/to/android-sdk" > local.properties

gradle assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

仓库不存放预编译的 APK，请从源码构建。

## 代码结构

```
app/src/main/java/com/printpocket/app/
├── MainActivity.java              入口：分享接收、文件选择、快捷入口
├── ui/
│   ├── PreviewActivity.java       统一预览 + 打印调度 + 导出
│   ├── PrinterActivity.java       发现 / 选择 / 手动添加 / 测试页
│   ├── OptionsDialog.java         打印参数面板
│   ├── HistoryActivity.java       打印记录
│   └── SettingsActivity.java      默认参数
├── core/
│   ├── PrintDoc.java              文档抽象（页数、页尺寸、绘制）
│   ├── PdfComposer.java           页面几何、旋转、缩放、PDF 生成
│   ├── PaperSize.java             纸张表（含 IPP media 名）
│   ├── PrintSettings.java         参数与页码范围解析
│   └── source/
│       ├── PdfSource.java         PdfRenderer 光栅化
│       ├── ImageSource.java       图片逐页
│       ├── TextSource.java        文本排版 + 自动分页
│       ├── GridSource.java        表格
│       ├── CompositeSource.java   多文件合并
│       ├── OfficeParser.java      docx / xlsx 内容提取（zip + XML）
│       ├── PptxDoc.java           PPT 版式渲染入口
│       └── pptx/                  PPT 渲染器（XNode / SlideParser / SlideNode / PptTextLayout）
│       └── SourceLoader.java      MIME/魔数识别、编码嗅探
├── print/
│   ├── IppClient.java             IPP 编解码 + Print-Job + 能力查询
│   ├── Discovery.java             NsdManager + 网段扫描
│   ├── PrintTask.java             排版 → 发送 → 落库
│   ├── HtmlToPdf.java             离屏 WebView → PDF
│   ├── PdfExport.java             导出到下载目录
│   ├── SystemPrint.java           系统打印兜底
│   ├── XqxPrintJob.java           RAW 9100：渲染 1bpp → XQX → socket
│   ├── XqxEncoder.java            JNI 封装（libxqx.so）
│   ├── Printer.java / PrinterStore.java
│   └── PrintJobRecord.java
├── jni/                           C 层：XQX 编码 + jbigkit（GPL-2.0）
└── util/                          Bg、Ui、Prefs、MaxHeightScrollView
```

## 实现要点

**IPP 协议**（`IppClient`）
请求按规范编码：版本 1.1、operation-id、request-id，然后是 operation attributes（charset / language / printer-uri / job-name / document-format），
job attributes（copies、media、sides、print-color-mode、print-scaling、orientation-requested、printer-resolution），`0x03` 结束后直接追加 PDF 字节。
响应按 tag 解析整数、枚举、resolution、range 和字符串；状态码映射成中文提示（如 `0x0403` → 打印机不支持该文件格式）。

能力感知：先 `Get-Printer-Attributes` 拿到 `document-format-supported` / `media-supported` / `sides-supported` / `print-color-mode-supported`，
下发参数前逐项过滤，避免老打印机因为不认识的属性直接拒绝任务。不支持 `application/pdf` 的机器会明确提示改用系统打印。

**发现**：mDNS 订阅 IPP 服务，TXT 记录里取 `ty`（型号）、`rp`（资源路径）、`note`（位置）；
同时用 24 线程扫当前 `/24` 网段的 631 端口，命中的再用 IPP 探测确认。两条路结果按 `host:port` 去重。

**CUPS 支持**：手动添加时如果直连路径返回 404，会调用 `CUPS-Get-Printers`（0x4001）拉取服务器上的队列列表，
让用户选一个，再按 `/printers/<队列名>` 保存——这样把 HP M1136 这类"USB + host-based"打印机挂到路由器 CUPS 上之后，手机端不用手抄队列名。
详见 [docs/HP-M1136-CUPS桥接.md](docs/HP-M1136-CUPS桥接.md)。

**XQX 直连（RAW 9100）**：主机型打印机（M1132/M1136 等）不认 PDF/PCL，必须由客户端渲染并编码。
`jni/xqx_encode.c` 复刻了 foo2xqx 的页结构（PJL → `,XQX` → START_DOC → START_PAGE → JBIG 平面 → END_PAGE → END_DOC），
JBIG 压缩直接复用 jbigkit；位图宽度按 foo2xqx 的规则补齐到 128 的倍数。
`XqxPrintJob` 用 `PdfComposer.drawContent` 把每页画到 600 dpi 的 ARGB 位图上，阈值化成 1bpp，再交给 JNI 编码，写入 9100 端口。
内存不够时自动降级到 450/300 dpi。

**排版**（`PdfComposer`）
页面几何由纸张、方向、边距算出；缩放支持适合纸张/实际大小/百分比；强制横向时，固定版式内容（PDF/图片）旋转 90°，
可重排内容（文本/表格）则按新宽度重新分页，不会出现"侧着读"的文字。
份数在生成 PDF 时复制页面（≤300 页），超出则交给 IPP `copies`，避免巨型文件。

**来源转换**
PDF → `PdfRenderer` 按目标 DPI 光栅化；图片 → 采样解码后居中放置；
文本 → `StaticLayout` 逐行排版并按行跨页拆分；表格 → 等宽列 + 表头重复；
Office → 直接读 zip 里的 XML（`word/document.xml`、`xl/worksheets/sheetN.xml`、`ppt/slides/slideN.xml`）；
网页 → 离屏 WebView 按 1240px 宽排版，读 `scrollHeight` 后逐页切片，样式（背景色、表格、卡片）完整保留。

## 实测记录

在 Android 13（API 33）模拟器 + 自建 IPP 打印机模拟器（`tools/ipp_server.py`）上跑通全链路：

| 用例 | 结果 |
| --- | --- |
| 3 页 PDF → 打印 | 服务端收到 643 KB PDF，3 页，MediaBox `595×842` |
| 横向 + 黑白 + 2 份 | 收到 `842×595`、2 页，`color=monochrome`、`scaling=fit`、`media=iso_a4_210x297mm` |
| 页码范围 `2-3` | 收到 2 页；预览自动跳到第 2 页并显示「第 2-3 页」 |
| 图片（BMP 800×600） | 按比例居中在 A4，无变形 |
| Word（含标题/列表/表格） | 标题分级、列表符号、表格按行拼接 |
| 网页（CSS 卡片 + 表格） | 样式完整，自动分 2 页 |
| 系统打印兜底 | Android 打印对话框正常打开并预览 3/3 页 |
| 导出 PDF | 写入 `下载/PhonePrint/composed.pdf` |
| **XQX 编码器** | 与 foo2xqx 参考输出**逐字节一致**（1136 字节，去掉 PJL 时间戳后完全相同） |
| **RAW 9100 直连** | 模拟器打印 3 页 PDF → 抓包 71,838 字节 → `xqxdecode` 解回 3 页 4992×7017，页面内容/边距/缩放正确 |
| **Word 渲染** | 自造 3 份 docx（合同/表格+图片/多级编号）：标题居中、首行缩进、1.5 倍行距、加粗与颜色、右对齐落款、段前分页、表格横纵合并与边框、内联图片居中、三级编号均正确 |

自己复现：

```bash
python tools/ipp_server.py 8631        # 电脑上起一个假打印机，收到的 PDF 存在 received/
adb reverse tcp:8631 tcp:8631          # 让手机通过 127.0.0.1:8631 访问电脑
# App 里「+」→ 127.0.0.1，端口 8631，路径 /ipp/print
```

`tools/make_assets.py` 可以生成测试用的 BMP / DOCX / HTML；`tools/ipp_probe.py` 用来单独校验 IPP 响应。

## 已知限制

- IPP 路径要求打印机支持 IPP（绝大多数 Wi-Fi / 有线网络打印机都支持；仅支持 USB 或私有 GDI 的老机器需要走系统打印或 RAW 路线）
- RAW 9100 目前只实现了 **XQX 驱动**（HP LaserJet M1132/M1136、M1120、P1005–P1008、M1005 等），其他语言（PCL/PS/ZJS）未做
- 手机与打印机需在同一网段；跨网段/VLAN 发现不到时手动填 IP
- Word 支持样式继承、段落属性、表格合并、内联图片与多级编号；页眉页脚、文本框、艺术字、浮动环绕暂不支持，详见 docs/Word打印能力.md
- PPT 支持形状版式、主题色、表格、图片、组合变换与项目符号；SmartArt、图表、艺术字、阴影/3D 效果、竖排文字暂不支持，详见 docs/PPT打印能力.md
- Excel 仍只提取内容（首张工作表），复杂版式不会原样还原
- 大文档按 240 dpi 光栅化，内存占用随页数增长；建议超大文档分批打印
- IPPS 使用自签名证书时放宽了校验（仅限局域网直连场景）

## 许可

本项目整体以 **GPL-3.0** 发布（见 `LICENSE`）。

- `app/src/main/jni/` 下的 XQX 编码与 JBIG 压缩来自 **foo2zjs（Rick Richardson）** 与 **jbigkit（Markus Kuhn）**，
  均为 GPL-2.0-or-later，允许整体以 GPL-3.0 分发；对应源码已随工程提供，声明见 `jni/NOTICE.md`。
- 对外分发 APK 时，需按 GPL-3.0 提供完整对应源码，并在应用内保留许可与源码入口（设置 → 开源许可与隐私）。
- PrintHand 是 Dynamix Software 的商业产品，本项目没有使用其任何代码或资源。

### 第三方字体

`app/src/main/assets/fonts/` 下的字体（微软雅黑、宋体、黑体、楷体、仿宋、等线）
版权归各字体厂商所有，**不在本项目的 GPL-3.0 授权范围内**。

它们的存在只为让 Word/PPT 渲染时的字体替换尽量贴近原文。若要自行分发或商用，
请先确认你已获得相应字体授权，或将其替换为可自由分发的开源字体
（如思源黑体 / Source Han Sans、思源宋体 / Source Han Serif）。
