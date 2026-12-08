package com.nju.lawarg.export.api;

import com.nju.lawarg.common.port.FileStore;
import com.nju.lawarg.export.application.ExportService;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/files")
public class FileController {

    private final ExportService exports;

    public FileController(ExportService exports) {
        this.exports = exports;
    }

    /** 文件只能通过受控文件 ID 访问；每次下载都重新核对业务归属与有效性。 */
    @GetMapping("/{id}/download")
    public ResponseEntity<byte[]> download(@PathVariable UUID id) {
        FileStore.StoredFile meta = exports.downloadFile(id);
        byte[] bytes = exports.downloadBytes(id);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(meta.mediaType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(meta.originalName(), StandardCharsets.UTF_8).build().toString())
                .body(bytes);
    }
}
