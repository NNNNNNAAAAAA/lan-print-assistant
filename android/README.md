# Android 本机版

安装方式与使用说明见 [项目说明](../README.md)。客户端使用 Java 和原生 Android SDK，包名为 `cn.lanprint.assistant`。Office 排版在未导出的 `:office` 进程中串行执行，通过消息通知主进程加载应用私有缓存中的 PDF。导入后无需授权其他文档应用。

代码入口为 [MainActivity](src/cn/lanprint/assistant/MainActivity.java)。Office 由 OfficeConverter 与 OfficeService 处理，TXT 由 TextDocument 排版。PrinterSearch 负责在前台发现设备，PrinterPanel 管理选中的设备及常用地址。PrintRoute 按已识别的能力分派任务。

- IPP 和 IPPS 使用 IppCodec 与 IppClient，打印前重新核对目标。
- DirectPrinter 处理图片、PostScript 和 RAW 发送。PageOutput、LegacyRaster 与 MobileRaster 处理选页、PCL、PWG Raster 和 Apple Raster。LpdClient 验证 LPD 各阶段回执。
- SystemPrint 向系统的打印选择器提供已确认的页面。LanPrintService 负责单独配置的 HP 系统打印入口。
- AppUpdates 和 GitHubReleases 匿名读取公开正式版本，UpdateInstaller 校验安装包。更新不需要 GitHub 凭据。
