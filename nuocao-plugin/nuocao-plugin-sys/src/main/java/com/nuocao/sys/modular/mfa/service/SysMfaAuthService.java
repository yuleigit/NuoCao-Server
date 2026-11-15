package com.nuocao.sys.modular.mfa.service;

import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.update.UpdateChain;
import com.nuocao.common.cache.CacheUtils;
import com.nuocao.common.config.NuoCaoMfaConfig;
import com.nuocao.common.exception.CommonExceptionI18n;
import com.nuocao.common.totp.TotpSecretCipher;
import com.nuocao.common.totp.TotpUtils;
import com.nuocao.sys.core.enums.NuoCaoMfaEnforcementEnum;
import com.nuocao.sys.core.utils.QrCodeUtils;
import com.nuocao.sys.modular.mfa.dto.SysMfaChallenge;
import com.nuocao.sys.modular.mfa.entity.SysMfa;
import com.nuocao.sys.modular.mfa.mapper.SysMfaMapper;
import com.nuocao.plugin.dev.api.DevConfigApi;
import com.nuocao.sys.api.dto.mfa.SysMfaBindInitDTO;
import com.nuocao.sys.api.dto.mfa.SysMfaLoginCheckDTO;
import com.nuocao.sys.api.dto.mfa.SysMfaLoginCheckParamDTO;
import com.nuocao.sys.api.dto.mfa.SysMfaStatusDTO;
import com.nuocao.sys.api.dto.mfa.SysMfaVerifyResultDTO;
import com.nuocao.sys.api.enums.mfa.SysMfaEventEnum;
import com.nuocao.sys.api.enums.mfa.SysMfaOwnerTypeEnum;
import com.nuocao.sys.api.enums.mfa.SysMfaStatusEnum;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * 2FA 认证核心服务：登录策略、动态码校验、绑定流程。
 **/
@Component
@Slf4j
public class SysMfaAuthService {

    /** 登录 2FA 开关配置项 */
    private static final String CONFIG_KEY = "account_login_2fa_verify";

    private static final String REQ_CACHE_PREFIX = "auth-mfa:req:";

    private static final String BIND_ATTEMPT_PREFIX = "auth-mfa:bind-attempt:";

    private static final String ALGORITHM = "SHA1";

    @Inject
    private SysMfaMapper sysMfaMapper;

    @Inject
    private SysMfaEventRecorder eventRecorder;

    @Inject
    private DevConfigApi devConfigApi;

    @Inject
    private CacheUtils cacheUtils;

    @Inject
    private NuoCaoMfaConfig mfaConfig;

    @Inject
    private TotpSecretCipher totpSecretCipher;

    // ======================= 登录校验 =======================

    /**
     * 登录鉴权通过后，判断是否需要 2FA。
     */
    public SysMfaLoginCheckDTO checkLogin(SysMfaLoginCheckParamDTO param) {
        SysMfaLoginCheckDTO result = new SysMfaLoginCheckDTO();

        NuoCaoMfaEnforcementEnum enforcement = currentEnforcement();
        if (enforcement == NuoCaoMfaEnforcementEnum.OFF) {
            return result;
        }

        String ownerType = requireOwnerType(param.getOwnerType());
        Long ownerId = requireOwnerId(param.getOwnerId());
        SysMfa mfa = selectMfa(param.getTenantId(), ownerType, ownerId);
        boolean active = mfa != null && Objects.equals(mfa.getStatus(), SysMfaStatusEnum.ACTIVE.getValue());

        if (active) {
            assertNotLocked(mfa);
            String reqId = createChallenge(param, ownerType, ownerId, SysMfaChallenge.PURPOSE_VERIFY, null);
            result.setNeedMfa(true);
            result.setMfaReqId(reqId);
            result.setExpiresIn(requestTtlSeconds());
            return result;
        }

        // 未绑定或已失效：只有强制开启时才要求先绑定
        if (enforcement == NuoCaoMfaEnforcementEnum.REQUIRED) {
            SysMfaBindInitDTO bind = doBeginBind(param.getTenantId(), ownerType, ownerId,
                    resolveAccount(param.getUsername(), ownerId), param.getIp(), param.getUserAgent());
            String reqId = createChallenge(param, ownerType, ownerId, SysMfaChallenge.PURPOSE_BIND, bind.getBindId());
            result.setNeedBindMfa(true);
            result.setMfaReqId(reqId);
            result.setExpiresIn(requestTtlSeconds());
            result.setBindId(bind.getBindId());
            result.setOtpauthUri(bind.getOtpauthUri());
            result.setQrCodeDataUrl(bind.getQrCodeDataUrl());
            result.setBindExpiresIn(bind.getExpiresIn());
        }
        return result;
    }

    /**
     * 校验登录动态码。成功返回登录账号与设备信息，用户由调用方在租户内重新解析。
     */
    public SysMfaVerifyResultDTO verifyLogin(String mfaReqId, String code, String ip, String userAgent) {
        SysMfaChallenge challenge = requireChallenge(mfaReqId);
        if (!SysMfaChallenge.PURPOSE_VERIFY.equals(challenge.getPurpose())) {
            throw new CommonExceptionI18n("sys.mfa.req.invalid");
        }

        String ownerType = requireOwnerType(challenge.getOwnerType());
        Long ownerId = requireOwnerId(challenge.getOwnerId());
        SysMfa mfa = selectMfa(challenge.getTenantId(), ownerType, ownerId);
        if (mfa == null || !Objects.equals(mfa.getStatus(), SysMfaStatusEnum.ACTIVE.getValue())) {
            throw new CommonExceptionI18n("sys.mfa.notBound");
        }
        assertNotLocked(mfa);

        long matchedStep = verifyCode(mfa, code);
        if (matchedStep < 0) {
            handleVerifyFailure(challenge, mfa, ip, userAgent);
            throw new CommonExceptionI18n("sys.mfa.code.error");
        }

        int offset = (int) (matchedStep - TotpUtils.currentTimeStep(mfa.getPeriodSeconds()));
        int updated = markUsed(challenge.getTenantId(), ownerType, ownerId, matchedStep, offset);
        if (updated <= 0) {
            // 同一时间步已被使用：防重放
            throw new CommonExceptionI18n("sys.mfa.replay");
        }

        cacheUtils.remove(reqCacheKey(mfaReqId));
        eventRecorder.record(challenge.getTenantId(), ownerType, ownerId, SysMfaEventEnum.VERIFY_OK,
                mfaReqId, "动态码验证通过", ip, userAgent);

        SysMfaVerifyResultDTO result = new SysMfaVerifyResultDTO();
        result.setTenantId(challenge.getTenantId());
        result.setUsername(challenge.getUsername());
        result.setDevice(challenge.getDevice());
        result.setDeviceId(challenge.getDeviceId());
        result.setMatchedStep(matchedStep);
        return result;
    }

    /**
     * 查询绑定主体 2FA 状态。
     */
    public SysMfaStatusDTO getStatus(Long tenantId, String ownerType, Long ownerId) {
        SysMfa mfa = selectMfa(tenantId, ownerType, ownerId);
        SysMfaStatusDTO result = new SysMfaStatusDTO();
        if (mfa == null) {
            result.setBound(false);
            return result;
        }
        result.setStatus(mfa.getStatus());
        result.setStatusName(statusName(mfa.getStatus()));
        result.setBound(Objects.equals(mfa.getStatus(), SysMfaStatusEnum.ACTIVE.getValue()));
        result.setActivatedAt(mfa.getActivatedAt());
        result.setLastUsedAt(mfa.getLastUsedAt());
        result.setLockedUntil(mfa.getLockedUntil());
        result.setFailedAttempts(mfa.getFailedAttempts());
        return result;
    }

    // ======================= 绑定 =======================

    /**
     * 已登录主体发起绑定。
     */
    @Transaction
    public SysMfaBindInitDTO beginBind(Long tenantId, String ownerType, Long ownerId, String ownerName,
                                       String ip, String userAgent) {
        return doBeginBind(tenantId, ownerType, ownerId, resolveAccount(ownerName, ownerId), ip, userAgent);
    }

    /**
     * 已登录主体确认绑定。
     */
    @Transaction
    public void confirmBind(Long tenantId, String ownerType, Long ownerId, String bindId, String code,
                            String ip, String userAgent) {
        doConfirmBind(tenantId, ownerType, ownerId, resolveAccount(null, ownerId), bindId, code, ip, userAgent);
    }

    /**
     * 登录流程中未绑定用户发起绑定，凭 mfaReqId 免登录。
     */
    public SysMfaBindInitDTO beginBindByLogin(String mfaReqId, String ip, String userAgent) {
        SysMfaChallenge challenge = requireChallenge(mfaReqId);
        if (!SysMfaChallenge.PURPOSE_BIND.equals(challenge.getPurpose())) {
            throw new CommonExceptionI18n("sys.mfa.req.invalid");
        }
        SysMfaBindInitDTO result = doBeginBind(challenge.getTenantId(), challenge.getOwnerType(),
                challenge.getOwnerId(), resolveAccount(challenge.getUsername(), challenge.getOwnerId()),
                ip, userAgent);
        challenge.setBindId(result.getBindId());
        cacheUtils.setObject(reqCacheKey(mfaReqId), challenge, remainSeconds(challenge));
        return result;
    }

    /**
     * 登录流程中未绑定用户确认绑定，成功后前端必须回到登录页重新登录。
     */
    @Transaction
    public void confirmBindByLogin(String mfaReqId, String bindId, String code,
                                   String ip, String userAgent) {
        SysMfaChallenge challenge = requireChallenge(mfaReqId);
        if (!SysMfaChallenge.PURPOSE_BIND.equals(challenge.getPurpose())) {
            throw new CommonExceptionI18n("sys.mfa.req.invalid");
        }
        doConfirmBind(challenge.getTenantId(), challenge.getOwnerType(), challenge.getOwnerId(),
                resolveAccount(challenge.getUsername(), challenge.getOwnerId()), bindId, code, ip, userAgent);
        cacheUtils.remove(reqCacheKey(mfaReqId));
    }

    // ======================= 内部实现 =======================

    private SysMfaBindInitDTO doBeginBind(Long tenantId, String ownerType, Long ownerId, String account,
                                          String ip, String userAgent) {
        ownerType = requireOwnerType(ownerType);
        SysMfa existing = selectMfa(tenantId, ownerType, ownerId);
        if (existing != null && Objects.equals(existing.getStatus(), SysMfaStatusEnum.ACTIVE.getValue())) {
            throw new CommonExceptionI18n("sys.mfa.alreadyBound");
        }

        NuoCaoMfaConfig.Totp totp = mfaConfig.getTotp();
        String secret = TotpUtils.generateSecret(totp.getSecretBytes());
        String bindId = UUID.randomUUID().toString().replace("-", "");
        LocalDateTime bindExpiresAt = LocalDateTime.now().plus(mfaConfig.getBindTtl());

        SysMfa mfa = new SysMfa();
        mfa.setTenantId(tenantId);
        mfa.setOwnerType(ownerType);
        mfa.setOwnerId(ownerId);
        mfa.setOwnerName(account);
        mfa.setSecretCipher(totpSecretCipher.encrypt(secret));
        mfa.setCipherVersion(totpSecretCipher.getActiveVersion());
        mfa.setStatus(SysMfaStatusEnum.PENDING.getValue());
        mfa.setAlgorithm(ALGORITHM);
        mfa.setDigits(totp.getDigits());
        mfa.setPeriodSeconds(totp.getPeriodSeconds());
        mfa.setBindId(bindId);
        mfa.setBindExpiresAt(bindExpiresAt);
        saveBinding(mfa);

        eventRecorder.record(tenantId, ownerType, ownerId, SysMfaEventEnum.BIND_INIT,
                bindId, "发起绑定", ip, userAgent);

        String otpauthUri = TotpUtils.buildOtpAuthUri(totp.getIssuer(), account, secret,
                totp.getDigits(), totp.getPeriodSeconds());
        SysMfaBindInitDTO result = new SysMfaBindInitDTO();
        result.setBindId(bindId);
        result.setOtpauthUri(otpauthUri);
        result.setQrCodeDataUrl(QrCodeUtils.toPngDataUrl(otpauthUri));
        result.setExpiresIn(Math.max(1, Duration.between(LocalDateTime.now(), bindExpiresAt).getSeconds()));
        return result;
    }

    private void doConfirmBind(Long tenantId, String ownerType, Long ownerId, String account, String bindId, String code,
                               String ip, String userAgent) {
        ownerType = requireOwnerType(ownerType);
        SysMfa mfa = selectMfa(tenantId, ownerType, ownerId);
        if (mfa == null || !Objects.equals(mfa.getStatus(), SysMfaStatusEnum.PENDING.getValue())
                || !Objects.equals(mfa.getBindId(), bindId)) {
            throw new CommonExceptionI18n("sys.mfa.bind.notPending");
        }
        if (mfa.getBindExpiresAt() == null || mfa.getBindExpiresAt().isBefore(LocalDateTime.now())) {
            throw new CommonExceptionI18n("sys.mfa.bind.expired");
        }

        String attemptKey = BIND_ATTEMPT_PREFIX + bindId;
        int usedAttempts = valueOrZero(cacheUtils.get(attemptKey, Integer.class));
        int maxAttempts = mfaConfig.getTotp().getMaxFailedAttempts();
        if (usedAttempts >= maxAttempts) {
            throw new CommonExceptionI18n("sys.mfa.attempt.limit");
        }

        long matchedStep = verifyCode(mfa, code);
        if (matchedStep < 0) {
            cacheUtils.setObject(attemptKey, usedAttempts + 1, Math.max(1, remainSeconds(mfa.getBindExpiresAt())));
            eventRecorder.record(tenantId, ownerType, ownerId, SysMfaEventEnum.BIND_FAIL,
                    bindId, "绑定验证码校验失败", ip, userAgent);
            throw new CommonExceptionI18n("sys.mfa.code.error");
        }

        int updated = activateBinding(tenantId, ownerType, ownerId, bindId, matchedStep, account);
        if (updated <= 0) {
            throw new CommonExceptionI18n("sys.mfa.bind.expired");
        }
        cacheUtils.remove(attemptKey);
        eventRecorder.record(tenantId, ownerType, ownerId, SysMfaEventEnum.BIND_CONFIRM,
                bindId, "绑定成功", ip, userAgent);
    }

    /**
     * 校验动态码，返回命中的时间步；失败返回 -1。
     */
    private long verifyCode(SysMfa mfa, String code) {
        String secret;
        try {
            secret = totpSecretCipher.decrypt(mfa.getSecretCipher());
        } catch (Exception e) {
            log.error("解密 2FA secret 失败，tenantId={}, ownerId={}", mfa.getTenantId(), mfa.getOwnerId(), e);
            throw new CommonExceptionI18n("sys.mfa.data.error");
        }
        return TotpUtils.verify(secret, code, 0L,
                mfa.getDigits(), mfa.getPeriodSeconds(), mfaConfig.getTotp().getWindow());
    }

    private void handleVerifyFailure(SysMfaChallenge challenge, SysMfa mfa,
                                     String ip, String userAgent) {
        int maxAttempts = mfaConfig.getTotp().getMaxFailedAttempts();
        int usedAttempts = challenge.getAttempts() + 1;
        challenge.setAttempts(usedAttempts);

        int existingFailures = valueOrZero(mfa.getFailedAttempts());
        boolean lockExpired = mfa.getLockedUntil() != null && mfa.getLockedUntil().isBefore(LocalDateTime.now());
        int totalFailures = (lockExpired ? 0 : existingFailures) + 1;
        boolean shouldLock = totalFailures >= maxAttempts;
        LocalDateTime lockedUntil = shouldLock
                ? LocalDateTime.now().plus(mfaConfig.getTotp().getLockDuration())
                : null;

        incrementFailure(challenge.getTenantId(), challenge.getOwnerType(), challenge.getOwnerId(), maxAttempts, lockedUntil);
        eventRecorder.record(challenge.getTenantId(), challenge.getOwnerType(), challenge.getOwnerId(),
                shouldLock ? SysMfaEventEnum.LOCKED : SysMfaEventEnum.VERIFY_FAIL,
                challenge.getReqId(), shouldLock ? "连续失败次数过多，已锁定" : "动态码校验失败", ip, userAgent);

        if (usedAttempts >= maxAttempts || shouldLock) {
            cacheUtils.remove(reqCacheKey(challenge.getReqId()));
        } else {
            cacheUtils.setObject(reqCacheKey(challenge.getReqId()), challenge, remainSeconds(challenge));
        }
    }

    private SysMfa selectMfa(Long tenantId, String ownerType, Long ownerId) {
        return sysMfaMapper.selectOneByQuery(new QueryWrapper()
                .eq(SysMfa::getTenantId, tenantId)
                .eq(SysMfa::getOwnerType, requireOwnerType(ownerType))
                .eq(SysMfa::getOwnerId, ownerId));
    }

    /**
     * 发起绑定时写入或覆盖绑定记录，保证同一用户只有一条记录。
     */
    private void saveBinding(SysMfa mfa) {
        if (selectMfa(mfa.getTenantId(), mfa.getOwnerType(), mfa.getOwnerId()) == null) {
            mfa.setLastAcceptedStep(-1L);
            mfa.setClockOffsetSteps(0);
            mfa.setFailedAttempts(0);
            mfa.setDeleteFlag(0);
            sysMfaMapper.insert(mfa);
            return;
        }
        UpdateChain.of(SysMfa.class)
                .set(SysMfa::getOwnerName, mfa.getOwnerName())
                .set(SysMfa::getSecretCipher, mfa.getSecretCipher())
                .set(SysMfa::getCipherVersion, mfa.getCipherVersion())
                .set(SysMfa::getStatus, mfa.getStatus())
                .set(SysMfa::getAlgorithm, mfa.getAlgorithm())
                .set(SysMfa::getDigits, mfa.getDigits())
                .set(SysMfa::getPeriodSeconds, mfa.getPeriodSeconds())
                .set(SysMfa::getLastAcceptedStep, -1L)
                .set(SysMfa::getClockOffsetSteps, 0)
                .set(SysMfa::getRecoveryHashes, null)
                .set(SysMfa::getFailedAttempts, 0)
                .set(SysMfa::getLockedUntil, null)
                .set(SysMfa::getBindId, mfa.getBindId())
                .set(SysMfa::getBindExpiresAt, mfa.getBindExpiresAt())
                .set(SysMfa::getActivatedAt, null)
                .set(SysMfa::getLastUsedAt, null)
                .set(SysMfa::getUpdateUser, mfa.getOwnerName())
                .set(SysMfa::getUpdateTime, LocalDateTime.now())
                .where(SysMfa::getTenantId).eq(mfa.getTenantId())
                .and(SysMfa::getOwnerType).eq(mfa.getOwnerType())
                .and(SysMfa::getOwnerId).eq(mfa.getOwnerId())
                .update();
    }

    /**
     * 绑定确认：只有 PENDING 且 bindId 匹配时才允许激活。
     */
    private int activateBinding(Long tenantId, String ownerType, Long ownerId, String bindId, long step, String updateUser) {
        LocalDateTime now = LocalDateTime.now();
        boolean updated = UpdateChain.of(SysMfa.class)
                .set(SysMfa::getStatus, SysMfaStatusEnum.ACTIVE.getValue())
                .set(SysMfa::getLastAcceptedStep, step)
                .set(SysMfa::getClockOffsetSteps, 0)
                .set(SysMfa::getActivatedAt, now)
                .set(SysMfa::getBindId, null)
                .set(SysMfa::getBindExpiresAt, null)
                .set(SysMfa::getFailedAttempts, 0)
                .set(SysMfa::getLockedUntil, null)
                .set(SysMfa::getUpdateUser, updateUser)
                .set(SysMfa::getUpdateTime, now)
                .where(SysMfa::getTenantId).eq(tenantId)
                .and(SysMfa::getOwnerType).eq(ownerType)
                .and(SysMfa::getOwnerId).eq(ownerId)
                .and(SysMfa::getStatus).eq(SysMfaStatusEnum.PENDING.getValue())
                .and(SysMfa::getBindId).eq(bindId)
                .update();
        return updated ? 1 : 0;
    }

    /**
     * 验证通过：last_accepted_step 单调递增，天然防重放。
     */
    private int markUsed(Long tenantId, String ownerType, Long ownerId, long step, int offset) {
        LocalDateTime now = LocalDateTime.now();
        boolean updated = UpdateChain.of(SysMfa.class)
                .set(SysMfa::getLastAcceptedStep, step)
                .set(SysMfa::getLastUsedAt, now)
                .set(SysMfa::getFailedAttempts, 0)
                .set(SysMfa::getLockedUntil, null)
                .set(SysMfa::getClockOffsetSteps, offset)
                .set(SysMfa::getUpdateTime, now)
                .where(SysMfa::getTenantId).eq(tenantId)
                .and(SysMfa::getOwnerType).eq(ownerType)
                .and(SysMfa::getOwnerId).eq(ownerId)
                .and(SysMfa::getStatus).eq(SysMfaStatusEnum.ACTIVE.getValue())
                .and(SysMfa::getLastAcceptedStep).lt(step)
                .update();
        return updated ? 1 : 0;
    }

    /**
     * 验证失败计数，用失败次数做乐观锁避免并发覆盖，达到上限时锁定。
     */
    private void incrementFailure(Long tenantId, String ownerType, Long ownerId, int maxAttempts, LocalDateTime lockedUntil) {
        for (int i = 0; i < 3; i++) {
            SysMfa current = selectMfa(tenantId, ownerType, ownerId);
            if (current == null) {
                return;
            }
            int previous = valueOrZero(current.getFailedAttempts());
            boolean updated = UpdateChain.of(SysMfa.class)
                    .set(SysMfa::getFailedAttempts, previous + 1)
                    .set(SysMfa::getLockedUntil, previous + 1 >= maxAttempts ? lockedUntil : current.getLockedUntil())
                    .set(SysMfa::getUpdateTime, LocalDateTime.now())
                    .where(SysMfa::getTenantId).eq(tenantId)
                    .and(SysMfa::getOwnerType).eq(ownerType)
                    .and(SysMfa::getOwnerId).eq(ownerId)
                    .and(SysMfa::getFailedAttempts).eq(previous)
                    .update();
            if (updated) {
                return;
            }
        }
    }

    private String createChallenge(SysMfaLoginCheckParamDTO param, String ownerType, Long ownerId,
                                   String purpose, String bindId) {
        SysMfaChallenge challenge = new SysMfaChallenge();
        challenge.setReqId(UUID.randomUUID().toString().replace("-", ""));
        challenge.setTenantId(param.getTenantId());
        challenge.setOwnerType(requireOwnerType(ownerType));
        challenge.setOwnerId(ownerId);
        challenge.setUsername(param.getUsername());
        challenge.setDevice(param.getDevice());
        challenge.setDeviceId(param.getDeviceId());
        challenge.setPurpose(purpose);
        challenge.setBindId(bindId);
        challenge.setIp(param.getIp());
        challenge.setUserAgent(param.getUserAgent());
        challenge.setExpireAt(System.currentTimeMillis() + requestTtlSeconds() * 1000L);
        challenge.setAttempts(0);
        cacheUtils.setObject(reqCacheKey(challenge.getReqId()), challenge, requestTtlSeconds());
        return challenge.getReqId();
    }

    private SysMfaChallenge requireChallenge(String mfaReqId) {
        if (mfaReqId == null || mfaReqId.isBlank()) {
            throw new CommonExceptionI18n("sys.mfa.req.invalid");
        }
        SysMfaChallenge challenge = cacheUtils.get(reqCacheKey(mfaReqId), SysMfaChallenge.class);
        if (challenge == null) {
            throw new CommonExceptionI18n("sys.mfa.req.expired");
        }
        if (challenge.getExpireAt() <= System.currentTimeMillis()) {
            cacheUtils.remove(reqCacheKey(mfaReqId));
            throw new CommonExceptionI18n("sys.mfa.req.expired");
        }
        return challenge;
    }

    private void assertNotLocked(SysMfa mfa) {
        if (mfa.getLockedUntil() == null || mfa.getLockedUntil().isBefore(LocalDateTime.now())) {
            return;
        }
        long minutes = Math.max(1, ChronoUnit.MINUTES.between(LocalDateTime.now(), mfa.getLockedUntil()) + 1);
        throw new CommonExceptionI18n("sys.mfa.locked", minutes);
    }

    private NuoCaoMfaEnforcementEnum currentEnforcement() {
        Integer value = devConfigApi.getIntegerValue(CONFIG_KEY, NuoCaoMfaEnforcementEnum.OFF.getValue());
        return NuoCaoMfaEnforcementEnum.ofValue(value);
    }

    private int requestTtlSeconds() {
        return (int) Math.max(1, mfaConfig.getRequestTtl().getSeconds());
    }

    private int remainSeconds(SysMfaChallenge challenge) {
        return Math.max(1, (int) ((challenge.getExpireAt() - System.currentTimeMillis()) / 1000));
    }

    private int remainSeconds(LocalDateTime expiresAt) {
        return Math.max(1, (int) Duration.between(LocalDateTime.now(), expiresAt).getSeconds());
    }

    private String reqCacheKey(String reqId) {
        return REQ_CACHE_PREFIX + reqId;
    }

    private String resolveAccount(String username, Long ownerId) {
        return username == null || username.isBlank() ? String.valueOf(ownerId) : username;
    }

    private String requireOwnerType(String ownerType) {
        if (SysMfaOwnerTypeEnum.ofValue(ownerType) == null) {
            throw new CommonExceptionI18n("sys.mfa.req.invalid");
        }
        return ownerType;
    }

    private Long requireOwnerId(Long ownerId) {
        if (ownerId == null) {
            throw new CommonExceptionI18n("sys.mfa.req.invalid");
        }
        return ownerId;
    }

    private int valueOrZero(Integer value) {
        return value == null ? 0 : value;
    }

    private String statusName(Integer status) {
        SysMfaStatusEnum statusEnum = SysMfaStatusEnum.ofValue(status);
        if (statusEnum == null) {
            return "";
        }
        switch (statusEnum) {
            case PENDING:
                return "绑定中";
            case ACTIVE:
                return "已启用";
            case DISABLED:
                return "已失效";
            default:
                return "";
        }
    }
}
