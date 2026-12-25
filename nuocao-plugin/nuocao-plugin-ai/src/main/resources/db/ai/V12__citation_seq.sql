-- V12: 引用表增加切片序号
--
-- 背景：同一文档常被切成多段，一次回答会命中同文档的多个切片，
-- 前端引用列表里就出现多条同名文档（[1] 手册 / [2] 手册 / [3] 手册…），无法区分。
-- 增加 seq 后前端可显示「手册 · 段 3」。
--
-- 可重复执行。

alter table ai_chat_citation add column if not exists seq int;

comment on column ai_chat_citation.seq is '切片在文档内的序号（从 1 开始），用于区分同一文档的不同段落';
