Synthetic Office QA for the dedicated `emulator-5584`. No fixture contains private data.

## Local configuration

Scripts locate project files relative to their own location and can be invoked from any working directory. Set `QA_ANDROID_HOME` to an Android SDK containing platform-tools, the emulator, and the Android 35 Google APIs x86_64 image. Alternatively, place that SDK directory path on one line in the untracked `.runtime/qa-sdk.txt` at the project root. The environment variable takes precedence; a relative SDK path in either setting is resolved against the project root. No machine-specific SDK path belongs in the committed scripts.

Use a Python installation with python-docx, openpyxl, python-pptx, pypdf, pypdfium2, Pillow and reportlab. `check_office.py` also needs `pdftoppm` on PATH. `check_ipps.py` uses the Python cryptography package. `upgrade-check.ps1` derives the default QA APK filename from `android/AndroidManifest.xml`.

## Running the checks

1. Run `generate-fixtures.py` with Python. It creates the synthetic fixtures locally.
2. Run `start-emulator.ps1` to launch a hidden Android 35 x86_64 AVD on port 5584. The default renderer is SwiftShader. On a host with GPU acceleration, use `-Gpu host` to reduce software rendering overhead. Its disk, logs and Android home live only in this QA folder. The launcher blocks DNS and uses an unreachable local HTTP proxy. Preparation also disables networking in Android. The optional service discovery probe uses the emulator's isolated virtual Wi-Fi only.
3. Once booted, run `prepare-emulator.ps1`. It targets only `emulator-5584`, sets airplane mode and disables Wi-Fi/data, pushes the synthetic files into Download/lanprint-qa, then registers ordinary MediaStore content URIs in `emulator-fixtures.json`.
4. After the application is built, install only onto this emulator with `qa-adb.ps1 install -r <local-apk>`. No install command is issued by these helpers.
5. Run `open-fixture.ps1 docx`, `open-fixture.ps1 xlsx` or `open-fixture.ps1 pptx`. These commands issue ACTION_VIEW to `cn.lanprint.assistant/.MainActivity` with a read URI grant. They open/import only and never press print or submit.

For example, from another directory invoke `python "<checkout>/qa/generate-fixtures.py"` or `& "<checkout>/qa/prepare-emulator.ps1"`. To test the old direct 0.1.0 upgrade, supply its verified APK explicitly: `& "<checkout>/qa/upgrade-check.ps1" -PreviousApk "<legacy-apk>"`. The helper retains the known old APK hash check. Its optional `-CurrentApk` parameter overrides the QA APK path derived from the manifest. Upgrade checks uninstall the disposable application on this dedicated emulator before installing the legacy build and updating it.

Expected content: DOCX has an explicit page break between two Chinese/ASCII pages; XLSX has two sheets with first-sheet A1:F18 landscape printing and second-sheet A1:D8 portrait printing; PPTX has two landscape slides. `fixtures/manifest.json` records sizes, hashes, MIME types and structural expectations. Actual conversion and rendering must be verified in the application after the engine is ready.

For UI inspection use `qa-adb.ps1 shell uiautomator dump /sdcard/lanprint-qa-ui.xml` and `qa-adb.ps1 shell cat /sdcard/lanprint-qa-ui.xml`. Do not select or connect to a real phone, NAS or printer.

## Verification for 0.5.0

- Run `check_extended.py` on the offline emulator. Its optional arguments `markdown`, `tables` and `graphics` select groups. It uses synthetic files to test Markdown pagination, long code lines, GB18030, quoted CSV, wide UTF-16 TSV, source files, RTF, multi-page TIFF, GIF, JFIF, rotation, cropping and a DXF label.
- With the separate instrumentation APK below, run `qa/qa-adb.ps1 shell am instrument -w -e photos true cn.lanprint.probe/cn.lanprint.assistant.ProtocolProbe` then `check_collage.py`. The probe simulates five picker results. The Python check verifies both pages, image order and empty slots.


- Run `check_formats.py` to import three encodings of Chinese text and shared text, verify a 145-line sample across pages, test JPEG orientation, PNG, BMP and WebP, and compare the PDF with the original bytes.
- Run `register_legacy.py` after placing the samples from Apache POI in `qa/legacy`. See `legacy-sources.txt` for hashes. Run `check_office.py xlsx doc xls ppt docx pptx` followed by `check_preview.py`. The modern formats use synthesized multi-page samples, including a spreadsheet with a print area, computed sum, and different sheet orientations.
- With that presentation still open, run `mock-print-flow.py`. An ADB reverse tunnel and a local-only mock receiver verify that no bytes arrive before the printed destination is confirmed. The two-page presentation should yield two nonblank 1240 × 1754 grayscale rasters. The submitted state requires a separate user confirmation of physical output.
- Run `check_printers.py` to add a loopback IPP test printer and confirm a single selected color page in a three-page PDF. The script opens the Android print chooser and cancels. No physical printer is needed. Run `check_updates.py` to check the anonymous release UI with no network.
- On the disposable emulator only, run `check_cleanup.py` after `check_printers.py`. It restores the default print preferences, cancels and then confirms local cleanup, and verifies that the original file and printer settings survive while document copies and job history are removed.
- Run `check_ipps.py` to check a local encrypted queue. The test generates temporary self-signed certificates on the host. It checks cancellation, explicit approval, persistence, the submitted PDF, certificate changes and revocation without changing the Android trust store.
- The optional instrumentation tests use a separate test APK. First build the QA app and install it. Provide the same SDK, JDK and keystore paths through the local build configuration file and supply the build process with the two password environment variables. Run `qa/build-probe.ps1`, then install `build/ProtocolProbe.apk` using the dedicated emulator helper. Run `qa/qa-adb.ps1 shell am instrument -w cn.lanprint.probe/cn.lanprint.assistant.ProtocolProbe`. It tests IPP and LPD acknowledgments, changed devices, interrupted and rejected submissions, printer models, supported media, color and duplex attributes, selected pages, raw streams and APK selection. All protocol sockets use loopback.
- Run `verify_output.py` after the probe to independently decode PWG and Apple Raster jobs, selected PDF and JPEG output, and PostScript page count. An optional first argument pointing to a local GhostPCL executable decodes PCL 5 and PCL XL files and checks centering and blank pages between odd duplex copies. `LegacySample.java` is a separate offline generator for additional PCL cases.
- For DNS-SD only, add `-e nsd true` to the instrumentation arguments on an isolated emulator network. This registers a temporary synthetic IPP service, discovers it with the Android NSD API and checks that capability queries do not submit any jobs. Restore the offline state before running other probes.

All captures and emulator data stay outside the release. Passing simulated tests does not establish physical printer compatibility.

## Bluetooth label checks for 0.6.0

The default ProtocolProbe run uses synthetic PDF pages and a cropped image to verify persisted profiles, dimensions, rotation, row padding, black and white polarity, TSPL framing and cancellation in memory. It does not open a Bluetooth socket. Hardware tests should verify SPP pairing, a single label with a measured gap, continuous feed, orientation and barcode readability separately for each firmware.

## Test page checks for 0.6.1

ProtocolProbe checks single-page geometry for all six supported paper sizes and exercises A5 through seven local IPP document formats. Six label configurations cover edge marks, centre, margins, white padding, gap and single-copy TSPL framing. The test only uses a loopback queue and in-memory label streams. Measure the ruler, alignment and feeding separately on physical equipment.

## Page editing checks for 0.7.0

- Run `check_page_edits.py` on the offline 720 × 1600 AVD. It tests cancellation, corner and edge drags, moving a selection, rotation, confirmation reset, per-page overrides, apply-all, restore and original PDF bytes.
- Run the default ProtocolProbe followed by `verify_output.py` with an optional GhostPCL path. Use `-e edits true` for the instrumentation edit checks alone. The fixture has a black border, cyan and red areas, and an untouched green second page. All four rotations, crop clipping, state persistence and the one-bit label preview run on Android. The Python decoder inspects both pages of the edited PDF and the pixels of the captured JPEG, PWG Raster, URF and PostScript jobs. GhostPCL adds PCL 5 and PCL XL decoding.
- Use `check_extended.py graphics` for photo rotation and crop. Use `check_preview.py` after opening the synthetic presentation to check pagination, approval reset and full-screen controls.
