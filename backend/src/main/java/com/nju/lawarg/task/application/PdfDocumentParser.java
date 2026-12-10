package com.nju.lawarg.task.application;

import com.nju.lawarg.common.ErrorCodes;

import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.CodePoints;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

import java.util.List;

/** 仅支持含文本层的 PDF；扫描件返回明确失败，不做 OCR。 */
@Component
public class PdfDocumentParser implements DocumentParser {

    @Override
    public boolean supports(String filename, String mediaType) {
        String lower = filename == null ? "" : filename.toLowerCase();
        return lower.endsWith(".pdf") || "application/pdf".equalsIgnoreCase(mediaType);
    }

    @Override
    public ParsedText parse(byte[] bytes, String filename) {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            if (document.isEncrypted()) {
                throw ApiException.unprocessable(ErrorCodes.PDF_ENCRYPTED, "PDF 已加密，无法抽取文本");
            }
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            String text = CodePoints.normalizeNewlines(stripper.getText(document)).strip();
            if (CodePoints.length(text) < 20) {
                throw ApiException.unprocessable(ErrorCodes.PDF_NO_TEXT_LAYER,
                        "PDF 无可抽取文本层（可能是扫描件）；系统不提供 OCR");

            }
            return new ParsedText(text, "PDF / PDFBox 文本层抽取", List.of());
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw ApiException.unprocessable(ErrorCodes.PARSE_FAILED, "PDF 解析失败：" + e.getMessage());
        }
    }
}
