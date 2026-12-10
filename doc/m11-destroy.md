# M11 保管期限延期与销毁处理

> 分支：`feature/member5-SunLijia`｜模块负责人：成员5｜口径依据：GB/T 39784—2021 第 9.1—9.3 条
> 状态：PC 端与小程序端均已完成（2026-12-05）；2026-12-10 收尾：文档口径与代码对齐（双人确认不做分人约束、小程序已交付、依赖状态更新）。

## 一、模块边界

| 做 | 不做 |
| --- | --- |
| 到期档案待鉴定清单、鉴定意见登记（已有，见 `doc/m10-archiving.md` 同源口径） | 物理删除附件、历史版本与备份副本 |
| 保管期限延期申请、审批与到期日回写 | 到期自动触发任何销毁动作 |
| 销毁单申请、两级审批、驳回、撤回 | 绕过档案数据范围与密级的处置 |
| 执行前逐件复核、逻辑销毁、业务审计 | 检索索引/OCR 派生数据的实际失效处理（联动 M05/M19） |

**演示口径**：只做逻辑销毁，统一表述为「**销毁登记 / 模拟执行**」，不宣称已物理清除全部副本。

## 二、状态机

### 销毁单 `arc_destroy.status`

```
PENDING（待一级审批） --approveFirst--> APPROVING（待二级审批）
                                        |
                                        +--approveSecond--> APPROVED（可执行）--execute--> EXECUTED
PENDING / APPROVING --reject--> REJECTED
PENDING / APPROVING --withdraw--> WITHDRAWN
```

- 禁止跳级：`approveSecond` 只接受 `APPROVING`，`execute` 只接受 `APPROVED`
- 每次流转带 `version` 乐观锁，并发下失败返回「单据状态已变化，请刷新后重试」
- 权限矩阵把「鉴定审批、销毁审批及受控执行」全部归**档案管理员**，两级审批记录各自的操作人、时间与意见；允许同一账号连续完成两级（已确认不做「两级必须不同人」的分人约束）

### 延期申请 `arc_retention_extend.status`

```
PENDING --approve--> APPROVED（回写 arc_archive.retention_end_date）
PENDING --reject --> REJECTED（不改原到期日）
PENDING --withdraw-> WITHDRAWN
```

## 三、数据表

| 表 | 说明 | 关键约束 |
| --- | --- | --- |
| `arc_destroy` | 销毁单头：单号、原因、依据、状态、申请人、两级审批、执行人、处置范围、复核结果、`version` | `uk_arc_destroy_no` 唯一单号 |
| `arc_destroy_item` | 销毁单明细：申请时的档案事实快照 + 逐件执行结果 | `uk_arc_destroy_item(destroy_id, archive_id)` |
| `arc_retention_extend` | 延期申请：原到期日、新到期日、年限、理由、状态、审批 | `uk_arc_extend_pending(archive_id, original_due_date, status)` |

建表与菜单已并入 `sql/setup_qrs.sql`；已有库统一执行 `sql/upgrade_qrs.sql`（可重复执行，不重建系统表）。

**未改动** `arc_archive` 结构：逻辑销毁只更新 `archive_status='DESTROYED'`，目录与元数据保留。

## 四、接口

| 方法 | 路径 | 权限点 | 说明 |
| --- | --- | --- | --- |
| GET | `/records/destroy` | `archiveDestroyQuery` | 页面（销毁单 + 延期申请两个页签） |
| POST | `/records/destroy/list` | `archiveDestroyQuery` | 销毁单分页查询 |
| GET | `/records/destroy/detail` | `archiveDestroyQuery` | 详情（含明细） |
| POST | `/records/destroy/statistics` | `archiveDestroyQuery` | 按状态统计 |
| POST | `/records/destroy/candidates` | `archiveDestroyApply` | 可申请销毁候选（已到期 + 已登记建议销毁意见 + 无未结单据） |
| POST | `/records/destroy/apply` | `archiveDestroyApply` | 发起销毁申请 |
| POST | `/records/destroy/approve-first` | `archiveDestroyApprove` | 一级审批 |
| POST | `/records/destroy/approve-second` | `archiveDestroyApprove` | 二级审批 |
| POST | `/records/destroy/reject` | `archiveDestroyApprove` | 驳回（原因必填） |
| POST | `/records/destroy/withdraw` | `archiveDestroyApply` | 撤回 |
| POST | `/records/destroy/execute` | `archiveDestroyExecute` | 执行前复核 + 逻辑销毁 |
| POST | `/records/extend/list` | `archiveDestroyQuery` | 延期申请分页查询 |
| POST | `/records/extend/candidates` | `archiveRetentionExtendApply` | 可延期候选 |
| POST | `/records/extend/apply` | `archiveRetentionExtendApply` | 发起延期申请 |
| POST | `/records/extend/approve` / `reject` | `archiveRetentionExtendApprove` | 批准 / 驳回延期 |
| POST | `/records/extend/withdraw` | `archiveRetentionExtendApply` | 撤回延期 |

数据范围统一由 `ArchivePermissionService.query(query, Action.VIEW)` 生成 `fullScope` 片段注入 SQL，与鉴定页、归档页同源。

## 五、校验规则

### 申请销毁（逐件，任一不通过整单不成立）

1. 档案存在、未软删、在数据范围内
2. 状态为 `ARCHIVED`（非已归档不能销毁）
3. 有保管到期日且**已到期**（`retention_end_date <= 业务日期`）
4. 存在同一到期日的「**建议申请销毁**」鉴定意见（鉴定 → 处置闭环依据）
5. 不在未结销毁单中（`PENDING/APPROVING/APPROVED`）
6. 不存在未审延期申请
7. 单张单最多 200 件；原因必填，依据与意见最长 500 字

### 执行前复核（任一不通过整单拒绝，不执行部分档案）

1. 档案仍为 `ARCHIVED`
2. 到期日仍存在且未因延期顺延
3. 无未审延期申请
4. 状态变更（`markArchiveDestroyed` 影响行数为 0）即回滚并提示

### 申请延期

1. 已归档、有到期日、数据范围内
2. 期限按 M10 字典口径解析为**有限且可识别**（永久、未知一律拒绝）
3. 年限仅限 1/3/5/10/30 年
4. 无未审延期、不在未结销毁单中

## 六、审计事件（`arc_audit_event`）

| event_type | 触发 |
| --- | --- |
| `DESTROY_APPLY` | 发起销毁申请 |
| `DESTROY_APPROVE_FIRST` / `DESTROY_APPROVE_SECOND` | 两级审批通过 |
| `DESTROY_REJECT` / `DESTROY_WITHDRAW` | 驳回 / 撤回 |
| `DESTROY_EXECUTE` | 执行（含档案件数与处置范围） |
| `EXTEND_APPLY` / `EXTEND_APPROVE` / `EXTEND_REJECT` / `EXTEND_WITHDRAW` | 延期各环节 |

执行事件的 `detail` 固定写明范围：目录保留，附件、历史版本与备份副本不做物理清除，派生数据按联动契约处理。

## 七、联动待办（外部依赖）
| 依赖 | 模块 | 需要的行为 | 当前降级 |
| --- | --- | --- | --- |
| 检索索引 | M05（成员3） | 已销毁档案不再命中检索结果 | 未实现；审计留痕，检索侧尚未过滤 `DESTROYED`（等 M05 合入后接） |
| OCR 派生数据 | M19（成员6） | 识别结果/校对文本标记失效或清理 | 未实现；审计留痕，派生表未处理（等 M19 合入后接） |
| 到期提醒 | M16（成员4） | 到期进入待鉴定清单并推送待办 | 站内待鉴定清单已可用；M16 待办通道尚未合入 dev，消息投递未接入 |
| 期限配置 | M15（成员2） | 期限三态与年限档位集中配置 | **已就绪**：M15 配置维护已合入 dev，期限三态（永久/年限/未知）由字典 `arc_retention_period` 统一维护，M11 只读复用 |


## 八、小程序端

范围按台账 M11-08：**到期提醒、鉴定/延期申请与进度；不提供销毁执行**。

### 接口（`/api/mobile/appraisal`，@Anonymous + Bearer 令牌手工校验）

| 方法 | 路径 | 权限点 | 说明 |
| --- | --- | --- | --- |
| GET | `/hub` | `archiveAppraisalQuery` | 汇总：到期数、我的延期数、销毁单数 |
| POST | `/due/list` | `archiveAppraisalQuery` | 到期待鉴定清单 |
| POST | `/opinions/list` | `archiveAppraisalQuery` | 鉴定意见回看 |
| POST | `/opinion` | `archiveAppraisalRegister` | 登记鉴定意见 |
| POST | `/extend/candidates` | `archiveRetentionExtendApply` | 可延期候选 |
| POST | `/extend/list` | `archiveAppraisalQuery` | 我的延期申请与进度 |
| POST | `/extend/apply` | `archiveRetentionExtendApply` | 提交延期申请 |
| POST | `/destroy/list` | `archiveDestroyQuery` | 销毁单进度（只读） |

鉴权与 M10 小程序接口一致：`wx_token` + `wx_binding` 校验，数据范围由 M13 统一权限在移动端身份下生成；
无权限账号访问返回 403，hub 入口自动隐藏。

### 页面

| 页面 | 功能 |
| --- | --- |
| `pages/appraisal/due/due` | 到期待鉴定清单，展开登记处置建议与依据 |
| `pages/appraisal/extend/extend` | 我的延期申请与审批进度；选候选档案 + 年限 + 理由提交申请 |
| `pages/appraisal/destroy/destroy` | 销毁单审批与执行进度（只读） |
| `pages/archive-hub` | 追加 M11 三个入口，仅在有权限时展示 |

### 验证

`wechatide` 编译后在模拟器实测（2026-12-05）：hub 显示 M11 三项（到期鉴定 1 / 延期 4 / 销毁 3）；
三个子页均正常渲染；到期鉴定页展开表单、填写依据、提交后清单从 1 件变 0 件，闭环通过。
## 九、验证证据

- 单测：`ArchiveDestroyServiceTest`，**11 例全通过**（申请/状态机/执行复核/延期/范围/筛选校验）
- 独立库全链路：`M11DestroyFlowCheck`，**passed=28**，只连接 `qrs_m11_destroy_test`，验证后已删除该库
  - 日志：`档案管理系统/m11-destroy-evidence/m11-destroy-flow-20261205.log`
  - 数据：`档案管理系统/m11-destroy-evidence/m11-destroy-rows-20261205.sql`
- 覆盖：申请成立与四类拒绝、两级审批、执行置为 `DESTROYED`、重复执行拒绝、延期回写、驳回不改原值、永久拒绝延期、撤回/驳回状态、列表与统计
- 未覆盖：真实 HTTP/Shiro 拒绝链路与页面截图未留存（本期按团队当前口径不做 E2E 取证，验证以单测、独立库全链路和 PC 页面冒烟为准；2026-12-05 冒烟记录：`/records/destroy` 页面 18038 字符渲染正常，列表/统计/候选接口全部 `code=0`）。

## 十、已知边界

1. 逻辑销毁只改状态；`arc_file` 附件、`arc_file_version`、备份副本均保留
2. 已销毁档案的详情仍可按目录权限查看（符合「保留必要目录」）
3. 两级审批允许同一账号连续完成两级（已确认口径：不做「两级必须不同人」的人员分设约束），系统完整记录每级操作人、时间与意见
4. 小程序端已实现（见 §八，2026-12-05 wechatide 实测）：到期鉴定、延期申请、销毁进度只读；到期提醒的消息推送仍等 M16 待办通道，站内待鉴定清单不受影响

## 十一、变更记录

| 日期 | 变更 | 依据 |
| --- | --- | --- |
| 2026-12-05 | 建立延期与销毁模块文档：状态机、两级审批、执行前复核、逻辑销毁、小程序 8 接口 3 页 | 提交 `e9ab597c`、`cf0a1e62`；单测 11 例；独立库 passed=28；wechatide 实测 |
| 2026-12-10 | 收尾对齐：小程序端已交付（删除旧「未实现」表述）；双人确认按已认可口径改为不做分人约束；M15 期限配置已就绪，M05/M19/M16 联调未做 | 最新 dev `9dc4a38c`；本次收尾代码与文档核对 |
