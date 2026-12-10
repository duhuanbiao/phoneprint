# 手机打印 · PhonePrint

把手机里的文件直接送到同一 Wi-Fi 下的打印机，不需要电脑中转，也不装厂商 App。

支持 PDF、Word、PPT、图片、网页和纯文本。走标准的 IPP/2.0 协议（AirPrint / Mopria 用的同一套），
2013 年以后绝大多数网络打印机都能直接用。

![首页](screenshots/01-home.png)

## 功能

- **PDF 直传**：保留矢量文字，不是转成图片再发
- **Office 原版式渲染**：docx 的样式、表格合并、多级编号、页眉页脚；pptx 的形状、主题色、表格、组合变换
- **PPT 讲义打印**：一张纸放 1/2/4/6 页幻灯片
- **打印选项**：份数、页码范围、8 种纸张、方向、缩放、黑白、单双面、质量
- **接收方式**：系统分享、其他 App 的「打开方式」、内置文件选择器，多选图片/PDF 可合并成一份
- **打印机管理**：mDNS 自动发现、CUPS 队列发现、手动添加 IP、测试页
- **RAW 9100 直连**：内置 XQX / ZJS 驱动，支持 HP LaserJet M1132/M1136 这类主机型打印机
- **兜底**：导出 PDF 交给系统打印服务

| 预览 | 选项 | 网页 |
| --- | --- | --- |
| ![](screenshots/02-pdf-preview.png) | ![](screenshots/03-options.png) | ![](screenshots/04-web.png) |

## 构建

JDK 11、Android SDK 33、Gradle 7.5。

```bash
echo "sdk.dir=/path/to/android-sdk" > local.properties
gradle assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

仓库不存放预编译的 APK。

## 其他文档

- [docs/实现说明.md](docs/实现说明.md)：IPP 协议、打印机发现、XQX 直连、排版的实现细节与实测结果
- [docs/Word打印能力.md](docs/Word打印能力.md)、[docs/PPT打印能力.md](docs/PPT打印能力.md)：Office 渲染支持范围
- [docs/HP-M1136-CUPS桥接.md](docs/HP-M1136-CUPS桥接.md)：把主机型 HP 打印机挂到路由器 CUPS 上的办法

## 不支持

- **扫描**：只做打印
- **蓝牙 / USB 打印**：可以走 Android 系统打印服务
- **云打印 / 打印机共享**
- **旧版 .doc / .xls / .ppt**：请先另存为新格式（.doc 实际能读，但版面会有偏差）

## 许可

主体 GPL-3.0，见 `LICENSE`。

`app/src/main/jni/` 下的 XQX 编码与 JBIG 压缩来自 [foo2zjs](https://github.com/OpenPrinting/foo2zjs) 和
[jbigkit](https://www.cl.cam.ac.uk/~mgk25/jbigkit/)，均为 GPL-2.0-or-later，声明见 `jni/NOTICE.md`。

`app/src/main/assets/fonts/` 里的字体（微软雅黑、宋体、黑体等）版权归各字体厂商所有，
**不在 GPL-3.0 覆盖范围内**。它们的存在只是为了让 Word/PPT 渲染尽量贴近原文。
自行分发或商用前，请先确认已获得授权，或换成思源黑体这类开源字体。
