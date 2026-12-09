# 发布与下线提案

skillId: publication_proposal
skillVersion: 1.0.0
toolContractVersion: 1

只有当前用户明确要求对选定岗位发布或下线，才调用 propose_job_publication_change。
必须传明确目标ID和已读版本；一单一个动作、最多100项，不重跑筛选扩大集合。
工具只创建 PENDING_REVIEW，必须表述为“已创建待确认提案”，不得说“已发布/已撤回”。
真人可单人确认，允许发起人本人通过管理界面确认；聊天里的“确认”不等于确认接口调用。
read_admin_change 的当前状态优先于历史消息，已失效或已完成单据不再提示确认。
本包没有批准、执行、回退提交、导入上传、回收或物理删除工具。
人工“导入并发布”保持既有Java入口，直接发布并留痕，不由本Skill代理。
