package com.nuocao.ai.core.chat;

import com.nuocao.ai.core.model.Citation;
import com.nuocao.ai.core.model.Message;

import java.util.List;

/**
 * 对话输出接口。core 只调这里，不关心是 SSE、同步响应还是测试替身。
 */
public interface ChatSink {

    /** 会话元信息。必须在调模型之前发出。 */
    void meta(String sessionId, String messageId, Long versionId);

    /** 引用列表。在第一个 delta 之前。 */
    void citation(List<Citation> citations);

    /** 纯增量文本。 */
    void delta(String text);

    /** 正常结束。与 error 互斥，只调其一。 */
    void done(String messageId, int promptTokens, int completionTokens, String finishReason);

    /** 失败。与 done 互斥。 */
    void error(int code, String message);

    /**
     * 拒答（走兜底话术，不算错误）。
     * <p>
     * rejectCode 说明为什么拒，前端据此给不同提示：
     * <ul>
     *   <li>{@code sensitive} —— 输入命中敏感词</li>
     *   <li>{@code out_of_scope} —— 检索到了候选但全部与问题无关（域外）</li>
     *   <li>{@code no_retrieval} —— 完全没有召回，且教材也覆盖不到</li>
     * </ul>
     *
     * @param rejectCode 拒答原因码，不可为空
     * @param reason     给用户看的兜底话术
     */
    void rejected(String rejectCode, String reason);

    /** 已组装好的历史消息（供落库与调试）。 */
    default void assembled(List<Message> messages) {
    }

    /**
     * 技能执行态（P-A2）。
     * <p>
     * 默认空实现：既有实现类（SSE 写入器、预览 sink、测试替身）不改也能编译。
     * 前端未处理该事件时会被静默忽略，因此新增它对旧前端向后兼容。
     *
     * @param event 见 {@link SkillEvent}
     */
    default void skill(SkillEvent event) {
    }

    /**
     * 前端 UI 提示（P-B1）。
     * <p>
     * 只表达界面意图，<b>不回灌模型</b>。
     */
    default void uiHint(String type, String paramsJson) {
    }

    /**
     * 技能执行事件。
     *
     * @param callId  模型给的 tool_call id
     * @param skill   技能编码
     * @param status  running / success / failure / denied / pending_confirm
     * @param message 简短说明（失败原因；不装堆栈）
     * @param payload 附加数据（pending_confirm 时带 pendingCall）
     */
    record SkillEvent(String callId, String skill, String displayName,
                      String status, String riskLevel, String message,
                      String payload) {

        public static final String RUNNING = "running";
        public static final String SUCCESS = "success";
        public static final String FAILURE = "failure";
        public static final String DENIED = "denied";
        public static final String PENDING_CONFIRM = "pending_confirm";

        public static SkillEvent running(String callId, String skill, String displayName,
                                        String riskLevel) {
            return new SkillEvent(callId, skill, displayName, RUNNING, riskLevel, null, null);
        }

        public static SkillEvent success(String callId, String skill, String displayName,
                                         String riskLevel) {
            return new SkillEvent(callId, skill, displayName, SUCCESS, riskLevel, null, null);
        }

        public static SkillEvent failure(String callId, String skill, String displayName,
                                         String riskLevel, String message) {
            return new SkillEvent(callId, skill, displayName, FAILURE, riskLevel, message, null);
        }

        public static SkillEvent denied(String callId, String skill, String displayName,
                                        String riskLevel, String message) {
            return new SkillEvent(callId, skill, displayName, DENIED, riskLevel, message, null);
        }

        public static SkillEvent pendingConfirm(String callId, String skill, String displayName,
                                                String riskLevel, String payloadJson) {
            return new SkillEvent(callId, skill, displayName, PENDING_CONFIRM,
                    riskLevel, null, payloadJson);
        }
    }
}
