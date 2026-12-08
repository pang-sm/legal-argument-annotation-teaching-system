package com.nju.lawarg.common.port;

import java.util.UUID;

/**
 * 私有文件存储端口。业务调用方负责先做授权，再通过文件 ID 读取；
 * 对外接口永不暴露磁盘路径。
 */
public interface FileStore {

    record StoredFile(UUID id, String originalName, String mediaType, String sha256,
                      long byteSize, UUID ownerId) {
    }

    StoredFile store(byte[] data, String originalName, String mediaType, UUID ownerId);

    byte[] load(UUID fileId);

    StoredFile meta(UUID fileId);
}
