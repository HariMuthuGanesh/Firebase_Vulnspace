import { reviewFailure } from "./review-errors.ts";
Deno.test("business conflict does not blame migration", () => {
 const r = reviewFailure("P0001", "This application has already been reviewed");
 if (r.status !== 409 || r.body.code !== "ALREADY_REVIEWED") throw Error("Wrong classification");
});
Deno.test("unknown database internals are never sent to the app", () => {
 const r = reviewFailure("XX000", "private internal query and credential");
 if (r.status !== 503 || JSON.stringify(r).includes("credential")) throw Error("Unsafe error");
});
Deno.test("permission and missing application errors have distinct statuses", () => {
 if (reviewFailure("42501").status !== 403 || reviewFailure("P0001", "Application not found").status !== 404) throw Error("Wrong status");
});
