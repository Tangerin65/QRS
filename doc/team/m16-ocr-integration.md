# M19 OCR → M16 待办/消息 事件对接说明

本文件约定 M19 OCR 模块向 M16 待办与消息投递事件的报文、幂等规则和对接方式。

## 1. 事件类型

| 事件 | 触发时机 | 通知对象 | 产物 |
|---|---|---|---|
| OCR_DONE | 识别成功 | 提交人 | 消息（结果已出） |
| OCR_FAILED | 识别失败 | 提交人 | 消息 + 待办（去重新提交） |
| OCR_REVIEW | 置信度低，需人工校对 | 档案管理员 | 待办（去校对） |
| OCR_REVIEWED | 人工校对完成 | 提交人 | 消息 |
| OCR_CANCEL | 任务被撤回/取消 | 相关人员 | 关闭对应待办 |

## 2. 投递方式

**方式一（推荐，同进程直接调用）**

```java
@Autowired
private IMessageCenterService messages;

BizTodo todo = new BizTodo();
todo.setOwnerId(reviewerId);
todo.setBusinessKey("ocr:" + taskId + ":review");
todo.setTodoType("OCR");
todo.setTitle("OCR 待人工校对：" + archiveTitle);
todo.setContent("识别置信度低于阈值，请到档案检索页校对");
todo.setBusinessType("OCR");
todo.setBusinessId(String.valueOf(taskId));
todo.setLinkUrl("/archive/search");
todo.setCreateBy("ocr-service");
messages.createTodo(todo);
```

**方式二（跨进程 HTTP）**

```
POST /message/receive
X-App-Token: qrs-message-dev-token
Content-Type: application/json
```

## 3. 报文示例

### 3.1 创建待办

```json
{
  "todo": true,
  "ownerId": 103,
  "businessKey": "ocr:1024:review",
  "todoType": "OCR",
  "title": "OCR 待人工校对：采购合同 2024",
  "content": "识别置信度低于阈值，请到档案检索页校对",
  "businessType": "OCR",
  "businessId": "1024",
  "linkUrl": "/archive/search",
  "sender": "ocr-service"
}
```

### 3.2 发送消息

```json
{
  "ownerId": 103,
  "businessKey": "ocr:1024:done",
  "messageType": "OCR",
  "title": "OCR 识别完成",
  "content": "《采购合同 2024》识别完成，可查看识别文本",
  "businessType": "OCR",
  "businessId": "1024",
  "linkUrl": "/archive/search",
  "sender": "ocr-service"
}
```

### 3.3 关闭待办（业务事件办结）

```json
{
  "action": "cancel",
  "ownerId": 103,
  "businessKey": "ocr:1024:review",
  "sender": "ocr-service"
}
```

返回：`{"code":0,"msg":"待办已关闭"}`

## 4. 幂等规则

- 唯一键 `(owner_id, business_key)`，重复投递只保留一条
- 业务键建议：`ocr:{任务ID}:{事件}`，例如 `ocr:1024:review`
- 关闭操作按 `(owner, businessKey)` 关闭 `PENDING` 状态的待办，已办结的不会再变

## 5. 失败与重试

- 通知失败**不回滚** OCR 业务事务
- 调用方失败后重试，建议 3 次、指数退避（2s/4s/8s）
- 仍失败：写日志，并在 OCR 页面提供“重新通知”入口（可选）

## 6. 权限与安全

- HTTP 方式必须带 `X-App-Token`，与天气采集令牌分开配置（`message.receive-token`）
- 接口只能创建待办/消息、关闭待办，不能查询或修改业务数据
- `/message/receive` 已在 Shiro 中放行，由令牌校验

## 7. 验收步骤

1. 提交一个 OCR 任务（M19 页面）
2. 打开“待办与消息” → 出现“OCR 待人工校对”待办
3. 点“去处理” → 进入档案检索/校对页
4. 完成校对后，OCR 投递 `action=cancel` → 待办自动关闭
5. 提交人收到“识别完成/已校对”消息
