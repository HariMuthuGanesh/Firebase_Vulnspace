export type PushJob = {
  token: string;
  notification_id: string;
  user_id: string;
  content_id: string | null;
  title: string;
  body: string;
};

// Data-only delivery lets Android verify the current recipient before displaying.
// Do not add a notification payload: Android would display it in the background itself.
export function fcmMessage(job: PushJob) {
  return { message: {
    token: job.token,
    data: {
      notification_id: job.notification_id,
      recipient_user_id: job.user_id,
      content_id: job.content_id ?? '',
      title: [...job.title].slice(0, 160).join(''),
      body: [...job.body].slice(0, 500).join(''),
    },
    android: { priority: 'HIGH', ttl: '3600s' },
  } };
}
