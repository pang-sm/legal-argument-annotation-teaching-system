package com.nju.lawarg.common.port;

import java.util.List;

/** Extracts text from an uploaded document without executing its contents. */
public interface TextDocumentParser {
    record ParsedText(String text, String parseNote, List<String> warnings) {
    }

    boolean supports(String filename, String mediaType);

    ParsedText parse(byte[] bytes, String filename);
}
