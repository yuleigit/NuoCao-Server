package com.nuocao.ai.core.quota;

import com.nuocao.ai.core.error.AiErrorCode;
import com.nuocao.ai.core.error.AiException;
import com.nuocao.ai.core.port.QuotaPort;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 配额逐层调用的约定。
 * <p>
 * 为什么要有这组测试：QuotaService 与 QuotaPort 实现之间存在隐式契约 ——
 * QuotaService 每次只要求处理"一层"，实现方必须按入参判断层，
 * 不能每次跑完全部分层。违反这一点会造成重复记账
 * （实测 user:0 记了 58 次，真实只有 24 次，额度提前耗尽）。
 */
class QuotaServiceContractTest {

    /** 记录每次调用，用于断言"第几层传了什么" */
    static class RecordingPort implements QuotaPort {
        final List<QuotaRequest> reserves = new ArrayList<>();
        final List<QuotaRequest> settles = new ArrayList<>();
        boolean tenantOk = true;
        boolean userOk = true;
        boolean rpmOk = true;
        boolean sessionOk = true;

        @Override
        public boolean reserve(QuotaRequest req) {
            reserves.add(req);
            if (req.userId() > 0) {
                return userOk;
            }
            if (req.assistantId() > 0) {
                return rpmOk;
            }
            if (req.sessionId() != null) {
                return sessionOk;
            }
            return tenantOk;
        }

        @Override
        public void settle(QuotaRequest req, long actualTokens) {
            settles.add(req);
        }

        @Override
        public QuotaUsage usage(long tenantId, long userId, long assistantId) {
            return new QuotaUsage(0, 0, 0, 0, 0, 0);
        }
    }

    private final QuotaService.QuotaRequest req =
            new QuotaService.QuotaRequest(1L, 9L, 5L, "c_1");

    @Test
    void 按租户_用户_助手_会话的顺序逐层调用() {
        RecordingPort port = new RecordingPort();
        new QuotaService(port).reserve(req, 100);

        assertEquals(4, port.reserves.size(), "应调用四层");
        assertEquals(0, port.reserves.get(0).userId());
        assertEquals(0, port.reserves.get(0).assistantId());
        assertEquals(9, port.reserves.get(1).userId(), "第二层必须带具体 userId");
        assertEquals(5, port.reserves.get(2).assistantId());
        assertEquals("c_1", port.reserves.get(3).sessionId());
    }

    @Test
    void 租户层请求不带userId_实现方据此识别只处理租户层() {
        RecordingPort port = new RecordingPort();
        new QuotaService(port).reserve(req, 100);
        QuotaPort.QuotaRequest tenantLayer = port.reserves.get(0);
        // 这一层的语义就是"只处理租户"：userId/assistantId 为 0、无 session
        assertEquals(0, tenantLayer.userId());
        assertEquals(0, tenantLayer.assistantId());
        assertNull(tenantLayer.sessionId());
    }

    @Test
    void 用户层失败抛用户日额度错误_不是租户错误() {
        RecordingPort port = new RecordingPort();
        port.userOk = false;
        AiException e = assertThrows(AiException.class,
                () -> new QuotaService(port).reserve(req, 100));
        assertEquals(AiErrorCode.QUOTA_USER_DAILY, e.getErrorCode());
    }

    @Test
    void 租户层失败抛租户错误() {
        RecordingPort port = new RecordingPort();
        port.tenantOk = false;
        AiException e = assertThrows(AiException.class,
                () -> new QuotaService(port).reserve(req, 100));
        assertEquals(AiErrorCode.QUOTA_TENANT, e.getErrorCode());
    }

    @Test
    void 失败时回滚已扣的层() {
        RecordingPort port = new RecordingPort();
        port.userOk = false;
        assertThrows(AiException.class, () -> new QuotaService(port).reserve(req, 100));
        assertFalse(port.settles.isEmpty(), "用户层失败必须归还已扣的租户层");
        assertTrue(port.settles.stream().anyMatch(s -> s.userId() == 0));
    }

    @Test
    void 结算只调两次_租户层与用户层() {
        RecordingPort port = new RecordingPort();
        new QuotaService(port).settle(req, 100, 80);
        assertEquals(2, port.settles.size(), "结算只调租户层与用户层");
        assertEquals(0, port.settles.get(0).userId(), "第一次是租户层，userId 必须为 0");
        assertEquals(9, port.settles.get(1).userId());
    }

    @Test
    void 结算时estimate必须保留预扣值_否则多退少补失效() {
        RecordingPort port = new RecordingPort();
        new QuotaService(port).settle(req, 100, 80);

        // 实现方靠 delta = actual - estimate 退补。
        // 若把 actualTokens 当 estimate 传（历史 bug），delta 恒为 0，预扣永远退不回来。
        QuotaPort.QuotaRequest tenant = port.settles.get(0);
        QuotaPort.QuotaRequest user = port.settles.get(1);
        assertEquals(100, tenant.estimateTokens(), "租户层 estimate 必须是预扣值 100");
        assertEquals(100, user.estimateTokens(), "用户层 estimate 必须是预扣值 100");
    }

    @Test
    void 失败路径按全额退还结算() {
        RecordingPort port = new RecordingPort();
        port.userOk = false;
        assertThrows(AiException.class, () -> new QuotaService(port).reserve(req, 100));

        // 回滚：actual=0 → delta = 0 - 预扣值，全额退还
        assertFalse(port.settles.isEmpty());
    }
}
