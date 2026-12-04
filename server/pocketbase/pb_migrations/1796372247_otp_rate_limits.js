/// <reference path="../pb_data/types.d.ts" />

// Turns on PocketBase's per-IP rate limiter and adds limits for the email-code login, so nobody can flood
// mailboxes with codes (request-otp also creates accounts, see pb_hooks/otp_register.pb.js) or guess codes.
// The app itself waits 60 s between sends; these limits are the server-side guard.
// The built-in default rules (*:auth, *:create, /api/batch, /api/) are kept.
const OTP_RULES = [
    // Sending a code: 5 per minute per IP (a few people behind one campus / mobile NAT still fit).
    { label: "users:requestOTP", audience: "", duration: 60, maxRequests: 5 },
    // Checking a code: 10 per minute per IP. An 8-digit code lives 180 s, so guessing is hopeless.
    { label: "users:authWithOTP", audience: "", duration: 60, maxRequests: 10 },
]
const OTP_LABELS = OTP_RULES.map((r) => r.label)

function currentRules(settings) {
    const out = []
    for (const r of settings.rateLimits.rules) {
        if (!OTP_LABELS.includes(r.label)) {
            out.push({ label: r.label, audience: r.audience, duration: r.duration, maxRequests: r.maxRequests })
        }
    }
    return out
}

migrate((app) => {
    const settings = app.settings()
    // The OTP rules go first: PocketBase applies the first rule matching a request's labels.
    unmarshal({ rateLimits: { enabled: true, rules: OTP_RULES.concat(currentRules(settings)) } }, settings)
    app.save(settings)
}, (app) => {
    const settings = app.settings()
    unmarshal({ rateLimits: { enabled: false, rules: currentRules(settings) } }, settings)
    app.save(settings)
})
