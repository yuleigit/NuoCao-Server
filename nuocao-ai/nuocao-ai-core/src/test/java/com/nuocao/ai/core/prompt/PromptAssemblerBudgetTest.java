package com.nuocao.ai.core.prompt;

import com.nuocao.ai.core.model.Message;
import com.nuocao.ai.core.model.PromptPack;
import com.nuocao.ai.core.model.Segment;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 上下文预算裁剪契约。
 * <p>
 * maxAskPromptSize 是模型侧的硬约束：历史若只按字符预算裁，
 * 助手把窗口配小也拦不住长会话，最终由模型报超窗。
 */
class PromptAssemblerBudgetTest {

    private final PromptAssembler assembler = new PromptAssembler();

    private PromptPack pack(String text) {
        return new PromptPack(List.of(new Segment("protocol", text, 10, 0,
                Segment.Priority.P0, false)), text);
    }

    private List<Message> history(int turns, int charsPer) {
        List<Message> out = new ArrayList<>();
        for (int i = 0; i < turns; i++) {
            out.add(Message.user("u".repeat(charsPer)));
            out.add(Message.assistant("a".repeat(charsPer)));
        }
        return out;
    }

    @Test
    void 未设预算时不裁剪历史() {
        List<Message> msgs = assembler.assemble(pack("sys"), null,
                history(5, 100), "问题", 4000, 0);

        // system + 10 条历史 + user
        assertEquals(12, msgs.size());
    }

    @Test
    void 预算充足时保留全部历史() {
        List<Message> msgs = assembler.assemble(pack("sys"), null,
                history(2, 10), "问题", 4000, 100_000);
        assertEquals(6, msgs.size());
    }

    @Test
    void 预算紧张时先砍历史_系统与问题必须保留() {
        // 系统 100 字 + 问题 2 字 + 输出预留 25 → 余量很小
        String system = "s".repeat(100);
        List<Message> msgs = assembler.assemble(pack(system), null,
                history(10, 50), "问题", 4000, 200);

        // 首条是 system，末条是当前问题，中间历史被压掉
        assertEquals("system", msgs.get(0).role());
        // pack.toText() 会在段之间加分隔，这里只断言系统内容完整保留
        assertTrue(msgs.get(0).content().startsWith(system), "系统提示不能被裁");
        assertEquals("问题", msgs.get(msgs.size() - 1).content(), "当前问题不能被裁");
        assertTrue(msgs.size() < 22, "历史应被裁剪，实际 " + msgs.size() + " 条");
    }

    @Test
    void 预算小于固定开销时历史直接清零() {
        List<Message> msgs = assembler.assemble(pack("s".repeat(500)), null,
                history(3, 50), "问题", 4000, 100);

        // 只剩 system + user
        assertEquals(2, msgs.size());
    }

    @Test
    void 参考资料也计入预算() {
        String refs = "r".repeat(300);
        List<Message> msgs = assembler.assemble(pack("sys"), refs,
                history(10, 50), "问题", 4000, 400);

        // system + refs + (被压缩的历史) + user
        assertEquals("system", msgs.get(1).role());
        assertTrue(msgs.get(1).content().contains("参考资料"));
        assertTrue(msgs.size() < 22);
    }
}
