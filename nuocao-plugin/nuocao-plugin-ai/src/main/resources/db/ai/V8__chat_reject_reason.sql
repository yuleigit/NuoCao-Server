-- ============================================================
-- V8: 拒答原因落库（历史回放时能还原"为什么拒答"）
-- 取值：sensitive / out_of_scope / no_retrieval；非拒答为 null
-- ============================================================

alter table ai_chat_message add column if not exists reject_reason varchar(32);
