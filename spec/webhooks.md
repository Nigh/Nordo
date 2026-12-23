# Webhooks v1

Use the authenticated Web settings page or /api/v1/webhooks with the normal session and X-Nordo: 1 on writes. POST {direction:"in"|"out",listId,url?,events?}. Only owners can export list events. Inbound requires write access. GET returns configurations without secrets. PATCH /{id} with {enabled}, DELETE /{id}, POST /{id}/rotate or /test, GET /{id}/deliveries for recent results. Creation and rotation return token once. Keep data-dir/webhook.key separately from database backups. Restore disables subscriptions. Rotate before enabling if the key is missing.

POST /api/v1/webhooks/tasks with Authorization: Bearer <token> and JSON as in fixtures/webhook.json. Optional Idempotency-Key (max 128 bytes) scoped to a hook. Returns 201 with id. Only title required. Reminder belongs to the token owner.

Outbound POST uses Authorization: Bearer <token> over public HTTPS. Subscribe to task.created, task.updated, task.completed, task.reopened, task.deleted, task.reminder or task.overdue. Body contains id, event, timestamp and task (id,listId,title,completed,important). Test event is test. Deduplicate by event id. Return 2xx within 10 seconds. Retries after 1, 5, 30, 120 and 360 minutes. Date-only deadlines expire at next midnight in task time zone (default UTC).

## 接入示例

在 Web 设置中展开 Webhook，选择「接收 · 新建任务」和目标清单。创建后立即保存令牌。将服务地址和令牌分别放入 NORDO_URL 和 NORDO_HOOK_TOKEN 环境变量，再发送请求。

```sh
curl --fail-with-body "$NORDO_URL/api/v1/webhooks/tasks" \
  -H "Authorization: Bearer $NORDO_HOOK_TOKEN" \
  -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: order-123' \
  --data '{"title":"检查订单","important":true}'
```

成功返回 HTTP 201 和任务 ID。重试同一请求时沿用幂等键，创建其他任务时换用新键。相同键对应不同内容会返回 409。

发送通知时，选择「发送 · 任务通知」，填写公网 HTTPS 地址并勾选事件。接收程序应校验 Authorization 中的令牌，按事件 id 去重。测试通知的 event 为 test，不含任务。正式通知示例见下。

```json
{
  "id": "30adad37-91d6-492d-933f-c0e73c95d422",
  "event": "task.completed",
  "timestamp": "2026-12-23T09:00:00Z",
  "task": {
    "id": "99f4cd2c-6d8c-4d49-901d-06243b38087a",
    "listId": "1d8b0271-ee66-4458-8e3d-955d021d6510",
    "title": "检查订单",
    "important": true,
    "completed": true
  }
}
```
