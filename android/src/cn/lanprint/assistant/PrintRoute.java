package cn.lanprint.assistant;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;

final class PrintRoute {
    private static void validate(Printer printer, int copies, int paper, int side, boolean color) throws IOException {
        if (!printer.usable()) throw new IOException("请重新识别打印机或改用系统打印。");
        if (copies < 1 || copies > 20 || paper < 0 || !printer.paper(paper) || side < 0 || !printer.side(side)
                || (color && !printer.color())) throw new IOException("打印机不支持这些设置，请重新选择。");
        if (printer.isIpp() && copies > 1) {
            String[] limits = printer.first("copies-supported").split("-",2);
            if (limits.length != 2 || !limits[1].matches("[0-9]+") || Integer.parseInt(limits[1]) < copies)
                throw new IOException("此打印机未确认支持该份数。请先打印 1 份或使用系统打印。");
        }
    }

    static synchronized DirectPrinter.Result print(File pdf, Printer selected, PrintOptions settings,
            String range, int copies, String paper, String duplex, boolean color, DirectPrinter.Progress progress) throws Exception {
        return print(pdf,selected,settings,range,copies,paper,duplex,color,progress,false);
    }

    static synchronized DirectPrinter.Result print(File pdf, Printer selected, PrintOptions settings,
            String range, int copies, String paper, String duplex, boolean color, DirectPrinter.Progress progress,
            boolean test) throws Exception {
        return print(pdf,selected,settings,range,copies,paper,duplex,color,progress,test,PageEdits.NONE);
    }

    static synchronized DirectPrinter.Result print(File pdf, Printer selected, PrintOptions settings,
            String range, int copies, String paper, String duplex, boolean color, DirectPrinter.Progress progress,
            boolean test, PageEdits edits) throws Exception {
        if (test && edits.any()) throw new IOException("测试页不能带有文档编辑");
        int pageCount = DirectPrinter.pageCount(pdf);
        int[] pages = DirectPrinter.parsePages(range,pageCount);
        int medium = Arrays.asList(Printer.PAPERS).indexOf(paper);
        int side = DirectPrinter.duplexMode(duplex);
        Printer p = selected;
        if (p.isIpp()) {
            progress.update("正在复核打印机身份与能力…");
            p = IppClient.identify(selected,settings);
            if ((!selected.uuid.isEmpty() && !selected.uuid.equals(p.uuid))
                    || (selected.uuid.isEmpty() && !selected.model.equalsIgnoreCase(p.model))
                    || !selected.format.equals(p.format))
                throw new IOException("地址对应的打印机或格式已变化，请重新搜索并确认设备。");
            if (!p.note.isEmpty()) throw new IOException(p.note);
        }
        validate(p,copies,medium,side,color);
        if(test&&(pageCount!=1||copies!=1||side!=0))throw new IOException("测试页仅支持单页、单面、1 份。");
        int localCopies = p.isIpp() ? 1 : copies;
        File data = null;
        try {
            switch (p.format) {
                case Printer.PDF:
                    boolean monoCommand = p.has("print-color-mode-supported","monochrome")
                            || p.has("print-color-mode-supported","auto-monochrome");
                    if (pages.length == pageCount && !edits.includesEdits(pages)
                            && (color || monoCommand || "false".equals(p.first("color-supported"))))
                        data = pdf;
                    else data = PageOutput.selected(pdf,pages,color,false,progress,edits);
                    break;
                case Printer.JPEG: data = PageOutput.selected(pdf,pages,color,true,progress,edits); break;
                case Printer.PWG: case Printer.URF: case Printer.PCL5: case Printer.PCL6:
                    data = PageOutput.raster(pdf,p,pages,localCopies,medium,side,color,settings.band,progress,test,edits); break;
                case Printer.PS:
                    data = DirectPrinter.createPostScript(pdf,range,localCopies,paper,duplex,progress,!p.isIpp(),test,edits); break;
                default: throw new IOException("未识别打印语言，请改用系统打印。");
            }
            progress.update("准备连接 " + p.address() + "…");
            if (p.isIpp()) return IppClient.submit(p,settings,data,copies,medium,side,color,progress);
            if (Printer.LPD.equals(p.protocol)) return LpdClient.submit(p,settings,data,progress);
            return DirectPrinter.sendSpool(data,p.host,p.port,settings.connectMs,settings.sendSeconds,progress);
        } finally {
            if (data != null && !data.equals(pdf)) data.delete();
        }
    }
}
