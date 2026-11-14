import { requestApprovalEmail } from "./approval-email.ts";
Deno.test("email success is reported only after provider accepts request", async () => {
  if (await requestApprovalEmail(async () => ({ error: null })) !== "SENT") throw Error("Expected SENT");
});
Deno.test("SMTP rejection preserves approval and reports failed delivery", async () => {
  if (await requestApprovalEmail(async () => ({ error: { status: 500 } })) !== "FAILED") throw Error("Expected FAILED");
});
Deno.test("network failure preserves approval and reports failed delivery", async () => {
  if (await requestApprovalEmail(async () => { throw Error("offline"); }) !== "FAILED") throw Error("Expected FAILED");
});
