/// <reference path="../pb_data/types.d.ts" />

/**
 * 新建 ai_usage_logs 集合（仅服务端钩子写入 / 管理员在后台查看，不对普通用户开放读写权限）。
 * 用于持久化记录每一次真正转发给上游大模型的 AI 调用：谁调用的、模型名、Token 消耗、耗时、状态码、失败原因。
 *
 * 设计细节：
 * - 所有 API Rule 设为 null（仅超管可访问），防止普通用户伪造或偷看他人用量。
 * - user 关联 users 集合且 required=false、cascadeDelete=false：
 *   用户注销账号时不会因为外键约束导致删号失败，同时保留历史 Token 消耗用于对账统计。
 * - created / updated 使用 autodate，方便按天汇总或排查最近请求。
 */
migrate((app) => {
    const users = app.findCollectionByNameOrId("users")

    const collection = new Collection({
        type: "base",
        name: "ai_usage_logs",
        listRule: null,
        viewRule: null,
        createRule: null,
        updateRule: null,
        deleteRule: null,
        fields: [
            {
                type: "relation",
                name: "user",
                collectionId: users.id,
                maxSelect: 1,
                required: false,
                cascadeDelete: false,
            },
            {
                type: "text",
                name: "model",
                max: 100,
            },
            {
                type: "number",
                name: "total_tokens",
                onlyInt: true,
                min: 0,
            },
            {
                type: "number",
                name: "cost_ms",
                onlyInt: true,
                min: 0,
            },
            {
                type: "number",
                name: "status_code",
                onlyInt: true,
                min: 0,
            },
            {
                type: "text",
                name: "error_msg",
                max: 500,
            },
            {
                type: "autodate",
                name: "created",
                onCreate: true,
                onUpdate: false,
            },
            {
                type: "autodate",
                name: "updated",
                onCreate: true,
                onUpdate: true,
            },
        ],
        indexes: [
            "CREATE INDEX idx_ai_usage_logs_created ON ai_usage_logs (created)",
            "CREATE INDEX idx_ai_usage_logs_user ON ai_usage_logs (user)",
        ],
    })

    app.save(collection)
}, (app) => {
    try {
        const collection = app.findCollectionByNameOrId("ai_usage_logs")
        app.delete(collection)
    } catch (_) {
        // 集合已不存在时静默忽略
    }
})
