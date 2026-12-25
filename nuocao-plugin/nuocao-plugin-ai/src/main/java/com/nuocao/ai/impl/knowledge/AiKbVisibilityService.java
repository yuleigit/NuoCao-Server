package com.nuocao.ai.impl.knowledge;

import com.nuocao.ai.modular.knowledge.entity.AiKb;
import com.nuocao.ai.modular.knowledge.mapper.AiKbMapper;
import com.nuocao.common.mapper.LambdaQueryWrapperX;
import com.nuocao.data.access.tenant.annotation.TenantIgnore;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.util.Arrays;
import java.util.List;

/**
 * 知识库可见性：唯一允许跨租户读取的入口。
 * <p>
 * 三条纪律（见 03 1.3）：
 * 1. TenantIgnore 只允许出现在本类
 * 2. 用了就必须显式写 tenant_id 条件
 * 3. 检索 SQL 同理
 * <p>
 * 官方库就是「系统租户」自己的库，不是 tenant_id=0 的魔法值。
 */
@Component
public class AiKbVisibilityService {

    @Inject
    private AiKbMapper kbMapper;

    /**
     * 当前租户可见的知识库 = 本租户库 + 官方库（系统租户，可配置）。
     *
     * @param officialTenantId 官方库所属租户；null 表示不启用官方库
     */
    @TenantIgnore
    public List<AiKb> listVisible(long currentTenantId, Long officialTenantId) {
        return query(null, currentTenantId, officialTenantId);
    }

    /**
     * 校验一组 kbId 是否都在可见范围内。
     * 显式指定但全被过滤 -> 返回空列表（不退回全库）。
     */
    @TenantIgnore
    public List<AiKb> filterAllowed(List<Long> kbIds, long currentTenantId, Long officialTenantId) {
        if (kbIds == null || kbIds.isEmpty()) {
            return List.of();
        }
        return query(kbIds, currentTenantId, officialTenantId);
    }

    private List<AiKb> query(List<Long> kbIds, long currentTenantId, Long officialTenantId) {
        LambdaQueryWrapperX<AiKb> qw = new LambdaQueryWrapperX<>();
        if (kbIds != null && !kbIds.isEmpty()) {
            qw.in(AiKb::getId, kbIds);
        }
        if (officialTenantId == null || officialTenantId == currentTenantId) {
            qw.eq(AiKb::getTenantId, currentTenantId);
        } else {
            qw.in(AiKb::getTenantId, Arrays.asList(currentTenantId, officialTenantId));
        }
        return kbMapper.selectListByQuery(qw);
    }
}
