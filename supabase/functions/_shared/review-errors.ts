export function reviewFailure(code?: string, message?: string) {
  if (message === "This application has already been reviewed") return {
    status: 409, body: { code: "ALREADY_REVIEWED", error: "This application was already reviewed. Refresh the list to see its latest status." },
  };
  if (message === "This email already manages a community") return {
    status: 409, body: { code: "ALREADY_HEAD", error: "This email already manages a community. Use that account to open its head console." },
  };
  if (message === "Application not found") return {
    status: 404, body: { code: "NOT_FOUND", error: "This application is no longer available. Refresh the list." },
  };
  if (message === "Platform admin access required" || code === "42501") return {
    status: 403, body: { code: "FORBIDDEN", error: "Your account cannot review applications. Sign in with your platform admin account." },
  };
  return { status: 503, body: { code: "REVIEW_UNAVAILABLE", error: "Review is temporarily unavailable. Your application is still pending. Please try again shortly." } };
}
