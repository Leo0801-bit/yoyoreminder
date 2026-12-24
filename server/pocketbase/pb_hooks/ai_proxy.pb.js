/// <reference path="../pb_data/types.d.ts" />

/**
 * AI 代理（悠悠提醒）：App 不再内置 DeepSeek Key。
 *
 * POST /api/yoyo/ai/chat/completions —— 请求体就是 OpenAI 兼容的 chat/completions 请求，
 * 原样转发给 DeepSeek，由服务器附加 Authorization 头。Key 只存在于服务器的环境变量
 * DEEPSEEK_API_KEY 中，安装包里一个字符都没有。
 *
 * 注意：PocketBase 的 JSVM 不共享文件级函数作用域，所有逻辑必须写在回调内部。
 */
routerAdd("POST", "/api/yoyo/ai/chat/completions", (e) => {
    const UPSTREAM = "https://api.deepseek.com/chat/completions"
    const MAX_BODY_BYTES = 8 * 1024 * 1024
    const HOUR_MS = 60 * 60 * 1000
    const HOUR_LIMIT = 40

    // ① 进门就掐表，并准备好在 finally 中统一记日志 / 落库
    const start = Date.now()
    let authRecord = null
    let statusCode = 500
    let model = ""
    let usedTokens = 0
    let errMsg = ""
    let sentToUpstream = false

    try {
        const key = $os.getenv("DEEPSEEK_API_KEY")
        if (!key) {
            statusCode = 503
            errMsg = "missing DEEPSEEK_API_KEY"
            return e.json(503, { error: { message: "AI 服务尚未配置，请稍后再试" } })
        }

        // 必须登录（users 集合的有效 token）才能用，避免匿名刷接口。游客模式请引导用户先登录。
        let info = null
        try {
            info = e.requestInfo()
            if (info && info.authRecord) {
                authRecord = info.authRecord
            } else {
                const headers = (info && info.headers) || {}
                const raw = headers["authorization"] || headers["Authorization"] || ""
                const m = String(raw).match(/^Bearer\s+(.+)$/i)
                if (m) {
                    authRecord = $app.findAuthRecordByToken(m[1], "auth")
                }
            }
        } catch (err) {
            authRecord = null
        }
        if (!authRecord) {
            statusCode = 401
            errMsg = "unauthorized"
            return e.json(401, { error: { message: "请先登录后再使用 AI 识别" } })
        }

        // 每个 IP 每小时的调用上限，防止被当成免费 API 刷（状态挂在 globalThis 上，跨请求保留）。
        let ip = "unknown"
        try {
            ip = e.realIP() || "unknown"
        } catch (err) {
            ip = "unknown"
        }
        const store = (globalThis.__yoyoAIHits = globalThis.__yoyoAIHits || {})
        const now = Date.now()
        const recent = (store[ip] || []).filter((t) => now - t < HOUR_MS)
        if (recent.length >= HOUR_LIMIT) {
            store[ip] = recent
            statusCode = 429
            errMsg = "ip rate limited"
            return e.json(429, { error: { message: "识别太频繁，请稍后再试" } })
        }

        // 全站每日 token 预算（AI_DAILY_TOKEN_BUDGET，默认 50 万），钱花到上限就停，防止被刷爆余额。
        // 后续进阶：可改为查询 ai_usage_logs 当日汇总，这样重启 PocketBase 预算也不会清零。
        const budget = parseInt($os.getenv("AI_DAILY_TOKEN_BUDGET") || "500000", 10)
        const today = new Date().toISOString().slice(0, 10)
        const usage = (globalThis.__yoyoAIUsage = globalThis.__yoyoAIUsage || { day: today, tokens: 0 })
        if (usage.day !== today) {
            usage.day = today
            usage.tokens = 0
        }
        if (budget > 0 && usage.tokens >= budget) {
            statusCode = 429
            errMsg = "daily token budget exceeded"
            return e.json(429, { error: { message: "今日 AI 识别额度已用完，明天再试" } })
        }

        recent.push(now)
        store[ip] = recent

        let body
        try {
            body = e.requestInfo().body || {}
        } catch (err) {
            statusCode = 400
            errMsg = "invalid request body"
            return e.json(400, { error: { message: "请求格式错误" } })
        }

        model = String(body.model || "").slice(0, 100)
        const payload = JSON.stringify(body)
        if (payload.length > MAX_BODY_BYTES) {
            statusCode = 413
            errMsg = "payload too large"
            return e.json(413, { error: { message: "内容过大，请分页识别" } })
        }

        sentToUpstream = true
        const res = $http.send({
            url: UPSTREAM,
            method: "POST",
            headers: {
                "Content-Type": "application/json",
                "Authorization": "Bearer " + key,
            },
            body: payload,
            timeout: 180,
        })
        statusCode = res.statusCode

        let parsed = res.json
        if (!parsed) {
            try {
                parsed = JSON.parse(res.body || res.raw || "{}")
            } catch (err) {
                parsed = null
            }
        }

        if (res.statusCode >= 200 && res.statusCode < 300) {
            if (!parsed) {
                statusCode = 502
                errMsg = "unparseable upstream response"
                return e.json(502, { error: { message: "AI 服务返回了无法解析的内容" } })
            }
            usedTokens = (parsed.usage && parsed.usage.total_tokens) ? parsed.usage.total_tokens : 0
            usage.tokens += usedTokens
            console.log("[ai-proxy] tokens +" + usedTokens + " today=" + usage.tokens + "/" + budget)
            return e.json(res.statusCode, parsed)
        }

        const up = (parsed && parsed.error) ? parsed : { error: { message: "AI 服务返回 " + res.statusCode } }
        errMsg = String((up.error && up.error.message) || ("upstream " + res.statusCode)).slice(0, 500)
        return e.json(res.statusCode, up)
    } catch (err) {
        statusCode = 500
        errMsg = String(err).slice(0, 500)
        console.log("[ai-proxy] failed: " + err)
        return e.json(500, { error: { message: "AI 服务暂时不可用，请稍后再试" } })
    } finally {
        // ② 无论前面从哪个 return 或 catch 退出，这里都会执行
        const costMs = Date.now() - start
        const uid = authRecord ? authRecord.id : "anon"
        console.log(
            "[ai-proxy] user=" + uid +
            " status=" + statusCode +
            " model=" + (model || "-") +
            " tokens=" + usedTokens +
            " cost=" + costMs + "ms" +
            (errMsg ? " err=" + errMsg : "")
        )

        // 只有真正发给上游 DeepSeek 的请求才写入数据库账本，避免未登录/限流请求撑爆 SQLite
        if (sentToUpstream && authRecord) {
            try {
                const col = $app.findCollectionByNameOrId("ai_usage_logs")
                const rec = new Record(col)
                rec.set("user", authRecord.id)
                rec.set("model", model)
                rec.set("total_tokens", usedTokens)
                rec.set("cost_ms", costMs)
                rec.set("status_code", statusCode)
                rec.set("error_msg", errMsg)
                $app.save(rec)
            } catch (logErr) {
                // 旁路记账失败绝不能影响主业务返回
                console.log("[ai-proxy] save ai_usage_logs failed: " + logErr)
            }
        }
    }
})
