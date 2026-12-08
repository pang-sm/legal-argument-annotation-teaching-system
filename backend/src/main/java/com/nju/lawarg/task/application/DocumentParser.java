package com.nju.lawarg.task.application;

import com.nju.lawarg.common.ApiException;

import java.util.List;

/**
 * 文书解析端口。解析失败必须给出明确失败，不得创建“可正式标注”的空文书。
 * 扫描件 PDF 只保留文件并提示无文本层，不引入未经确认的 OCR 能力。
 */
public interface DocumentParser {

    record ParsedText(String text, String parseNote, List<String> warnings) {
    }

    boolean supports(String filename, String mediaType);

    ParsedText parse(byte[] bytes, String filename);

    default ApiException unsupported() {
        return ApiException.unsupportedMedia("仅支持 TXT、DOCX 与含文本层的 PDF");
    }
}
