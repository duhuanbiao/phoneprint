# PPT（.pptx）打印能力说明

幻灯片按**原版式**渲染后打印，不再只抽文字。

## 快速结论

| 项目 | 结果 |
| --- | --- |
| 版式还原 | 形状位置、尺寸、旋转、翻转、组合变换 |
| 文字 | 位置误差 ≤ 0.8pt，字号完全一致，行距按 PowerPoint 的 1.2em 规则 |
| 断行 | 与 PowerPoint 一致（不压缩标点、无避头尾、汉字与西文不加间距） |
| 配色 | 主题色（`schemeClr` + lumMod/lumOff/shade/tint）、纯色、线性渐变 |
| 表格 | 列宽、行高、单元格合并（gridSpan/vMerge）、边框、内边距、锚点、隔行底色 |
| 图片 | `blipFill` 的 `srcRect` 裁剪、等比缩放 |
| 讲义 | 每张纸放 1/2/4/6 页（打印选项里可选） |
| 体积 | A4 单页约 1.5–4 MB（Android PdfDocument 不做 CJK 字体子集化，见下） |

## 已支持

| 类别 | 内容 |
| --- | --- |
| 继承链 | slide → slideLayout → slideMaster：占位符位置、默认字号/字体/颜色、项目符号、背景 |
| 主题 | `clrScheme` 十二色槽、`fontScheme` 的 major/minor（含 `script="Hans"` 的中文字体）、`+mn-ea` / `+mj-lt` 引用展开 |
| 背景 | `bgPr` 纯色、渐变（`gsLst` 首尾色标 + `lin/@ang`）、`bgRef` 主题引用兜底 |
| 预设形状 | rect / roundRect / ellipse / triangle / rtTriangle / diamond / parallelogram / trapezoid / pentagon–dodecagon / star4–32 / 四种箭头 / plus / heart / line |
| 自定义几何 | `custGeom` 的 moveTo / lnTo / cubicBezTo / quadBezTo / close，按 `path/@w @h` 归一化 |
| 调整值 | `avLst` 的 `gd fmla="val N"`（圆角半径、箭头头长、平行四边形倾角等） |
| 填充 | 纯色、渐变、`noFill`（透明形状）、`pattFill`/`blipFill` 按无填充处理 |
| 线条 | 宽度（`@w` 以 1/100 磅计）、颜色、`prstDash`（实线/虚线/点线）、`noFill` |
| 文字 | 多 run 混排、字号、颜色、粗体、斜体、下划线、删除线、上标下标、字符间距 |
| 段落 | 左/中/右/两端对齐、`marL` 左缩进、`indent` 悬挂缩进、`spcBef`/`spcAft`、`lnSpc` 倍数与固定值 |
| 项目符号 | `buChar`、`buAutoNum`（arabicPeriod / arabicParenR / romanUcPeriod / alphaLcPeriod 等）、`buClr`、按 `lvl` 自动分级缩进 |
| 文本锚点 | `anchor` 上/中/下，`lIns/tIns/rIns/bIns` 内边距，`wrap` 开关 |
| 表格 | `tblGrid` 列宽、`tr/@h` 行高、`gridSpan`、`vMerge`、`tcPr` 四边边框与填充、`marL/R/T/B`、`anchor` |
| 图片 | `blip r:embed` → `ppt/media/*`，`srcRect` 裁剪比例，旋转与翻转 |
| 组合 | `grpSp` 的 `chOff/chExt → off/ext` 映射，子节点递归变换，组合内字号同步缩放 |
| 连接线 | `cxnSp`，按 `xfrm` 的 flip 决定走向 |

## 不支持（会明显看出差异）

- **SmartArt / 图表 / OLE 对象**：`graphicFrame` 里只有 `tbl` 被解析，其余跳过
- **艺术字、3D 效果、阴影、发光、柔化边缘**：`effectLst` 全部忽略
- **动画与切换**：打印无关
- **文本框自动缩放**：`normAutofit` 的按比例缩字号（`fontScale`）不处理
- **文字竖排**（`vert="eaVert"` / `vert270`）：按横排绘制
- **图片重新着色**（`duotone` / `grayscl`）、图片效果（`alphaModFix` 等）
- **公式**（OMML）、**批注**、**备注页**（备注内容不打印）

## 关键实现细节（改动时务必保留）

### 1. 单倍行距恒为 1.2 em，与字体无关

实测 4 种字体 × 12 个字号（固定框高、anchor=top、单行），从 PowerPoint 导出的 PDF 里读基线：

```
baseline − 框顶 = 上内边距 + 行高 − descent × 字号
                = 3.6 + 1.2 × 字号 − descent × 字号
```

三组字体残差：微软雅黑 +0.2~+0.4、宋体 −0.3、等线 −0.3~−0.5，均在 0.55pt 内。
**注意不要用「字形垂直居中」模型**：那样宋体会偏 −2.4pt、雅黑偏 −3.1pt
（宋体 descender 只有 0.14em，居中会把基线压下去）。

### 2. 断行规则比 Word 简单得多

| 规则 | Word | PowerPoint |
| --- | --- | --- |
| 全角标点压缩 | 可压到 0.43em | **不压缩**，恒 1em |
| 避头尾 | 有（标点不进行首） | **没有**，逗号可以出现在行首 |
| 汉字与西文间距 | 自动加 1/4 em | **不加** |
| 悬挂标点 | 行末标点可悬挂 | 无 |

所以 `PptTextLayout` 只做「按测量宽度贪心装填 + 可选两端对齐」。

### 3. 缩进的三个陷阱

- `marL` 与 `indent` 是**独立属性**，不能互相替代；`indent` 为负表示悬挂
- 只写 `indent="-285750"` 不写 `marL` 时，PowerPoint 把 `marL` 也置为 `|indent|`
- 多级大纲（`lvl`）的额外缩进按级递增，实测一级 22.5、二级 36、三级 72

### 4. 内边距默认值分两类

| 形状类型 | lIns / rIns | tIns / bIns |
| --- | --- | --- |
| 文本框（`txBox="1"`） | 7.2 | 3.6 |
| 自动形状（`prstGeom`） | **12.6** | 4.8 |
| 表格单元格 | 7.2（或 `tcPr/@marL`） | 3.6（或 `tcPr/@marT`） |

混用会让形状里的文字整体偏左半个字（实测差 5.4pt）。

### 5. 垂直锚点的默认值不同

- 文本框、表格单元格：默认**顶对齐**
- 自动形状：默认**居中**

统一按顶对齐会让形状里的字上移半个高度（实测菱形/三角形偏 30pt）。

### 6. Android PdfDocument 的三个坑（实测）

| 现象 | 原因 | 处理 |
| --- | --- | --- |
| 整行中文变乱码 | 用**非整数**字号（如 11.4pt）会退化成 **Type3 位图字体** | 字号一律 `Math.round` |
| 中文乱 + 体积 6.6MB | **逐字** `drawText` 让每个字符建一个字体子集 | 同一行按样式合并成整串再画 |
| 表格中文全乱 | `resolveFonts` 只遍历 `n.texts`，漏了表格单元格 | 表格的每个 cell 都要解析字体 |
| 体积翻倍 | 同时嵌 msyh 与 msyhbd 两套雅黑 | 粗体走合成粗体，只嵌一套（6.3MB → 3.9MB） |

**注意**：Android PdfDocument 不做 CJK 字体子集化，A4 单页写满文字约 1.5–4MB。
这是平台限制，docx 渲染也一样（`.worktmp/z_notice.pdf` 2.2MB）。

### 7. 关于「Type3 / 乱码」到底影不影响打印

实测结论（用 `PdfRenderer` + `RENDER_MODE_FOR_PRINT` 在 240dpi 渲染，
这与系统打印服务 BIPS/Mopria 用的渲染器相同）：

| 问题 | 影响打印？ | 影响复制/搜索？ | 影响体积？ |
| --- | --- | --- | --- |
| 非整数字号 → Type3 | **不影响**，Type3 是合法矢量字形程序，渲染器不依赖字体文件 | 是（ToUnicode 弱） | 否 |
| 逐字 drawText | **不影响** | 是（文本层被拆碎） | **是**（每字一个字体子集） |
| 字体全量嵌入 | 否 | 否 | **是**（主要来源） |

坏版与好版的打印渲染结果**像素级一致**（ink=14.32%、dark=1.26%）。
所以这两项修复的价值是「体积从 6.6MB 降到 3.9MB」+「文本可复制可搜索」，
不是「印出来能看清」。

**判断 PDF 能否正常打印的唯一可靠办法**：用打印渲染器在 240dpi 渲染后看 PNG，
不要只看 `get_text` 提取结果或低 dpi 预览截图——后者会把「文本层问题」
误判成「视觉乱码」。

## 复现与对拍方法

`.worktmp/ppt/` 下是完整的对照链路：

```bash
# 1) 用 PowerPoint COM 生成真实样本 + 导出 PDF 作基准
python .worktmp/ppt/make_ppt.py          # title/bullets/table/shapes/picture/mixed/four3

# 2) 行距/基线标定（改动行高公式前先跑这个）
python .worktmp/ppt/make_metric6.py      # 12 字号 × 3 字体，固定框高
python .worktmp/ppt/truth.py             # 导出逐行 bbox 与字号到 truth_ppt.json

# 3) 真机渲染并与基准逐行对比（需要 DevRender Activity，见下）
python .worktmp/ppt/verify.py mixed
```

`verify.py` 的对齐方式：按「适合纸张」算出 scale 与居中偏移，把 App PDF 的坐标
换算回 PPT 坐标再比，因此不受纸张与边距影响。判定阈值：dx/dy < 1.2pt 记为 OK。

**不要手搓 OOXML 当样本**——PowerPoint 会判为损坏；必须让 PowerPoint 自己写文件。

## 已知差异

- `table.pptx` 的 6 处偏差来自 PyMuPDF 把「空压机 A」拆成两段文本，实际位置差 0.37pt
- `shapes.pptx` 的 39.65pt「偏差」是样本本身把菱形标签写在了等腰三角形上，不是渲染问题
- `picture.pptx` / `title.pptx` 的最大位移 0.08pt，`four3.pptx` 0.00pt

## 归档的验证脚本

`tools/ppt/` 下保留了三支脚本（其余临时产物在 `.worktmp/ppt/`，不进版本库）：

| 脚本 | 作用 |
| --- | --- |
| `make_ppt.py` | 用 PowerPoint COM 生成 7 份真实样本并导出 PDF 基准 |
| `make_metric6.py` | 行距/基线标定样本：12 字号 × 3 字体，固定框高、anchor=top |
| `truth.py` | 从基准 PDF 提取逐行文本 + bbox + 字号，输出 `truth_ppt.json` |
