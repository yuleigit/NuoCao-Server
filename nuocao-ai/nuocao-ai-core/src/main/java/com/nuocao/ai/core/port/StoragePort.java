package com.nuocao.ai.core.port;

/**
 * 原件存储。默认实现在 plugin-ai 里复用 DevFileApi。
 */
public interface StoragePort {
    /** 返回 key（如 doc/{sha256}.{ext}） */
    String put(byte[] data, String ext);
    byte[] get(String key);
    void delete(String key);
}
