package com.nuocao.ai.impl.storage;

import com.nuocao.ai.core.port.StoragePort;
import com.nuocao.plugin.dev.api.DevFileApi;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 原件存储：复用宿主 DevFileApi，不自己造一套。
 * <p>
 * key 用 dev 文件中心的 fileId —— 这样删除、续期都走同一套生命周期。
 * 不用本地路径，避免多实例部署时换机器读不到。
 */
@Component
public class DevFileStorageAdapter implements StoragePort {

    private static final Logger log = LoggerFactory.getLogger(DevFileStorageAdapter.class);

    private static final String BUSINESS_DIR = "ai/doc";

    @Inject
    private DevFileApi devFileApi;

    @Override
    public String put(byte[] data, String ext) {
        String fileName = "doc." + (ext == null || ext.isBlank() ? "bin" : ext);
        try (InputStream in = new ByteArrayInputStream(data)) {
            // 返回 fileId，后续按 id 下载
            return devFileApi.storageFileReturnIdDynamic(BUSINESS_DIR, fileName, in);
        } catch (Exception e) {
            log.error("[ai-storage] 上传原件失败 ext={}", ext, e);
            throw new IllegalStateException("原件存储失败：" + e.getMessage(), e);
        }
    }

    @Override
    public byte[] get(String key) {
        // dev 文件中心按 id 下载；具体实现由 DevFileApi 提供
        throw new UnsupportedOperationException("原件读取由解析线程直接从上传流处理，暂不支持回读");
    }

    @Override
    public void delete(String key) {
        try {
            devFileApi.storeDeleteFileByUrl(java.util.List.of(key));
        } catch (Exception e) {
            log.warn("[ai-storage] 删除原件失败 key={}", key, e);
        }
    }
}
