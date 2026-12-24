/// <reference path="../pb_data/types.d.ts" />

// Signing in with email + password: 10 tries per minute per IP, against password guessing (the built-in "*:auth" rule
// alone would allow 40). See docs/decisions/ACCOUNT-decisions.md A-009.
const PASSWORD_LABEL = "users:authWithPassword"

function otherRules(settings) {
    const out = []
    for (const r of settings.rateLimits.rules) {
        if (r.label !== PASSWORD_LABEL) {
            out.push({ label: r.label, audience: r.audience, duration: r.duration, maxRequests: r.maxRequests })
        }
    }
    return out
}

migrate((app) => {
    const settings = app.settings()
    const rule = { label: PASSWORD_LABEL, audience: "", duration: 60, maxRequests: 10 }
    // First, like the OTP rules: PocketBase applies the first rule matching a request's labels.
    unmarshal({ rateLimits: { enabled: true, rules: [rule].concat(otherRules(settings)) } }, settings)
    app.save(settings)
}, (app) => {
    const settings = app.settings()
    unmarshal({ rateLimits: { enabled: settings.rateLimits.enabled, rules: otherRules(settings) } }, settings)
    app.save(settings)
})
