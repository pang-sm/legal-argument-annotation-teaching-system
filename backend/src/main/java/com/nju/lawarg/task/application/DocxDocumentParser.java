package com.nju.lawarg.task.application;

import com.nju.lawarg.common.ErrorCodes;

import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.CodePoints;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * DOCX 解析只读取正文文本，不执行宏、不解析外部链接。
 * 段落与表格按文档顺序展开，保持原文换行结构。
 */
@Component
public class DocxDocumentParser implements DocumentParser {

    @Override
    public boolean supports(String filename, String mediaType) {
        String lower = filename == null ? "" : filename.toLowerCase();
        return lower.endsWith(".docx")
                || "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                .equalsIgnoreCase(mediaType);
    }

    @Override
    public ParsedText parse(byte[] bytes, String filename) {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            List<String> lines = new ArrayList<>();
            List<String> warnings = new ArrayList<>();
            for (IBodyElement element : doc.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    lines.add(paragraph.getText());
                } else if (element instanceof XWPFTable table) {
                    for (XWPFTableRow row : table.getRows()) {
                        List<String> cells = new ArrayList<>();
                        for (XWPFTableCell cell : row.getTableCells()) {
                            cells.add(cell.getText().replace("\n", " ").trim());
                        }
                        lines.add(String.join(" ", cells));
                    }
                    warnings.add("表格内容按行展开，可能影响原有版式");
                }
            }
            String text = CodePoints.normalizeNewlines(String.join("\n", lines)).strip();
            if (text.isBlank()) {
                throw ApiException.unprocessable(ErrorCodes.EMPTY_DOCUMENT, "DOCX 未抽取到正文文本");
            }
            return new ParsedText(text, "DOCX / Apache POI 正文抽取", warnings);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw ApiException.unprocessable(ErrorCodes.PARSE_FAILED, "DOCX 解析失败：" + e.getMessage());
        }
    }
}
