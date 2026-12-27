# LAN Print Assistant · 局域网打印助手

[简体中文](README.md) · **English** · [Latest release](https://github.com/NNNNNNAAAAAA/lan-print-assistant/releases/latest) · [MIT license](LICENSE)

Preview and print Word, Excel, PowerPoint, PDF, Markdown, tables, text files and photos from an Android phone on your local network. The app renders Office documents on the phone without a NAS, WPS or a cloud conversion service.

**OpenAI Codex wrote the application code for this project.** If you find a bug, you can [use your preferred AI coding tool to fix it](#fixing-bugs-with-ai) in a local copy. Contributions are welcome, especially when they help others using the same printer.

## Download and install

Use an ARM phone running Android 8.0 or later. The interface is in Simplified Chinese. Both APKs have the same features. Install just one.

Version 0.7.0 adds full-page cropping and rotation. You can install over 0.6.1 and keep the printers and preferences saved in the app.

| APK | Size | Which one to choose |
| --- | ---: | --- |
| [Download ARM64](https://github.com/NNNNNNAAAAAA/lan-print-assistant/releases/download/v0.7.0/LAN-Print-Assistant-0.7.0-arm64.apk) | 76.6 MiB | Recommended for most recent Android phones |
| [Download universal ARM](https://github.com/NNNNNNAAAAAA/lan-print-assistant/releases/download/v0.7.0/LAN-Print-Assistant-0.7.0-mobile.apk) | 139.2 MiB | Supports 32-bit and 64-bit ARM. Choose this if unsure |

The package name is `cn.lanprint.assistant`. Finish active print jobs before upgrading. The [release notes](https://github.com/NNNNNNAAAAAA/lan-print-assistant/releases/tag/v0.7.0) include SHA-256 checksums for both files.

## Print your first page

1. Connect the phone to the printer’s network. Tap **管理打印机** (Manage printers). Check the model, address and queue before selecting a discovered printer. You can also choose **使用系统打印** (Use system printing) after previewing the file.
2. Tap **选择手机文件** (Choose a file), or share a file from a file manager, photo gallery or messaging app.
3. Tap the page for a full-screen preview. Double-tap to zoom in or reset. Use the arrows to turn pages and tap the page number to jump. Check fonts, graphics, page breaks and Excel print areas. If the layout differs from the original, try a PDF exported from the original application.
4. Tap the settings summary below the printer to choose pages, copies, paper, color and duplex. Enter `1,3-5` for selected pages or leave the field blank for all pages. For a test, select page 1, one copy and single-sided printing. Check **已检查预览，确认排版和打印范围**, tap **确认并打印** and confirm the destination.
5. Check **任务** (Jobs) and the printer’s output tray. An accepted job may still be queued. If the connection drops or the reply is unclear, the app does not automatically resubmit. Check the printer before trying again.

## Supported files

| Type | Details |
| --- | --- |
| Word, Excel and PowerPoint | DOC, DOCX, XLS, XLSX, PPT and PPTX, rendered by LibreOfficeKit |
| PDF | Page preview, zoom and page selection. Some print paths rasterize pages |
| Markdown | MD and Markdown files or text shared as Markdown. A4 layout with headings, lists, quotes, tables and wrapped code blocks. Check wide tables and import images separately |
| Text and source | TXT, LOG, INI, JSON, XML, YAML, common source files and shared text. HTML prints as source. Lines wrap and paginate automatically |
| CSV and TSV | Comma or tab separators. The first row repeats as a header. Leading zeros, quoted line breaks and literal formulas are preserved. Wide sheets split into column groups |
| RTF and TIFF | Rich text and single or multi-page TIF or TIFF documents. Open one at a time and verify the page count |
| Photos | JPEG, JFIF, PNG, WebP, BMP and GIF. HEIC, HEIF and AVIF require a compatible system decoder. Animations print the first frame |
| 2D DXF (experimental) | For reference only. Scale is unreliable and lines, borders, layers or annotations can be lost. DWG is unsupported. For engineering drawings, export a PDF from CAD and verify the printed dimensions |

## Crop and rotate

- Tap **裁切与旋转** in either preview. Drag an edge or corner to crop, drag inside to reposition or pinch to zoom. **左转** and **右转** rotate by 90° per tap. **还原** resets the crop and angle.
- Edits apply to the current page by default. On documents with multiple pages, **应用到全部** replaces previous edits on other pages with the same relative crop and angle. Check mixed portrait and landscape pages individually.
- Tap **应用并预览**, review the result and confirm again. Back and Close discard pending changes. Edits affect the current preview and print job only. Source files remain unchanged. Regenerating a document or rebuilding a collage clears whole-page edits.
- Office layout runs on the phone before editing. Cropping preserves pagination and spreadsheet print areas. Printing an edited document may rasterize the selected pages. For Android system printing, the chosen print service controls final scaling and orientation.

**Photo layout**　Select or share up to 12 images. Use **裁切与旋转** for a single photo. For several photos, tap **逐张编辑与拼版** and switch with **上张** and **下张**. Place 1, 2, 4, 6 or 9 photos per sheet. Fit preserves the entire crop and fill trims edges. With multiple photos per sheet, you can also crop and rotate the assembled page.

Select one document or a group of photos up to 100 MiB total. Text, Markdown, CSV and TSV accept UTF-8, UTF-16 with BOM or GB18030 and have a 2 MiB limit. Plain text, CSV and TSV allow up to 500 pages. Delimited tables allow up to 10,000 rows, 128 columns and 50,000 cells. Split very tall rows. DXF is limited to 20 MiB. Encrypted files are unsupported.

## Printers and connections

| Connection | What to expect |
| --- | --- |
| IPP / IPPS | Reads model, formats, paper sizes, color and duplex capabilities. Chooses PDF, PWG Raster, Apple Raster, PostScript, PCL or single-page JPEG based on the printer’s response. IPPS checks the certificate and hostname by default |
| RAW / LPD | Grayscale PostScript, PCL 5 or PCL 6 / XL. Check the printer’s configuration page for the language and LPD queue name. An open port alone does not confirm language support |
| Android system printing | Uses Android’s built-in or vendor print service. The app passes only the selected pages. Choose the printer, copies and duplex mode again in Android’s print dialog. The selected service manages the job |

- While the app is open, it looks for `_ipp._tcp`, `_ipps._tcp`, `_pdl-datastream._tcp` and `_printer._tcp` services via DNS-SD. Capability queries send no document. Guest Wi-Fi, client isolation and disabled service announcements can prevent discovery.
- If the printer is missing, tap **手动添加** (Add manually) and enter its IP address, hostname or full queue URI such as `ipp://printer.local/ipp/print`. Check the printer’s documentation before configuring RAW or LPD.
- Paper, duplex and color options depend on the printer and protocol. Raster output supports common equal horizontal and vertical resolutions up to 600 dpi, with a 512 MiB output limit per job. Try system printing for proprietary formats, authentication or unsupported media.
- Under **设置 → 打印偏好与超时** (Settings → Print preferences and timeouts), choose default paper, screen and result notifications, discovery and connection timeouts, IPP query and transfer timeouts, or smaller raster bands.
- For an HP LaserJet 1320N, **设置 → HP 1320N 专用连接** takes the printer address and RAW port (default `9100`). **保存并测试连接** checks the port without printing. The optional HP system print service also uses this address. Choosing another direct printer leaves the HP service address unchanged.

## Print a test page at the selected size

Tap **打印测试页** (Print test page) on the printer card on the home screen or in Settings. While previewing a document, open the top-right menu. No file is required. The current document stays open. Direct submission requires confirmation and sends one single-sided copy regardless of the document range and copies. Check Tasks after sending.

- **Standard printers** start with the current or preferred supported paper. Select A4, A5, A3, Letter, Legal or 4×6 inches as available. Inspect the 10 mm border inset, centre mark, text, grey or colour patches and ruler. The ruler measures 50 mm on 4×6 and 100 mm on the other sheets. Check the device default if IPP does not report media.
- **Bluetooth labels** use the saved width, height, margin and gap in the feed orientation. Ticks are 1 mm apart with longer marks every 5 mm. Very small printable areas show only the frame and centre mark.
- **Android printing** is available under **设置 → 用系统打印测试页** or from the test button with no direct printer selected. The page adapts to the system paper selection. Check the destination, copy count and driver scaling in the system dialog.

## Xprinter Bluetooth labels

1. Pair the printer in Android settings. Use a Bluetooth-equipped XP-420B or an XP-P326B in TSPL label mode. Classic Bluetooth SPP is required. BLE-only devices are unsupported.
2. Open **管理打印机 → 添加蓝牙标签机** (Manage printers → Add Bluetooth label printer). Allow Nearby devices on Android 12 or later. Select a paired address and tap the model. The app does not scan or request location. It stores the chosen address and settings locally per device.
3. In **自定义标签尺寸** (Custom label size), swipe through presets or enter width and height in millimetres with one decimal place. Exclude the gap from height. Use 0 for continuous stock or enter the gap up to 25.4 mm. Margins are inside the printable area. Defaults are a 2 mm gap and a 1 mm margin.
4. Each page becomes one label. Choose automatic or manual rotation and fit or crop to fill. Single photos use the original crop. Check the monochrome preview, especially text and barcodes on scaled pages. Try page 1 with one copy. Switch to a regular printer for Android system printing.

| 203 dpi model | Width | Height in app | Maximum printable width | Default |
| --- | --- | --- | --- | --- |
| [XP-420B](https://www.xprinter.net/product/499.html) | 25.4–116 mm | 10–1778 mm | 108 mm | 100 × 150 mm |
| [XP-P326B](https://www.xprinter.net/product/772.html) | 20–76 mm | 10–508 mm | 72 mm | 60 × 40 mm |

The app limits minimum height to 10 mm and constrains wide labels to the print head width. Gap and continuous media are supported. Emulator tests cover layout and TSPL encoding. Physical pairing, feeding and alignment still need verification. Check partial output after interruptions and restart the printer if necessary. Jobs are never automatically resent.

## IPPS certificate warnings

1. Tap **核对** next to the IPPS printer in **管理打印机**, or use **手动添加** and enter a full URI such as `ipps://printer.local:631/ipp/print`. Substitute the actual host, port and path. A bare IP address selects plain IPP.
2. Tap **识别并保存** (Identify and save). For a self-signed, expired or mismatched certificate, check the address, validity period and complete SHA-256 fingerprint. Compare the fingerprint with the printer panel, a trusted configuration page or a value from your administrator. Cancel if you cannot verify it.
3. If the entire fingerprint matches, check **我已核对完整指纹** and tap **仅信任这台打印机** (Trust only this printer). The app reconnects, queries capabilities and saves the fingerprint only after identification succeeds. This step sends no document.
4. The saved fingerprint applies only to that host, port and queue. A certificate change stops the connection. In **管理打印机 → 管理证书**, review the replacement or revoke trust with **取消信任**. Removing a printer deletes its saved fingerprint. Other apps, Android’s trust store and GitHub updates are unaffected.

## Privacy and updates

- **On the phone.** A fresh installation has no preset printer address. Imported copies, previews, saved printers and job history stay in the app’s private storage. **设置 → 清理文档与任务记录** removes copies, previews and job history while keeping original files and printer settings. System print services can maintain separate queues.
- **On the network.** Plain IPP, RAW and LPD send unencrypted data. Use a trusted network and verify the destination before sending. Select a supported IPPS queue for encryption.
- **GitHub updates.** The app requests release metadata and APKs without a login or token. It sends no documents, job history or printer addresses to GitHub. By default it checks on foreground entry at 12-hour intervals and can download on unmetered Wi-Fi. You can disable this or check manually in Settings. It verifies size, SHA-256, package name, signature, version and CPU architecture before Android asks you to confirm installation. Upgrading removes saved legacy update credentials from the phone. You can revoke any dedicated token in your GitHub account.

## Fixing bugs with AI

1. [Fork this project](https://github.com/NNNNNNAAAAAA/lan-print-assistant/fork) or download the source. Open the project in Codex or another AI coding tool and work on a new branch. Try to reproduce the bug with a blank spreadsheet, a few lines of text or a simple drawing.
2. Note the app and Android versions, printer model, connection type, file format, steps and actual result. **Before sharing with AI or posting in [Issues](https://github.com/NNNNNNAAAAAA/lan-print-assistant/issues), remove IP addresses, hostnames, serial numbers, certificate fingerprints, usernames, filenames and document contents.** Keep raw logs, work files, tokens, signing keys and passwords private.
3. Ask the tool for a failing test and a focused fix. Review the diff, then follow the [test guide](qa/README.md) to check the change on an emulator with a local mock printer. Try one physical page only when ready. You can share your fix in a [pull request](https://github.com/NNNNNNAAAAAA/lan-print-assistant/pulls).

Adapt this example to the symptoms you observed.

> On Android 15, I open a synthetic three-page PDF and select only page 2 over IPP. I expect one page but the receiver gets all three. Read `qa/check_printers.py` and `PrintRoute.java`, then try to reproduce this on a local mock queue. Once you identify the cause, make a minimal fix. Verify that only page 2 arrives and that there is exactly one submission. Summarize the changes, tests and remaining hardware checks. Do not connect to a real printer.

## Build and test

On Windows, use PowerShell 7, JDK 21, Python 3.11+, Android SDK Platform 36 and Build Tools 35.0.0.

1. Make `python.exe` available on your PATH. Set `ANDROID_HOME` to the SDK and `JAVA_HOME` to the JDK.
2. Download `android_lok.tar.gz` from the [LibreOfficeKit Android resource release](https://github.com/qscr/libre_office_kit_converter_plugin/releases/tag/v0.0.1). Place it in `.lanprint-deps` in the parent directory of the checkout. The build verifies the pinned SHA-256.
3. Set `LANPRINT_KEYSTORE` to your own Android keystore with the alias `lanprint`. Enter passwords when prompted or set `LANPRINT_STORE_PASS` and `LANPRINT_KEY_PASS` only for the build process. An APK signed with a different key cannot update an existing installation. Test your own builds on a separate emulator.
4. From the repository root, run the command for your target. Output goes to `dist/`.

```powershell
.\build-apk.ps1 -Flavor arm64
.\build-apk.ps1 -Flavor mobile
.\build-apk.ps1 -Flavor qa
```

The `qa` build targets a debuggable x86_64 emulator. See the [test guide](qa/README.md) for offline tests with synthetic documents and local mock printers. Real ARM hardware, physical output and duplex orientation still need device-specific testing. The bundled Office libraries use 4 KiB page alignment. Devices with 16 KiB pages may require a compatibility mode.

When publishing a fork, point [GitHubReleases.java](android/src/cn/lanprint/assistant/GitHubReleases.java) at your own repository. Increment `versionName` and `versionCode`, keep the signing key consistent, tag the release `vX.Y.Z` and upload `LAN-Print-Assistant-X.Y.Z-arm64.apk` and `LAN-Print-Assistant-X.Y.Z-mobile.apk`. The client skips drafts and pre-releases.

## License

The project’s original application code, build scripts, tests and documentation use the [MIT license](LICENSE). You may use, modify, distribute and sell them. Keep the copyright and permission notice in copies or substantial portions of the software.

The [LibreOfficeKit Java files](android/src/org/libreoffice/kit) and their modifications remain under [MPL 2.0](android/assets/licenses/MPL-2.0.txt). The APK includes their source. Office libraries, fonts and other third-party components retain their own licenses. See the [third-party notices](android/assets/licenses/NOTICE.txt), [source and version records](android/assets/licenses/SOURCE_PROVENANCE.json) and [font inventory](android/assets/licenses/BUNDLED_FONTS.json).
