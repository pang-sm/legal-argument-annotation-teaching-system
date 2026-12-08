package com.nju.lawarg.bootstrap;

import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.Hashes;
import com.nju.lawarg.common.port.FileStore;
import com.nju.lawarg.identity.infrastructure.AccountRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.UUID;

/**
 * 私有文件存储：文件写入非公开目录，数据库只保存内容哈希与元数据。
 * 对外只通过受控文件 ID 访问，不暴露磁盘路径。
 */
@Component
public class FileStorage implements FileStore {

    private final JdbcTemplate jdbc;
    private final Path root;

    public FileStorage(JdbcTemplate jdbc, @Value("${lawarg.storage.dir:./data/storage}") String dir) {
        this.jdbc = jdbc;
        this.root = Path.of(dir).toAbsolutePath().normalize();
        try {
            Files.createDirectories(root.resolve("files"));
        } catch (IOException e) {
            throw new IllegalStateException("无法创建文件存储目录: " + root, e);
        }
    }

    @Override
    public StoredFile store(byte[] data, String originalName, String mediaType, UUID ownerId) {
        UUID id = UUID.randomUUID();
        String key = id.toString();
        Path target = root.resolve("files").resolve(key);
        try {
            Path temp = Files.createTempFile(root.resolve("files"), "upload-", ".tmp");
            Files.write(temp, data);
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException("文件写入失败", e);
        }
        String hash = Hashes.sha256(data);
        jdbc.update("""
                insert into file_object (id, storage_key, original_name, media_type, sha256, byte_size,
                                         owner_id, state)
                values (?, ?, ?, ?, ?, ?, ?, 'ACTIVE')
                """, id, key, sanitize(originalName), mediaType, hash, (long) data.length, ownerId);
        return new StoredFile(id, sanitize(originalName), mediaType, hash, data.length, ownerId);
    }

    @Override
    public byte[] load(UUID fileId) {
        StoredFile meta = meta(fileId);
        Path path = root.resolve("files").resolve(fileId.toString());
        if (!Files.exists(path)) {
            throw ApiException.notFound("文件不存在");
        }
        try {
            return Files.readAllBytes(path);
        } catch (IOException e) {
            throw new UncheckedIOException("文件读取失败", e);
        }
    }

    @Override
    public StoredFile meta(UUID fileId) {
        List<StoredFile> rows = jdbc.query("select * from file_object where id = ? and state = 'ACTIVE'",
                (rs, i) -> new StoredFile(
                        rs.getObject("id", UUID.class), rs.getString("original_name"),
                        rs.getString("media_type"), rs.getString("sha256"),
                        rs.getLong("byte_size"), rs.getObject("owner_id", UUID.class)),
                fileId);
        return rows.stream().findFirst().orElseThrow(() -> ApiException.notFound("文件不存在"));
    }

    /** 去除路径分隔符与控制字符，避免文件名注入。 */
    private static String sanitize(String name) {
        if (name == null || name.isBlank()) {
            return "file";
        }
        String cleaned = name.replace('\\', '_').replace('/', '_').replace("\u0000", "");
        cleaned = cleaned.replaceAll("[\\p{Cntrl}]", "");
        return cleaned.length() > 200 ? cleaned.substring(0, 200) : cleaned;
    }
}
