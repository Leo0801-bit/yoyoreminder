/// <reference path="../pb_data/types.d.ts" /> // in the PocketBase folder; copy this file to <pocketbase>/pb_hooks/

/**
 * DEVELOPMENT ONLY: prints each users OTP code to the server console, so the email-code login can be tested while
 * mail delivery is not set up. Off unless PocketBase is started with the environment variable PB_DEV_LOG_OTP=1.
 * Never set that variable on a production server, or delete this file before deploying.
 */
onMailerRecordOTPSend((e) => {
    if ($os.getenv("PB_DEV_LOG_OTP") === "1") {
        console.log("[DEV OTP] " + e.record.email() + " code=" + e.meta["password"] + " otpId=" + e.meta["otpId"])
    }
    e.next()
}, "users")
