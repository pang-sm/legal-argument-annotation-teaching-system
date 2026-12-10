package com.nju.lawarg.task.application;

import com.nju.lawarg.common.ErrorCodes;

import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.CodePoints;
import org.springframework.stereotype.Component;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.List;

@Component
public class TxtDocumentParser implements DocumentParser {

    @Override
    public boolean supports(String filename, String mediaType) {
        String lower = filename == null ? "" : filename.toLowerCase();
        return lower.endsWith(".txt") || "text/plain".equalsIgnoreCase(mediaType);
    }

    @Override
    public ParsedText parse(byte[] bytes, String filename) {
        String text;
        String note;
        try {
            text = decodeStrict(bytes, StandardCharsets.UTF_8);
            note = "TXT / UTF-8";
        } catch (CharacterCodingException e) {
            try {
                text = decodeStrict(bytes, Charset.forName("GB18030"));
                note = "TXT / GB18030（UTF-8 解码失败后回退）";
            } catch (CharacterCodingException e2) {
                throw ApiException.unprocessable(ErrorCodes.DECODE_FAILED, "文本文件编码无法识别");
            }
        }
        if (text.startsWith("﻿")) {
            text = text.substring(1);
        }
        text = CodePoints.normalizeNewlines(text);
        if (text.isBlank()) {
            throw ApiException.unprocessable(ErrorCodes.EMPTY_DOCUMENT, "文书正文为空");
        }
        return new ParsedText(text, note, List.of());
    }

    private static String decodeStrict(byte[] bytes, Charset charset) throws CharacterCodingException {
        return charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString();
    }
}
