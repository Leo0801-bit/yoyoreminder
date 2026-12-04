/// <reference path="../pb_data/types.d.ts" /> // in the PocketBase folder; copy this file to <pocketbase>/pb_hooks/

/**
 * Email OTP sign-up for the users collection (Yoyo Reminder).
 *
 * POST /api/collections/users/request-otp {"email": "..."} normally sends a code only to an existing user and, for an
 * unknown email, answers with a dummy otpId (anti-enumeration). Here an unknown email first gets a user record with a
 * random strong password (never shown to anyone), then PocketBase's own flow continues: it creates the OTP, emails the
 * code and returns the real otpId. POST /api/collections/users/auth-with-otp {"otpId", "password": code} then signs in
 * and marks the email as verified.
 *
 * The request body's email has already been validated (format) by PocketBase when this hook runs.
 */
onRecordRequestOTPRequest((e) => {
    if (!e.record) {
        const email = String(e.requestInfo().body["email"] || "").trim().toLowerCase()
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
