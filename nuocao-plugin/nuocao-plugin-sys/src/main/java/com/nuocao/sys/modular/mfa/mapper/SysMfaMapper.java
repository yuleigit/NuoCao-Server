package com.nuocao.sys.modular.mfa.mapper;

import com.nuocao.common.mapper.BaseMapperX;
import com.nuocao.sys.modular.mfa.entity.SysMfa;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

/**
 * 2FA 绑定 Mapper。
 * <p>表主键为 (tenant_id, owner_type, owner_id)，查询统一使用 QueryWrapper，
 * 需要把字段显式置为 null 的更新在 XML 中手写 SQL。
 * <p>注意：GraalVM native 镜像不允许运行期定义类，MyBatis-Flex 的 UpdateChain 依赖
 * javassist 动态生成代理类，在 native 下必然抛 UnsupportedOperationException，禁止使用。
 **/
public interface SysMfaMapper extends BaseMapperX<SysMfa> {

    /**
     * 覆盖已有绑定记录（重新发起绑定），含多个需置 null 的字段。
     *
     * @param mfa 绑定信息，tenantId/ownerType/ownerId 作为定位条件
     * @param now 更新时间
     * @return 影响行数
     */
    int overwriteBinding(@Param("m") SysMfa mfa, @Param("now") LocalDateTime now);

    /**
     * 绑定确认：仅 PENDING 且 bindId 匹配时激活。
     *
     * @return 影响行数
     */
    int activateBinding(@Param("tenantId") Long tenantId,
                        @Param("ownerType") String ownerType,
                        @Param("ownerId") Long ownerId,
                        @Param("bindId") String bindId,
                        @Param("step") long step,
                        @Param("updateUser") String updateUser,
                        @Param("activeStatus") Integer activeStatus,
                        @Param("pendingStatus") Integer pendingStatus,
                        @Param("now") LocalDateTime now);

    /**
     * 验证通过：last_accepted_step 单调递增，天然防重放。
     *
     * @return 影响行数
     */
    int markUsed(@Param("tenantId") Long tenantId,
                 @Param("ownerType") String ownerType,
                 @Param("ownerId") Long ownerId,
                 @Param("step") long step,
                 @Param("offset") int offset,
                 @Param("activeStatus") Integer activeStatus,
                 @Param("now") LocalDateTime now);

    /**
     * 校验失败计数：以 failed_attempts 原值为条件做乐观锁，达到上限时写入锁定时间。
     *
     * @return 影响行数
     */
    int incrementFailure(@Param("tenantId") Long tenantId,
                         @Param("ownerType") String ownerType,
                         @Param("ownerId") Long ownerId,
                         @Param("next") int next,
                         @Param("lockedUntil") LocalDateTime lockedUntil,
                         @Param("previous") int previous,
                         @Param("now") LocalDateTime now);

    /**
     * 管理员重置失败次数并解锁。
     *
     * @return 影响行数
     */
    int resetLock(@Param("tenantId") Long tenantId,
                  @Param("ownerType") String ownerType,
                  @Param("ownerId") Long ownerId,
                  @Param("updateUser") String updateUser,
                  @Param("now") LocalDateTime now);

    /**
     * 管理员失效绑定。
     *
     * @return 影响行数
     */
    int disableBinding(@Param("tenantId") Long tenantId,
                       @Param("ownerType") String ownerType,
                       @Param("ownerId") Long ownerId,
                       @Param("disabledStatus") Integer disabledStatus,
                       @Param("updateUser") String updateUser,
                       @Param("now") LocalDateTime now);
}
