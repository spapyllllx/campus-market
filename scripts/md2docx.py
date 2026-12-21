#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""
md2docx.py —— 把项目内的 Markdown 讲稿/文档转成排版规整的 .docx

用途：本项目文档（docs/*.md）需要交付 Word 版时使用。
依赖：python-docx（已装 1.2.0）。不依赖 pandoc。

支持：H1~H4 标题、正文、有序/无序列表（含缩进）、引用块、
      fenced 代码块、GFM 表格（表头浅底 + 跨页重复）、分隔线、
      行内 **加粗** / `行内代码`。

用法：
    python scripts/md2docx.py docs/系统讲解终稿.md
    python scripts/md2docx.py <src.md> <out.docx>
"""
import re
import sys
import os

from docx import Document
from docx.enum.section import WD_SECTION
from docx.enum.table import WD_TABLE_ALIGNMENT
from docx.enum.text import WD_ALIGN_PARAGRAPH, WD_LINE_SPACING
from docx.oxml import OxmlElement
from docx.oxml.ns import qn
from docx.shared import Cm, Pt, RGBColor

# ---------------------------------------------------------------- 视觉常量
BRAND = RGBColor(0xB8, 0x3A, 0x4E)          # --cm-brand-strong
BRAND_HEX = "FBEAED"                        # --cm-brand-soft（表头底纹）
INK = RGBColor(0x1F, 0x23, 0x28)
GREY = RGBColor(0x55, 0x5B, 0x62)
CODE_GREY = RGBColor(0x3A, 0x3F, 0x45)

FONT_CN = "等线"
FONT_CN_HEAD = "微软雅黑"
FONT_EN = "Calibri"
FONT_MONO = "Consolas"

BODY_PT = 10.5
CODE_PT = 8.5
TABLE_PT = 8.5


# ---------------------------------------------------------------- 底层工具
def set_run_font(run, size=None, bold=None, color=None,
                 cn=FONT_CN, en=FONT_EN, italic=None):
    """设置 run 的中英文字体（eastAsia 必须单独设，否则中文回落默认宋体）。"""
    run.font.name = en
    rpr = run._element.get_or_add_rPr()
    rfonts = rpr.find(qn("w:rFonts"))
    if rfonts is None:
        rfonts = OxmlElement("w:rFonts")
        rpr.append(rfonts)
    rfonts.set(qn("w:ascii"), en)
    rfonts.set(qn("w:hAnsi"), en)
    rfonts.set(qn("w:eastAsia"), cn)
    if size is not None:
        run.font.size = Pt(size)
    if bold is not None:
        run.font.bold = bold
    if italic is not None:
        run.font.italic = italic
    if color is not None:
        run.font.color.rgb = color


def shade(el, hex_fill):
    """给段落/单元格加底纹。"""
    pr = el.get_or_add_tcPr() if el.tag.endswith("tc") else el.get_or_add_pPr()
    shd = OxmlElement("w:shd")
    shd.set(qn("w:val"), "clear")
    shd.set(qn("w:color"), "auto")
    shd.set(qn("w:fill"), hex_fill)
    pr.append(shd)


def para_border(p, edge="left", color="D4495E", sz=18, space=8):
    """段落边框（引用块左侧竖线 / 分隔线）。"""
    pPr = p._p.get_or_add_pPr()
    bdr = pPr.find(qn("w:pBdr"))
    if bdr is None:
        bdr = OxmlElement("w:pBdr")
        pPr.append(bdr)
    e = OxmlElement("w:%s" % edge)
    e.set(qn("w:val"), "single")
    e.set(qn("w:sz"), str(sz))
    e.set(qn("w:space"), str(space))
    e.set(qn("w:color"), color)
    bdr.append(e)


def cell_borders(table):
    """统一表格边框为浅灰细线（Table Grid 默认是黑线，偏硬）。"""
    tbl = table._tbl
    tblPr = tbl.tblPr
    borders = OxmlElement("w:tblBorders")
    for edge in ("top", "left", "bottom", "right", "insideH", "insideV"):
        e = OxmlElement("w:%s" % edge)
        e.set(qn("w:val"), "single")
        e.set(qn("w:sz"), "4")
        e.set(qn("w:space"), "0")
        e.set(qn("w:color"), "D8DCE0")
        borders.append(e)
    tblPr.append(borders)


def repeat_header(row):
    trPr = row._tr.get_or_add_trPr()
    el = OxmlElement("w:tblHeader")
    el.set(qn("w:val"), "true")
    trPr.append(el)


def add_page_number_footer(section):
    p = section.footer.paragraphs[0]
    p.alignment = WD_ALIGN_PARAGRAPH.CENTER
    r = p.add_run("第 ")
    set_run_font(r, 9, color=GREY)
    fld = OxmlElement("w:fldSimple")
    fld.set(qn("w:instr"), "PAGE")
    p._p.append(fld)
    r2 = p.add_run(" 页")
    set_run_font(r2, 9, color=GREY)


# ---------------------------------------------------------------- 行内解析
INLINE_RE = re.compile(r"(\*\*.+?\*\*|`[^`]+`)")


def add_inline(p, text, size=BODY_PT, color=INK, base_bold=False, cn=FONT_CN, en=FONT_EN):
    """把 **粗体** 与 `代码` 渲染进一个段落。"""
    for seg in INLINE_RE.split(text):
        if not seg:
            continue
        if seg.startswith("**") and seg.endswith("**") and len(seg) > 4:
            r = p.add_run(seg[2:-2])
            set_run_font(r, size, bold=True, color=color, cn=cn, en=en)
        elif seg.startswith("`") and seg.endswith("`") and len(seg) > 2:
            r = p.add_run(seg[1:-1])
            set_run_font(r, size - 0.5, bold=base_bold, color=CODE_GREY,
                         cn=FONT_CN, en=FONT_MONO)
        else:
            r = p.add_run(seg)
            set_run_font(r, size, bold=base_bold, color=color, cn=cn, en=en)


# ---------------------------------------------------------------- 块级渲染
def flush_quote(doc, lines):
    if not lines:
        return
    p = doc.add_paragraph()
    pf = p.paragraph_format
    pf.left_indent = Cm(0.35)
    pf.space_before = Pt(4)
    pf.space_after = Pt(8)
    pf.line_spacing = 1.35
    para_border(p, "left", "D4495E", 18, 10)
    for i, ln in enumerate(lines):
        if i:
            p.add_run().add_break()
        add_inline(p, ln, BODY_PT, GREY)


def display_len(s):
    """近似显示宽度：汉字/全角算 2，其余算 1（用于列宽加权）。"""
    return sum(2 if ord(ch) > 0x2E80 else 1 for ch in s)


def column_widths(rows, total_cm=16.2):
    """按内容长度加权分配列宽，避免长文本列被压成一条缝。"""
    ncol = len(rows[0])
    weights = []
    for j in range(ncol):
        w = max((display_len(r[j]) for r in rows if j < len(r)), default=6)
        weights.append(min(max(w, 8), 64))          # 限幅：太窄/太宽都不合理
    total_w = float(sum(weights))
    widths = [total_cm * w / total_w for w in weights]
    # 保底 1.5cm，超出部分从最宽的列等比扣回
    for i, w in enumerate(widths):
        if w < 1.5:
            widths[i] = 1.5
    over = sum(widths) - total_cm
    if over > 0:
        flex = [i for i, w in enumerate(widths) if w > 1.6]
        base = sum(widths[i] for i in flex) - 1.6 * len(flex)
        if base > 0:
            for i in flex:
                widths[i] -= (widths[i] - 1.6) * over / base
    return widths


def add_table(doc, rows):
    header, body = rows[0], rows[1:]
    ncol = len(header)
    t = doc.add_table(rows=1, cols=ncol)
    t.style = "Table Grid"
    t.alignment = WD_TABLE_ALIGNMENT.CENTER
    t.autofit = False
    cell_borders(t)

    widths = column_widths(rows)
    for j, w in enumerate(widths):
        t.columns[j].width = Cm(w)

    hdr = t.rows[0]
    repeat_header(hdr)
    for j, txt in enumerate(header):
        c = hdr.cells[j]
        c.width = Cm(widths[j])
        p = c.paragraphs[0]
        p.alignment = WD_ALIGN_PARAGRAPH.CENTER
        p.paragraph_format.space_before = Pt(2)
        p.paragraph_format.space_after = Pt(2)
        add_inline(p, txt, TABLE_PT, BRAND, base_bold=True, cn=FONT_CN_HEAD)
        shade(c._tc, "FBEAED")

    for row in body:
        cells = t.add_row().cells
        for j in range(ncol):
            txt = row[j] if j < len(row) else ""
            c = cells[j]
            c.width = Cm(widths[j])
            p = c.paragraphs[0]
            p.paragraph_format.space_before = Pt(1.5)
            p.paragraph_format.space_after = Pt(1.5)
            p.paragraph_format.line_spacing = 1.2
            add_inline(p, txt, TABLE_PT, INK)

    # 表格后留白
    spacer = doc.add_paragraph()
    spacer.paragraph_format.space_after = Pt(6)
    spacer.paragraph_format.line_spacing = 1.0
    for r in spacer.runs:
        r.font.size = Pt(2)
    return t


def add_code(doc, lines):
    p = doc.add_paragraph()
    pf = p.paragraph_format
    pf.left_indent = Cm(0.2)
    pf.space_before = Pt(3)
    pf.space_after = Pt(8)
    pf.line_spacing = 1.0
    shade(p._p, "F6F7F8")
    for edge in ("top", "left", "bottom", "right"):
        para_border(p, edge, "E3E6E9", 6, 6)
    for i, ln in enumerate(lines):
        if i:
            p.add_run().add_break()
        r = p.add_run(ln if ln else " ")
        set_run_font(r, CODE_PT, color=CODE_GREY, cn=FONT_CN, en=FONT_MONO)


def add_list_item(doc, text, ordered, level=0):
    p = doc.add_paragraph(style="List Number" if ordered else "List Bullet")
    pf = p.paragraph_format
    pf.left_indent = Cm(0.75 + 0.6 * level)
    pf.first_line_indent = Cm(-0.45)
    pf.space_before = Pt(1)
    pf.space_after = Pt(2)
    pf.line_spacing = 1.35
    add_inline(p, text)
    return p


def add_rule(doc):
    p = doc.add_paragraph()
    p.paragraph_format.space_before = Pt(6)
    p.paragraph_format.space_after = Pt(10)
    p.paragraph_format.line_spacing = 1.0
    para_border(p, "bottom", "D8DCE0", 6, 1)


# ---------------------------------------------------------------- 主流程
def convert(src, out):
    with open(src, encoding="utf-8") as f:
        lines = f.read().replace("\r\n", "\n").replace("\r", "\n").split("\n")

    doc = Document()

    # 页面：A4 + 合理页边距
    sec = doc.sections[0]
    sec.page_width, sec.page_height = Cm(21.0), Cm(29.7)
    sec.top_margin, sec.bottom_margin = Cm(2.2), Cm(2.0)
    sec.left_margin, sec.right_margin = Cm(2.4), Cm(2.2)
    add_page_number_footer(sec)

    normal = doc.styles["Normal"]
    normal.font.name = FONT_EN
    normal.font.size = Pt(BODY_PT)
    normal.element.rPr.rFonts.set(qn("w:eastAsia"), FONT_CN)
    normal.paragraph_format.line_spacing = 1.4
    normal.paragraph_format.space_after = Pt(5)

    table_buf, quote_buf, code_buf = [], [], []
    in_code = False

    def flush_table():
        nonlocal table_buf
        if table_buf:
            add_table(doc, table_buf)
            table_buf = []

    for raw in lines:
        line = raw.rstrip()

        # fenced code
        if line.startswith("```"):
            if in_code:
                add_code(doc, code_buf)
                code_buf = []
                in_code = False
            else:
                flush_table()
                flush_quote(doc, quote_buf)
                quote_buf = []
                in_code = True
            continue
        if in_code:
            code_buf.append(raw)
            continue

        # 表格
        if line.startswith("|"):
            if re.match(r"^\|[\s:|-]+\|$", line):     # 表头分隔行
                continue
            cells = [c.strip() for c in line.strip().strip("|").split("|")]
            table_buf.append(cells)
            continue
        else:
            flush_table()

        # 引用块
        if line.startswith(">"):
            quote_buf.append(line.lstrip(">").strip())
            continue
        else:
            flush_quote(doc, quote_buf)
            quote_buf = []

        # 空行
        if not line.strip():
            continue

        # 分隔线
        if re.match(r"^-{3,}$", line.strip()):
            add_rule(doc)
            continue

        # 标题
        m = re.match(r"^(#{1,4})\s+(.*)$", line)
        if m:
            level, text = len(m.group(1)), m.group(2).strip()
            p = doc.add_paragraph()
            pf = p.paragraph_format
            size = {1: 19, 2: 15, 3: 12.5, 4: 11}[level]
            pf.space_before = Pt({1: 0, 2: 16, 3: 12, 4: 9}[level])
            pf.space_after = Pt({1: 12, 2: 8, 3: 6, 4: 4}[level])
            pf.line_spacing = 1.25
            if level == 1:
                p.alignment = WD_ALIGN_PARAGRAPH.CENTER
            if level == 2:
                para_border(p, "bottom", "D4495E", 8, 4)
            add_inline(p, text, size,
                       BRAND if level <= 2 else INK,
                       base_bold=True,
                       cn=FONT_CN_HEAD, en=FONT_CN_HEAD)
            continue

        # 列表
        m = re.match(r"^(\s*)([-*])\s+(.*)$", line)
        if m:
            add_list_item(doc, m.group(3), False, len(m.group(1)) // 2)
            continue
        m = re.match(r"^(\s*)(\d+)\.\s+(.*)$", line)
        if m:
            add_list_item(doc, m.group(3), True, len(m.group(1)) // 2)
            continue

        # 普通段落
        p = doc.add_paragraph()
        p.paragraph_format.space_before = Pt(2)
        p.paragraph_format.space_after = Pt(6)
        add_inline(p, line.strip())

    # 收尾
    if in_code:
        add_code(doc, code_buf)
    flush_table()
    flush_quote(doc, quote_buf)

    doc.save(out)
    return out


if __name__ == "__main__":
    if len(sys.argv) < 2:
        print("用法: python scripts/md2docx.py <src.md> [out.docx]")
        sys.exit(1)
    src = sys.argv[1]
    out = sys.argv[2] if len(sys.argv) > 2 else os.path.splitext(src)[0] + ".docx"
    convert(src, out)
    print("OK ->", out)
