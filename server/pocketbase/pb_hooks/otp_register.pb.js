/// <reference path="../pb_data/types.d.ts" /> // in the PocketBase folder; copy this file to <pocketbase>/pb_hooks/

/**
 * Email sign-up for the users collection (Yoyo Reminder).
 *
 * POST /api/collections/users/request-otp {"email", "purpose"} normally sends a code only to an existing user and, for
 * an unknown email, answers with a dummy otpId (anti-enumeration). Here an unknown email first gets a user record with
 * a random strong password (never shown to anyone), then PocketBase's own flow continues: it creates the OTP, emails
 * the code and returns the real otpId.
 *
 * purpose "login" (signing in by code, forgotten password) never creates an account: an unknown email keeps the dummy
 * answer. "register", or no purpose (app versions from before passwords), creates it.
 *
 * The request body's email has already been validated (format) by PocketBase when this hook runs.
 */
onRecordRequestOTPRequest((e) => {
    const body = e.requestInfo().body
    if (!e.record && body["purpose"] !== "login") {
        const email = String(body["email"] || "").trim().toLowerCase()
        if (email) {
            try {
                const record = new Record(e.collection)
                record.setEmail(email)
                record.setRandomPassword()
                record.setVerified(false) // becomes true after the first successful auth-with-otp
                record.set("name", email.split("@")[0])
                e.app.save(record)
                e.record = record
            } catch (err) {
                // Two requests for the same new email at once: the other one created it.
                e.record = e.app.findAuthRecordByEmail(e.collection, email)
            }
        }
    }
    e.next()
}, "users")

/**
 * POST /api/collections/users/auth-with-otp {"otpId", "password": code, "newPassword"}: sets the account's password
 * together with the code (registration, forgotten password). This runs only after PocketBase has accepted the code, so
 * the caller owns the mailbox. Without newPassword the code only signs in.
 *
 * A refused password answers 400 with data.newPassword and does not use up the code.
 */
onRecordAuthWithOTPRequest((e) => {
    const password = e.requestInfo().body["newPassword"]
    if (password !== undefined && password !== null) {
        // 8 characters at least; bcrypt takes 72 bytes at most. The app checks the same (AuthForm.kt).
        const bytes = typeof password === "string" ? unescape(encodeURIComponent(password)).length : 0
        if (typeof password !== "string" || password.length < 8 || bytes > 71) {
            throw new BadRequestError("Invalid new password.", {
                newPassword: new ValidationError("validation_invalid_password", "Must be 8 to 71 characters."),
            })
        }
        e.record.setPassword(password)
        // PocketBase replaces the password of an account it is about to mark as verified (whoever created it may not own
        // the mailbox). The code from that mailbox and the new password come together here, so verify it first.
        if (e.otp.sentTo() === e.record.email()) e.record.setVerified(true)
        e.app.save(e.record)
    }
    e.next()
}, "users")
