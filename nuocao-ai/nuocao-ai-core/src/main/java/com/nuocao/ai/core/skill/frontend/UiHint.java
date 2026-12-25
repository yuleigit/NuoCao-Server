package com.nuocao.ai.core.skill.frontend;

/**
 * 前端 UI 提示：模型表达"界面意图"，前端按白名单渲染。
 * <p>
 * <b>不回灌 UI 状态</b>。模型只会收到一条固定回执（{@code UI_HINT_DISPATCHED}），
 * 不含"窗口是否真的打开了"。理由：用户随时可能手动点别处，模型若依赖 UI 状态决策，
 * 它的世界模型立刻过期——这是 AI 与用户争夺控制权的经典故障。
 * <p>
 * v1 允许的 type（白名单，未知 type 前端丢弃不渲染）：
 * <ul>
 *   <li>{@code navigate} —— 页面跳转</li>
 *   <li>{@code dialog.open} —— 打开已注册弹窗</li>
 *   <li>{@code form.fill} —— 填充已打开的表单</li>
 *   <li>{@code table.filter} —— 修改表格筛选</li>
 * </ul>
 */
public record UiHint(String type, String paramsJson) {

    public static final String NAVIGATE = "navigate";
    public static final String DIALOG_OPEN = "dialog.open";
    public static final String FORM_FILL = "form.fill";
    public static final String TABLE_FILTER = "table.filter";

    /** 固定回执：告诉模型"意图已发出"，不携带任何界面状态。 */
    public static final String DISPATCHED = "UI_HINT_DISPATCHED";

    public static UiHint of(String type, String paramsJson) {
        return new UiHint(type, paramsJson == null ? "{}" : paramsJson);
    }

    public boolean isKnownType() {
        return NAVIGATE.equals(type) || DIALOG_OPEN.equals(type)
                || FORM_FILL.equals(type) || TABLE_FILTER.equals(type);
    }
}
