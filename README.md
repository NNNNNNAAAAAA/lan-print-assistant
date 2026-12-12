# 局域网打印助手 0.4.1

在安卓手机里打开、预览并打印文档和照片。Office 在本机排版，无需 NAS、WPS 或云端转换。适用于 Android 8.0 及以上 ARM 手机。

[下载 ARM64 版](https://github.com/NNNNNNAAAAAA/lan-print-assistant/releases/download/v0.4.1/LAN-Print-Assistant-0.4.1-arm64.apk) · [下载 32/64 位通用版](https://github.com/NNNNNNAAAAAA/lan-print-assistant/releases/download/v0.4.1/LAN-Print-Assistant-0.4.1-mobile.apk) · [最新版本](https://github.com/NNNNNNAAAAAA/lan-print-assistant/releases/latest)

大多数新款安卓手机可以选择 ARM64 版。系统是 32 位或不确定时选择通用版。两个包的功能一致，包名均为 `cn.lanprint.assistant`。升级前请先完成正在进行的打印任务。

## 第一次打印

1. 将手机连接到打印机所在的网络。点“管理打印机”查看自动发现的设备，核对型号、地址和队列后选择。也可以在预览后点“使用系统打印”，在 Android 系统界面中选择打印服务。
2. 点“选择手机文件”，或从微信、文件管理器、相册等应用分享文件到助手。
3. 检查预览，必要时跳转页码或全屏放大。Office 字体、图形、分页和 Excel 打印区域可能与电脑端不同。排版异常时可改用原应用生成的 PDF。
4. 勾选已检查预览，首次建议只打印第 1 页、1 份、单面。核对地址、纸张、颜色和翻转方式后再确认。选页可输入 `1,3-5`，留空打印全部。
5. 查看“任务”里的提交结果并核对纸张。设备接收任务后可能还在排队。断线或回执异常时不会自动重打，已发出的内容可能仍会打印。

## 支持的内容

| 文件 | 说明 |
| --- | --- |
| Word、Excel、PowerPoint | DOC、DOCX、XLS、XLSX、PPT、PPTX，内置 LibreOfficeKit |
| PDF | 逐页预览、放大和选页。部分打印路径会重新渲染为图片 |
| TXT 和分享的文字 | UTF-8、带 BOM 的 UTF-16、GB18030，自动换行和分页。最多 2 MiB、500 页 |
| 照片 | JPEG、PNG、WebP、BMP。HEIC/HEIF 需要手机具备对应解码能力 |

每次导入一个文件，最大 100 MiB。暂不支持加密文件。复杂文档或缓存空间不足时，请缩小范围分批处理。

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
- 可选的“局域网打印助手（HP）”系统服务用于其他应用向已配置的 HP 1320N 发送黑白 PostScript。只有单独设置专用连接后才发布这个目标。选择其他直连设备不会改变该服务的地址。

## 打印机证书报错时

1. 在“管理打印机”中点 IPPS 设备旁的“核对”，或在“手动添加”中输入完整的 `ipps://printer.local:631/ipp/print` 地址。请换成实际主机、端口和队列路径。直接输入 IP 会使用普通 IPP。
2. 点“识别并保存”。如果设备使用自签名、已过期或名称不匹配的证书，助手会显示地址、证书有效期和完整 SHA-256 指纹。请通过打印机面板、可信配置页或管理员独立核对。无法确认时请取消。
3. 确认一致后，勾选“我已核对完整指纹”，点“仅信任这台打印机”。助手重新连接并查询打印能力，成功才保存。此操作不发送文档。
4. 此后仅该地址、端口和队列按已保存的证书指纹建立加密连接。证书更换后，助手停止连接。可在“管理打印机 → 管理证书”中重新核对或取消信任。移除打印机也会删除该指纹。此设置不影响其他应用、手机信任库或 GitHub 更新。

## 隐私和更新

新安装没有预设打印机地址。导入副本、预览、常用打印机和任务列表保存在手机应用私有目录。可在设置中清理文档副本和任务列表，保留原文件及打印机设置。系统打印服务可能单独维护队列。选择可信网络和目标，普通 IPP、RAW 和 LPD 为明文传输。

“GitHub 自动更新”通过公开发布页检查版本，无需账号或访问令牌。应用仅向 GitHub 请求发布信息和安装包，不向 GitHub 上传文档、打印记录或打印机地址。前台启动时按 12 小时间隔检查，非计费 Wi-Fi 下可自动下载，也可以关闭或手动检查。下载后核对大小、SHA-256、包名、签名、版本和架构，安装由用户在系统中确认。升级后会移除旧版助手保存的本机更新凭据。若曾创建专用令牌，可在 GitHub 账号中撤销。

## 构建和验证

Windows 环境使用 PowerShell 7、JDK 21、Python 3.11+、Android SDK Platform 36 和 Build Tools 35.0.0。将 `ANDROID_HOME`、`JAVA_HOME` 和 `LANPRINT_KEYSTORE` 指向本地 SDK、JDK 和自己的 Android 密钥库，密钥别名为 `lanprint`。签名密码按提示输入，或仅在构建进程中设置 `LANPRINT_STORE_PASS` 和 `LANPRINT_KEY_PASS`。自签名包无法覆盖其他签名的安装包。

引擎为 [LibreOfficeKit Android 预编译资源](https://github.com/qscr/libre_office_kit_converter_plugin/releases/tag/v0.0.1)。将 `android_lok.tar.gz` 放在工程上级目录的 `.lanprint-deps` 中。构建脚本核对固定的 SHA-256。许可、源代码出处和字体说明见[开源声明](android/assets/licenses/NOTICE.txt)。APK 内同时附带本版使用的 LibreOfficeKit Java 源码。

```powershell
.\build-apk.ps1 -Flavor arm64
.\build-apk.ps1 -Flavor mobile
.\build-apk.ps1 -Flavor qa
```

`qa` 是可调试的 x86_64 模拟器包。发版时同时递增 versionName 和 versionCode，用相同签名打包，使用标签 `vX.Y.Z`，上传 `LAN-Print-Assistant-X.Y.Z-arm64.apk` 和 `LAN-Print-Assistant-X.Y.Z-mobile.apk`。客户端跳过草稿及预发布版本。

[测试说明](qa/README.md)记录了离线安卓模拟器、合成文件和本机打印接收器的验证方法。真实 ARM 设备、具体打印机的出纸和翻面仍需逐台验证。内置 Office 引擎的原生库按 4 KiB 页对齐，16 KiB 页设备可能需要系统兼容模式。
