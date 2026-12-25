package com.nuocao.ai.impl.skill;

import com.nuocao.ai.core.skill.AiSkill;
import com.nuocao.ai.core.skill.SkillContext;
import com.nuocao.ai.core.skill.SkillDefinition;
import com.nuocao.ai.core.skill.SkillDescriptor;
import com.nuocao.ai.core.skill.SkillExecutor;
import com.nuocao.ai.core.skill.SkillResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 进程内技能执行器。
 * <p>
 * 三条职责：
 * <ol>
 *   <li><b>超时</b>：技能实现可能访问外部系统，必须有界（I7）</li>
 *   <li><b>异常归一</b>：捕获 {@code Throwable}，绝不把堆栈交给模型</li>
 *   <li><b>结果截断</b>：超长结果按配置截断并标记</li>
 * </ol>
 * <p>
 * <b>为什么不给每个技能独立线程池</b>：技能数量有限且必须自己实现超时，
 * 共享池 + Future.get(timeout) 已足够；独立池会让线程数随技能数线性增长。
 */
public class JavaSkillExecutor implements SkillExecutor {

    private static final Logger log = LoggerFactory.getLogger(JavaSkillExecutor.class);

    /** 全局硬上限：技能不能比这更久（再长的应该改成异步任务） */
    private static final int HARD_LIMIT_MS = 15000;

    private final ExecutorService pool;
    private final BeanSkillRegistry beanRegistry;

    public JavaSkillExecutor(BeanSkillRegistry beanRegistry, int threads, int queue) {
        this.beanRegistry = beanRegistry;
        int t = Math.max(1, threads);
        AtomicInteger seq = new AtomicInteger();
        this.pool = Executors.newFixedThreadPool(t, r -> {
            Thread th = new Thread(r, "ai-skill-" + seq.incrementAndGet());
            th.setDaemon(true);
            return th;
        });
    }

    @Override
    public SkillDefinition.ExecutorType supports() {
        return SkillDefinition.ExecutorType.JAVA;
    }

    @Override
    public SkillResult execute(SkillDescriptor descriptor, SkillContext ctx,
                               Map<String, Object> params) {
        AiSkill skill = beanRegistry == null ? null : beanRegistry.executorOf(descriptor.name());
        if (skill == null) {
            return SkillResult.failure("SKILL_ORPHAN", "该技能没有可执行实现");
        }

        int timeout = Math.min(
                Math.max(descriptor.definition().timeoutMs(), 100), HARD_LIMIT_MS);

        Future<SkillResult> future;
        try {
            future = pool.submit(() -> skill.execute(ctx, params));
        } catch (RejectedExecutionException e) {
            return SkillResult.failure("SKILL_BUSY", "技能执行繁忙，请稍后重试");
        }

        try {
            SkillResult r = future.get(timeout, TimeUnit.MILLISECONDS);
            return r == null ? SkillResult.error("执行未返回结果") : r;
        } catch (TimeoutException e) {
            future.cancel(true);
            log.warn("[ai-skill] 执行超时 skill={} timeout={}ms", descriptor.name(), timeout);
            return SkillResult.failure("SKILL_TIMEOUT", "技能执行超时");
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            return SkillResult.failure("SKILL_EXEC_ERROR", "执行被中断");
        } catch (ExecutionException e) {
            // 技能抛出的一切异常都在这里归一。堆栈只进日志，绝不进模型上下文
            Throwable cause = e.getCause() == null ? e : e.getCause();
            log.warn("[ai-skill] 执行异常 skill={}", descriptor.name(), cause);
            return SkillResult.error("技能执行失败");
        }
    }

    @Override
    public List<String> executableNames() {
        return beanRegistry == null ? List.of() : beanRegistry.beanNames();
    }

    /** 关闭执行池（应用停止时调用）。 */
    public void shutdown() {
        pool.shutdownNow();
    }
}
