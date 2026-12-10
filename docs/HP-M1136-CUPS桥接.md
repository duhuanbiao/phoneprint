# 让 HP LaserJet M1136 支持手机打印

## 先看结论

HP LaserJet M1136 MFP 是 **USB 2.0 单接口 + 基于主机的打印语言（host-based）**：

- 没有网口、没有 Wi-Fi，无法插网线或连无线；
- 机器里没有 PCL / PostScript 解释器（8 MB 内存），页面由电脑上的驱动渲染成位图再灌给打印机；
- 所以**任何"手机直连打印"的方案都不成立**——不是 App 没做，是打印机不接受标准页面描述语言。

能走通的只有两条路：给打印机加一个"会渲染的中间人"，或者换一台带 PCL 的机器。

| 方案 | 成本 | 稳定性 | 手机端体验 |
| --- | --- | --- | --- |
| **CUPS 桥接**（推荐） | 一台常开 Linux 小盒子，几十到几百元 | 高，驱动由 HPLIP 维护 | 和普通网络打印机一样，App 直接打 |
| Windows 电脑共享 | 0（现有电脑） | 中，需电脑常开 | 需换支持 SMB 的 App，本 App 不支持 |
| 换打印机 | 高 | 高 | 原生 IPP/AirPrint |

下面只讲第一种，因为它是唯一能让**本 App 直接可用**的方案。

## 路线一：手机直连 RAW 9100（v1.2 起支持，推荐）

M1136 属于 XQX 家族，App 内置了 XQX 编码器，可以把页面直接渲染成打印机认的位流，通过路由器的 `p910nd` 转发到 USB。

```
手机（渲染 + XQX 编码）──9100──> K3（p910nd 透传）──USB──> M1136
```

路由器不做任何转换，128 MB 内存的 K3 也扛得住。

### 1. K3 上装 p910nd

```bash
opkg update
opkg install kmod-usb-printer p910nd
```

编辑 `/etc/config/p910nd`：

```
config p910nd
        option device '/dev/usb/lp0'
        option port '0'
        option bidirectional '0'
        option enabled '1'
```

> `option port '0'` 表示监听 9100。若打印机在 `/dev/usb/lp1`，把 device 改掉。

启动并设为开机自启：

```bash
/etc/init.d/p910nd enable
/etc/init.d/p910nd start
netstat -lntp | grep 9100     # 应该能看到 LISTEN
```

### 2. 手机上添加

打开手机打印 → 右上角「+」：

| 字段 | 值 |
| --- | --- |
| 名称 | 随便，例如「书房 M1136」 |
| IP | K3 的局域网地址 |
| **RAW 9100（主机型打印机）** | **打开**（打开后端口自动变 9100，路径置灰） |

点「连接并保存」，然后打一页试试。

> 说明：这条路径生成的位流已经用 `xqxdecode` 逐页解码验证（600dpi、A4、3 页，内容与 PDF 一致），
> 编码结果与 Linux 参考实现 foo2xqx 逐字节相同；但**尚未在你的 M1136 真机上验证**。
> 第一次请先打一页测试页，确认没问题再批量打。

### 3. 出问题怎么判断

| 现象 | 原因 |
| --- | --- |
| 连接失败 | K3 的 9100 没监听，或 `p910nd` 没启动 |
| 打白纸 | 位流没被接受：确认机型在 XQX 家族内（M1132/M1136/M1120/M1005/P1005–P1008） |
| 出纸但内容是乱码 | 打印机不是 XQX 家族，或者中间又套了一层 CUPS |
| 打印一半停住 | USB 线/口不稳，或 `dmesg` 里出现 usblp 报错 |

`lsusb` 应能看到 HP 设备；`dmesg | tail` 里出现 `usblp0: USB Bidirectional printer` 说明系统识别到了。

---

## 路线二：CUPS 桥接（备选）

如果不想用手机渲染，也可以让 K3 的 CUPS 负责转换。下面是从零搭 CUPS 的完整步骤。

## 硬件

任选其一，能跑 Debian/Armbian 即可：

- 斐讯 N1 / 玩客云 / 电视盒子刷 Armbian（已有 M1136 成功案例，最便宜）
- 树莓派 Zero 2 W / 3B / 4B
- 群晖等 NAS 的 USB 口（需支持 USB 打印机共享）
- 一台常年开机的旧笔记本 / 小主机装 Debian

打印机用 USB 线接盒子，盒子接同一个 Wi-Fi/路由。

## 一、装 CUPS + HPLIP

```bash
sudo apt update
sudo apt install -y cups hplip avahi-daemon
sudo systemctl enable --now cups avahi-daemon
```

## 二、添加打印机（关键一步）

```bash
sudo hp-setup -i
```

按提示选择 **USB**，程序会列出 `HP LaserJet Professional M1136 MFP`，一路回车即可。
如果提示需要 HP 插件（hp-plugin），选择下载安装：

```bash
sudo hp-plugin -i     # 选 d 从 HP 下载
```

插件下载失败时，手动下载 `hplip-*-plugin.run` 后：

```bash
sudo hp-plugin -p /path/to/hplip-3.x.x-plugin.run
```

装完确认队列存在：

```bash
lpstat -p -d
# printer HP_LaserJet_Professional_M1136_MFP is idle.  enabled since ...
```

## 三、开放给局域网

```bash
sudo cupsctl --share-printers --remote-any
```

编辑 `/etc/cups/cupsd.conf`，确保有：

```
Listen 0.0.0.0:631

<Location />
  Order allow,deny
  Allow @LOCAL
</Location>
<Location /printers>
  Order allow,deny
  Allow @LOCAL
</Location>
```

重启：

```bash
sudo systemctl restart cups
```

浏览器打开 `http://盒子IP:631/printers/`，能看到队列就说明共享成功。

## 四、手机端添加

新版手机打印支持 **CUPS 队列自动发现**，不用再手抄队列名：

打开手机打印 → 右上角「+」：

| 字段 | 值 |
| --- | --- |
| IP | 路由器的局域网 IP，例如 `192.168.1.1` |
| 端口 | `631` |
| 路径 | 保持 `/ipp/print` 即可 |
| IPPS | 关闭 |

点「连接并保存」。App 会先试常见路径，发现这是 CUPS 后自动列出所有队列，弹窗让你选：

```
选择打印队列
  HP_LaserJet_Professional_M1136_MFP · HP LaserJet Professional M1136 MFP
  PDF · CUPS-PDF virtual printer
```

选中 M1136 那一条，App 会记录 `/printers/HP_LaserJet_Professional_M1136_MFP` 并读回型号、状态。

> 队列名以 `lpstat -p` 输出为准。如果自动发现没弹窗，可以手动把路径填成 `/printers/<队列名>`。

## 五、OpenWrt / K3 上的 CUPS

K3（mipsel、128 MB 内存）跑 CUPS 是可行的，但有几个坑：

1. **必须装 PDF 转换链**。iPhone/Android 传的是 PDF，CUPS 需要用 `cups-filters` + `ghostscript` 转成 M1136 能吃的位图流：
   ```bash
   opkg update
   opkg install cups cups-filters ghostscript
   ```
   缺这一步的典型症状：App 显示"已发送"，但 `lpstat -o` 里任务立刻停住，日志报 `filter failed`。

2. **内存紧**。K3 只有 128 MB，A4 600dpi 一页位图约 4 MB，连续多页容易 OOM。建议在 App 里把质量设为「草稿」，单次不超过 5 页。

3. **CUPS 默认只允许本机**。确认 `/etc/cups/cupsd.conf` 里有 `Allow @LOCAL`，否则手机连上会返回 401/403。

4. **没有 avahi 也能用**。自动发现走的是 CUPS 的 IPP 接口，不依赖 mDNS 广播，所以 OpenWrt 不用装 avahi。

排查命令：

```bash
lpstat -p -d          # 队列是否存在
lpstat -o             # 有没有卡住的任务
tail -n 50 /var/log/cups/error_log
```

## 六、验证与排查

| 现象 | 处理 |
| --- | --- |
| `hp-setup` 找不到设备 | `lsusb` 看有没有 HP 设备；换 USB 口/线；`sudo systemctl restart cups` |
| 打印任务一直 paused | `lpstat -o` 看任务；`cancel -a` 清空后重试 |
| 出白纸 / 乱码 | 队列的驱动选错，删除队列重新 `hp-setup` |
| 手机连不上 631 | 路由器开了 AP 隔离；或防火墙 `sudo ufw allow 631/tcp` |
| 打印很慢 | 盒子性能弱 + 600dpi 位图，属正常；可把 App 里质量设为「草稿」 |

日志在 `/var/log/cups/error_log`。

## 关于双面与彩色

M1136 是黑白机、无双面硬件。App 里的「双面打印」对它无效，「黑白打印」也无所谓——不影响出纸。
