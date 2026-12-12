"""Create deterministic, synthetic Office fixtures for local Android import QA."""
from __future__ import annotations

import hashlib
import json
from pathlib import Path
from zipfile import ZipFile

from docx import Document
from docx.oxml.ns import qn
from docx.shared import Cm, Pt
from openpyxl import Workbook, load_workbook
from openpyxl.styles import Alignment, Font, PatternFill
from openpyxl.worksheet.page import PageMargins
from pptx import Presentation
from pptx.dml.color import RGBColor
from pptx.enum.shapes import MSO_SHAPE
from pptx.util import Inches, Pt as SlidePt


ROOT = Path(__file__).resolve().parent
OUTPUT = ROOT / "fixtures"
OUTPUT.mkdir(exist_ok=True)
FONT = "Noto Sans CJK SC"


def make_docx():
    document = Document()
    section = document.sections[0]
    section.page_width, section.page_height = Cm(21), Cm(29.7)
    section.top_margin = section.bottom_margin = Cm(2)
    section.left_margin = section.right_margin = Cm(2)
    normal = document.styles["Normal"]
    normal.font.name, normal.font.size = FONT, Pt(13)
    normal.element.get_or_add_rPr().get_or_add_rFonts().set(qn("w:eastAsia"), FONT)
    document.core_properties.title = "Synthetic DOCX QA — two pages"
    document.core_properties.author = "Local QA"
    document.add_heading("中文打印测试 / DOCX PAGE ONE", 0)
    document.add_paragraph("第一页：本文件仅含合成测试内容，不包含私人资料。")
    document.add_paragraph("ASCII marker: DOCX-PAGE-1 / ABC abc 0123456789")
    table = document.add_table(rows=1, cols=3)
    table.style = "Table Grid"
    for cell, value in zip(table.rows[0].cells, ["项目 Item", "数量 Count", "说明 Note"]):
        cell.text = value
    for values in [("测试 A", "2", "中文与 ASCII"), ("测试 B", "3", "Synthetic only")]:
        for cell, value in zip(table.add_row().cells, values):
            cell.text = value
    document.add_page_break()
    document.add_heading("第二页 / DOCX PAGE TWO", 0)
    document.add_paragraph("第二页：应与第一页分开显示，验证显式分页。")
    document.add_paragraph("ASCII marker: DOCX-PAGE-2 / END OF DOCUMENT")
    path = OUTPUT / "qa-two-pages.docx"
    document.save(path)
    with ZipFile(path) as archive:
        xml = archive.read("word/document.xml").decode("utf-8")
        assert xml.count('w:type="page"') == 1
    assert any("DOCX PAGE TWO" in p.text for p in Document(path).paragraphs)
    return path, {"mime": "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                  "expected_pages": 2, "explicit_page_breaks": 1}


def make_xlsx():
    workbook = Workbook()
    sheet = workbook.active
    sheet.title = "横向打印"
    sheet.merge_cells("A1:F1")
    sheet["A1"] = "中文表格测试 / XLSX LANDSCAPE SHEET ONE"
    headers = ["编号 ID", "项目 Item", "数量 Count", "单价 Price", "状态 State", "备注 Note"]
    for index, value in enumerate(headers, 1):
        sheet.cell(3, index, value)
    for row in range(4, 16):
        for col, value in enumerate([row - 3, f"合成项目 Item {row - 3}", row - 2,
                                    (row - 3) * 1.25, "测试 QA", "中文 + ASCII 012345"], 1):
            sheet.cell(row, col, value)
    sheet["A17"], sheet["C17"] = "数量合计 Total", "=SUM(C4:C15)"
    sheet["A18"] = "PRINT AREA END — A1:F18"
    for column, width in {"A": 18, "B": 24, "C": 18, "D": 18, "E": 18, "F": 30}.items():
        sheet.column_dimensions[column].width = width
    for row in sheet.iter_rows(min_row=1, max_row=18, max_col=6):
        for cell in row:
            cell.font = Font(name=FONT, size=11)
            cell.alignment = Alignment(vertical="center", wrap_text=True)
    for row in (1, 3):
        for cell in sheet[row]:
            cell.fill = PatternFill("solid", fgColor="D7E8FC")
    for row in range(1, 19):
        sheet.row_dimensions[row].height = 25
    sheet.freeze_panes = "A4"
    sheet.print_area = "A1:F18"
    sheet["K32"] = "NOT_FOR_PRINT"
    sheet.print_title_rows = "1:3"
    sheet.page_setup.orientation = "landscape"
    sheet.page_setup.paperSize = sheet.PAPERSIZE_A4
    sheet.page_setup.fitToWidth = sheet.page_setup.fitToHeight = 1
    sheet.sheet_properties.pageSetUpPr.fitToPage = True
    sheet.page_margins = PageMargins(left=.3, right=.3, top=.4, bottom=.4, header=.2, footer=.2)

    second = workbook.create_sheet("第二张")
    second.merge_cells("A1:D1")
    second["A1"] = "第二张表 / XLSX SHEET TWO"
    second["A3"] = "应单独成页 / Separate page"
    second["A5"] = "ASCII marker: XLSX-SHEET-2"
    for column in "ABCD":
        second.column_dimensions[column].width = 24
    for row in second:
        for cell in row:
            cell.font = Font(name=FONT, size=14)
    second.print_area = "A1:D8"
    second.page_setup.orientation = "portrait"
    second.page_setup.paperSize = second.PAPERSIZE_A4
    second.page_setup.fitToWidth = second.page_setup.fitToHeight = 1
    second.sheet_properties.pageSetUpPr.fitToPage = True
    path = OUTPUT / "qa-landscape-two-sheets.xlsx"
    workbook.save(path)
    loaded = load_workbook(path)
    assert loaded.sheetnames == ["横向打印", "第二张"]
    assert loaded.worksheets[0].page_setup.orientation == "landscape"
    assert str(loaded.worksheets[0].print_area).endswith("$A$1:$F$18")
    return path, {"mime": "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                  "expected_sheets": 2, "sheet_names": loaded.sheetnames,
                  "first_print_area": "A1:F18", "first_orientation": "landscape",
                  "second_print_area": "A1:D8", "expected_pages_when_all_sheets": 2}


def make_pptx():
    presentation = Presentation()
    presentation.slide_width, presentation.slide_height = Inches(13.333), Inches(7.5)
    for number in (1, 2):
        slide = presentation.slides.add_slide(presentation.slide_layouts[6])
        slide.background.fill.solid()
        slide.background.fill.fore_color.rgb = RGBColor.from_string("F3F7FC")
        title = slide.shapes.add_textbox(Inches(.7), Inches(.8), Inches(12), Inches(1.2))
        paragraph = title.text_frame.paragraphs[0]
        paragraph.text = f"中文演示测试 / PPTX SLIDE {number}"
        paragraph.font.name, paragraph.font.size = FONT, SlidePt(32)
        paragraph.font.color.rgb = RGBColor.from_string("16355A")
        body = slide.shapes.add_textbox(Inches(.8), Inches(2.4), Inches(11.5), Inches(3))
        body.text_frame.word_wrap = True
        for index, text in enumerate([
                f"第 {number} 张幻灯片：仅含合成测试内容。",
                f"ASCII marker: PPTX-SLIDE-{number} / ABC abc 0123456789",
                "预期：横向页面，中文和 ASCII 均可识别。"]):
            paragraph = body.text_frame.paragraphs[0] if index == 0 else body.text_frame.add_paragraph()
            paragraph.text = text
            paragraph.font.name, paragraph.font.size = FONT, SlidePt(24)
        shape = slide.shapes.add_shape(MSO_SHAPE.RECTANGLE, Inches(.8), Inches(6),
                                      Inches(1.8 * number), Inches(.5))
        shape.fill.solid()
        shape.fill.fore_color.rgb = RGBColor.from_string("F28C28")
        shape.line.fill.background()
    path = OUTPUT / "qa-two-slides.pptx"
    presentation.save(path)
    loaded = Presentation(path)
    assert len(loaded.slides) == 2
    assert "PPTX SLIDE 2" in loaded.slides[1].shapes[0].text
    return path, {"mime": "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                  "expected_slides": 2, "expected_pages": 2, "orientation": "landscape"}


def main():
    manifest = {"synthetic_only": True, "fixtures": []}
    for generator in (make_docx, make_xlsx, make_pptx):
        path, details = generator()
        with ZipFile(path) as archive:
            assert archive.testzip() is None
            assert "[Content_Types].xml" in archive.namelist()
        details.update({"filename": path.name, "bytes": path.stat().st_size,
                        "sha256": hashlib.sha256(path.read_bytes()).hexdigest()})
        manifest["fixtures"].append(details)
    (OUTPUT / "manifest.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(manifest, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
