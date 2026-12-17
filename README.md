# 局域网打印助手 · LAN Print Assistant

**简体中文** · [English](README.en.md) · [最新版本](https://github.com/NNNNNNAAAAAA/lan-print-assistant/releases/latest) · [MIT 许可证](LICENSE)

用安卓手机在局域网内预览和打印 Word、Excel、PPT、PDF、Markdown、表格、文本和照片。Office 文档在手机上排版，无需 NAS、WPS 或云端转换。

**本项目的应用代码由 OpenAI Codex 编写。** 遇到 Bug，欢迎把源码下载到本地，[用自己习惯的 AI 编程工具动手修一修](#用-ai-修复-bug)。也欢迎分享修复，帮助使用相同打印机的人。

## 下载与安装

适用于 Android 8.0 及以上的 ARM 手机。0.6.1 的应用界面为简体中文。两个安装包功能相同，选一个即可。

| 安装包 | 大小 | 适用设备 |
| --- | ---: | --- |
| [下载 ARM64 版](https://github.com/NNNNNNAAAAAA/lan-print-assistant/releases/download/v0.6.1/LAN-Print-Assistant-0.6.1-arm64.apk) | 76.6 MiB | 大多数新款安卓手机，推荐优先选择 |
| [下载 ARM 通用版](https://github.com/NNNNNNAAAAAA/lan-print-assistant/releases/download/v0.6.1/LAN-Print-Assistant-0.6.1-mobile.apk) | 139.2 MiB | 支持 32 位和 64 位 ARM，不确定时选这个 |

包名为 `cn.lanprint.assistant`。升级前请先完成正在进行的打印任务。[发布页](https://github.com/NNNNNNAAAAAA/lan-print-assistant/releases/tag/v0.6.1)列出了两个文件的 SHA-256 校验值。

## 第一次打印

1. 将手机连接到打印机所在的网络。点“管理打印机”查看自动发现的设备，核对型号、地址和队列后选择。也可以在预览后点“使用系统打印”，在 Android 系统界面中选择打印服务。
2. 点“选择手机文件”，或从微信、文件管理器、相册等应用分享文件到助手。
3. 检查预览，必要时跳转页码或全屏放大。Office 字体、图形、分页和 Excel 打印区域可能与电脑端不同。排版异常时可改用原应用生成的 PDF。
4. 勾选“已检查预览，确认排版和打印范围”。首次建议在页码框输入 `1`，选择单面、1 份。核对设备、纸张和颜色后点“确认并打印”。可输入 `1,3-5` 选页，留空打印全部。
5. 查看“任务”里的提交结果并核对纸张。设备接收任务后可能还在排队。断线或回执异常时不会自动重打，已发出的内容可能仍会打印。

## 支持的内容

| 文件 | 说明 |
| --- | --- |
| Word、Excel、PowerPoint | DOC、DOCX、XLS、XLSX、PPT、PPTX，内置 LibreOfficeKit |
| PDF | 逐页预览、放大和选页。部分打印路径会重新渲染为图片 |
| Markdown | MD、Markdown 文件和以 Markdown 类型分享的文字。A4 分页，支持标题、列表、引用、表格、代码块及换行。请检查过宽表格，图片请单独导入 |
| 文本和源码 | TXT、LOG、INI、JSON、XML、YAML、常见源代码、分享的文字等。HTML 按源码打印。自动换行分页 |
| CSV、TSV | 逗号或制表符分隔，第一行作为表头重复打印。保留前导零和带引号的换行，公式按原文打印。宽表会按列拆页 |
| RTF、TIFF | RTF 富文本和单页或多页 TIF、TIFF，请单独导入并确认页数 |
| 照片 | JPEG、JFIF、PNG、WebP、BMP、GIF。HEIC、HEIF 和 AVIF 取决于系统解码能力。动画仅打印首帧 |
| 二维 DXF（试验） | 仅供看图，不能保证比例。线型、边框、图层和标注可能缺失。暂不支持 DWG，工程出图请使用 CAD 导出的 PDF 并核对成品尺寸 |

**照片排版**　从文件选择器长按多选，或从相册分享最多 12 张照片。点“裁剪、旋转与拼版”，用上张、下张逐张调整，拖动四角裁剪，拖动框内移动。每页可排 1、2、4、6 或 9 张。完整显示会保留空白，裁剪铺满会截掉边缘，两者都保持比例并保留纸边。点“应用并预览”后重新核对页码。原图保持不变。

每次选择一份文档或一组照片，合计不超过 100 MiB。纯文本、Markdown、CSV 和 TSV 各限 2 MiB，支持 UTF-8、带 BOM 的 UTF-16 和 GB18030。纯文本及 CSV、TSV 最多 500 页。分隔表格最多 1 万行、128 列、5 万个单元格，过高的行请拆分。DXF 限 20 MiB。暂不支持加密文件。

## 打印机和连接方式

| 连接 | 适用范围 |
| --- | --- |
| IPP / IPPS | 读取型号、文档格式、纸张、彩色和双面能力。根据设备声明选用 PDF、PWG Raster、Apple Raster、PostScript、PCL 或单页 JPEG。IPPS 默认校验证书和主机名，也可单独信任核实过的局域网打印机证书 |
| RAW 或 LPD | 支持灰度 PostScript、PCL 5 和 PCL 6 / XL。请从设备配置页确认打印语言和 LPD 队列名。仅端口可达无法证明语言兼容 |
| Android 系统打印 | 使用内置或厂商打印服务。应用只传递选中的页面，在系统界面重新选择目标、份数和单双面。系统任务状态由相应服务管理 |

- 前台搜索使用 DNS-SD 广播的 `_ipp._tcp`、`_ipps._tcp`、`_pdl-datastream._tcp` 和 `_printer._tcp`，查询 IPP 能力时不发送文档。访客 Wi-Fi、网络隔离和关闭广播会影响发现。
- 设备搜不到时，在“手动添加”输入 IP、主机名或完整的 `ipp://printer.local/ipp/print`。手动设置 RAW 和 LPD 时，请先核对厂商说明。
- 单面、双面和彩色取决于设备和所选协议。光栅输出支持常见的对称分辨率，最高 600 dpi，单次输出文件限制 512 MiB。打印机专用格式、登录认证或不兼容的纸张请使用系统打印。
- “设置 → 打印偏好与超时”可设置默认纸张、亮屏和结果提示，调整搜索、连接、IPP 查询和发送超时，或为光栅任务选择更小分块。
- 使用 HP LaserJet 1320N 时，可在“设置 → HP 1320N 专用连接”填写本机所在网络中的打印机地址和 RAW 端口（默认 `9100`）。“保存并测试连接”只测试端口，不会出纸。这个地址也供“局域网打印助手（HP）”系统打印服务使用。选择其他直连设备不会改变专用连接。

## 打印匹配纸张的测试页

在“打印”或“设置”的当前打印机卡片点 **打印测试页**。无需导入文件，已打开的文档会保留。预览后点“确认打印 1 张”才会发给直连设备，固定单面 1 份，独立于文档页码和份数。可在“任务”中核对结果。

- **普通打印机** 选择可用的 A4、A5、A3、Letter、Legal 或 4×6 英寸纸型。预览以当前纸张或默认纸张为起点。检查距纸边 10 mm 的边框、中心十字、文字、刻度尺和灰阶或彩色色块。4×6 英寸使用 50 mm 测试尺，其他纸型为 100 mm。若 IPP 没有公布纸型，请核对设备默认纸张。
- **蓝牙标签机** 先保存“自定义标签尺寸”。按当前设备的宽、高、边距和间隙生成一张黑白测试标签，按装纸方向输出。刻度间隔 1 mm，长刻度间隔 5 mm。可印区过小时只保留边框和中心十字。
- **系统打印** 在“设置 → 用系统打印测试页”进入，未选直连设备时也可以直接点“打印测试页”。更改系统纸型会重新排版。请在系统中复核目标、份数和缩放，实际输出可能受驱动和打印机设置影响。

## 芯烨蓝牙标签打印

1. 在安卓蓝牙设置中配对打印机。需要经典蓝牙 SPP。XP-420B 须为选配蓝牙的版本，XP-P326B 请设为 TSPL 标签模式。仅有 BLE 的设备暂不支持。
2. 打开“管理打印机 → 添加蓝牙标签机”。Android 12 及以上按提示允许“附近的设备”。选择已配对的地址，点选型号。应用不扫描周围设备，不申请定位权限。选中的地址和尺寸保存在手机上。
3. 在“自定义标签尺寸”里横滑选常用规格，或按毫米填写宽和高，支持一位小数。高度不含纸间空隙。间隙可填 0–25.4 mm，连续纸填 0。边距从可打印区域算起。两台设备的设置分别保存。
4. 每页打一张，自动旋转或指定方向。默认完整居中，铺满会裁边。单张照片直接使用裁剪区域。文档按整页缩放，小标签请检查文字和条码。保存后重新核对黑白预览，先试印第 1 页、1 份。选择普通打印机可切回系统打印。

| 203 dpi 机型 | 可填纸宽 | 可填纸高 | 最大打印宽度 | 初始尺寸 |
| --- | --- | --- | --- | --- |
| [XP-420B](https://www.xprinter.net/product/499.html) | 25.4–116 mm | 10–1778 mm | 108 mm | 100 × 150 mm |
| [XP-P326B](https://www.xprinter.net/product/772.html) | 20–76 mm | 10–508 mm | 72 mm | 60 × 40 mm |

两款默认间隙 2 mm、边距 1 mm。应用将最低高度设为 10 mm。宽纸按打印头宽度限制内容，实际对齐受装纸位置影响。当前支持间隙纸和连续纸。蓝牙适配已做模拟测试，实体设备的连接、走纸和偏移仍需试印确认。中断后请核对出纸，必要时重启打印机，应用不会自动重发。

## 打印机证书报错时

1. 在“管理打印机”中点 IPPS 设备旁的“核对”，或在“手动添加”中输入完整的 `ipps://printer.local:631/ipp/print` 地址。请换成实际主机、端口和队列路径。直接输入 IP 会使用普通 IPP。
2. 点“识别并保存”。如果设备使用自签名、已过期或名称不匹配的证书，助手会显示地址、证书有效期和完整 SHA-256 指纹。请通过打印机面板、可信配置页或管理员独立核对。无法确认时请取消。
3. 确认一致后，勾选“我已核对完整指纹”，点“仅信任这台打印机”。助手重新连接并查询打印能力，成功才保存。此操作不发送文档。
4. 此后仅该地址、端口和队列按已保存的证书指纹建立加密连接。证书更换后，助手停止连接。可在“管理打印机 → 管理证书”中重新核对或取消信任。移除打印机也会删除该指纹。此设置不影响其他应用、手机信任库或 GitHub 更新。

## 隐私和更新

- **本机数据**　新安装没有预设打印机地址。导入副本、预览、常用打印机和任务记录保存在应用私有目录。用“设置 → 清理文档与任务记录”可删除副本、预览和任务列表，保留原文件及打印机设置。系统打印服务可能单独维护队列。
- **打印连接**　普通 IPP、RAW 和 LPD 明文传输。请使用可信网络，发送前核对目标。需要加密时，选择设备支持的 IPPS 队列。
- **GitHub 自动更新**　无需登录或令牌。应用向 GitHub 请求发布信息和安装包，不会向 GitHub 上传文档、打印记录或打印机地址。默认在进入前台时每隔 12 小时检查一次，非计费 Wi-Fi 下可自动下载。可在设置中关闭或手动检查。下载后核对大小、SHA-256、包名、签名、版本和架构，安装由用户在系统中确认。升级后会移除旧版助手保存的本机更新凭据。若曾创建专用令牌，可在 GitHub 账号中撤销。

## 用 AI 修复 Bug

1. [Fork 项目](https://github.com/NNNNNNAAAAAA/lan-print-assistant/fork)或下载源码，在新分支中用 Codex 或其他 AI 编程工具打开项目。先用一份自制的空白表格、几行文字或简单图形复现问题。
2. 记录应用版本、Android 版本、打印机型号、连接方式、文件类型、操作步骤和实际结果。**发给 AI 或公开到 [Issues](https://github.com/NNNNNNAAAAAA/lan-print-assistant/issues) 前，隐去 IP、主机名、序列号、证书指纹、用户名、文件名和文档内容。** 请勿分享原始日志、工作文件、令牌、签名密钥或密码。
3. 让 AI 先写能复现问题的测试，再做小范围修改。检查代码差异，按[测试说明](qa/README.md)在模拟器和本机模拟打印机上验证。确认结果后再试印一页，欢迎提交 [Pull Request](https://github.com/NNNNNNAAAAAA/lan-print-assistant/pulls)。

可以把下面的示例改成实际症状。示例仅用于说明如何提问。

> 我用 Android 15 打开自制的三页 PDF，通过 IPP 只选第 2 页。预期只收到一页，实际收到三页。请先阅读 `qa/check_printers.py` 和 `PrintRoute.java`，尝试在本机模拟队列复现。找出原因后再做最小修改，验证只发送第 2 页且只提交一次。请列出改动、测试和仍需真机确认的内容。不要连接真实打印机。

## 构建和验证

在 Windows 上使用 PowerShell 7、JDK 21、Python 3.11+、Android SDK Platform 36 和 Build Tools 35.0.0。

1. 让 `python.exe` 可从命令行运行。将 `ANDROID_HOME` 和 `JAVA_HOME` 分别指向 SDK 和 JDK。
2. 从 [LibreOfficeKit Android 资源发布页](https://github.com/qscr/libre_office_kit_converter_plugin/releases/tag/v0.0.1)下载 `android_lok.tar.gz`，放在工程上级目录的 `.lanprint-deps` 中。构建脚本核对固定的 SHA-256。
3. 将 `LANPRINT_KEYSTORE` 指向自己的 Android 密钥库，密钥别名为 `lanprint`。按提示输入密码，或仅在构建进程中设置 `LANPRINT_STORE_PASS` 和 `LANPRINT_KEY_PASS`。签名不同的 APK 无法直接覆盖安装。建议在独立模拟器上测试自己的版本。
4. 在仓库根目录运行对应的命令，输出位于 `dist/`。

```powershell
.\build-apk.ps1 -Flavor arm64
.\build-apk.ps1 -Flavor mobile
.\build-apk.ps1 -Flavor qa
```

`qa` 是可调试的 x86_64 模拟器包。[测试说明](qa/README.md)介绍了离线安卓模拟器、合成文件和本机模拟打印机的用法。真实 ARM 设备、具体打印机的出纸和翻面仍需逐台验证。内置 Office 引擎的原生库按 4 KiB 页对齐，16 KiB 页设备可能需要系统兼容模式。

自行发布分支版本时，请将 [GitHubReleases.java](android/src/cn/lanprint/assistant/GitHubReleases.java) 中的更新地址改为自己的仓库。递增 `versionName` 和 `versionCode`，用同一签名打包，使用标签 `vX.Y.Z`，上传 `LAN-Print-Assistant-X.Y.Z-arm64.apk` 和 `LAN-Print-Assistant-X.Y.Z-mobile.apk`。客户端跳过草稿及预发布版本。

## 开源许可

项目原创应用代码、构建脚本、测试和文档采用 [MIT 许可证](LICENSE)。可以使用、修改、分发和商用，复制或分发软件或其实质性部分时请保留版权和许可声明。

[LibreOfficeKit Java 文件](android/src/org/libreoffice/kit)及其修改继续适用 [MPL 2.0](android/assets/licenses/MPL-2.0.txt)。APK 附带这些 Java 源码。Office 引擎、原生库、字体及其他第三方组件各自保留原有许可。详见[第三方声明](android/assets/licenses/NOTICE.txt)、[源码及版本记录](android/assets/licenses/SOURCE_PROVENANCE.json)和[字体清单](android/assets/licenses/BUNDLED_FONTS.json)。
