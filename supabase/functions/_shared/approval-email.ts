// A failed mail request must not undo approval or pretend the email was sent.
export async function requestApprovalEmail(
  send: () => Promise<{ error: unknown }>,
): Promise<"SENT" | "FAILED"> {
  try {
    const { error } = await send();
    return error ? "FAILED" : "SENT";
  } catch {
    return "FAILED";
  }
}
