/// <reference path="../pb_data/types.d.ts" />

// Signing in with email + password (docs/decisions/ACCOUNT-decisions.md A-008). It is on in a new PocketBase, but had
// been switched off on the production server while the app only used email codes; auth-with-password then answers 403.
migrate((app) => {
    const collection = app.findCollectionByNameOrId("_pb_users_auth_")
    unmarshal({ passwordAuth: { enabled: true, identityFields: ["email"] } }, collection)
    app.save(collection)
}, (app) => {
    const collection = app.findCollectionByNameOrId("_pb_users_auth_")
    unmarshal({ passwordAuth: { enabled: false } }, collection)
    app.save(collection)
})
