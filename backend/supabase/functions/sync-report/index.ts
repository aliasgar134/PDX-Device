// PDX Edge Function: sync-report (Session 1, ratified contract).
// Device-token authenticated. Agents report completion/failure of a queued
// event, looked up by client_event_id (uuid) or idempotency_key. Accepts
// status "completed"|"done" or "failed", error or last_error. Transitions
// are conditional on the observed status+attempts, so concurrent reports
// cannot overwrite each other or a conflict.
import { authErrorResponse, authenticateDevice, errorResponse, getServiceClient, jsonResponse, logActivity } from "../_shared/device.ts";

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

Deno.serve(async (req) => {
  if (req.method !== "POST") return errorResponse("method_not_allowed", "POST only", 405);
  const admin = getServiceClient();
  let body: Record<string, unknown> = {};
  try { body = await req.json(); } catch {
    return errorResponse("bad_request", "JSON body required", 400);
  }
  const hint = typeof body.device_id === "string" ? body.device_id : null;
  const auth = await authenticateDevice(req, admin, hint);
  const authErr = authErrorResponse(auth);
  if (authErr) return authErr;
  const device = auth.device;

  const clientEventId = body.client_event_id ? String(body.client_event_id) : null;
  const idempotencyKey = body.idempotency_key ? String(body.idempotency_key).slice(0, 512) : null;
  const rawStatus = String(body.status ?? "").toLowerCase();
  const status = rawStatus === "done" ? "completed" : rawStatus;
  const errText = body.error ?? body.last_error ? String(body.error ?? body.last_error).slice(0, 500) : null;

  if ((!clientEventId && !idempotencyKey) || !["completed", "failed"].includes(status)) {
    return errorResponse("bad_request", 'client_event_id or idempotency_key, and status ("completed"|"failed") required', 400);
  }
  if (clientEventId && !UUID_RE.test(clientEventId)) return errorResponse("bad_request", "client_event_id must be a UUID", 400);

  let query = admin.from("pdx_sync_events").select("id,file_id,status,attempts,device_node_id").eq("device_node_id", device.nodeId);
  query = clientEventId ? query.eq("client_event_id", clientEventId) : query.eq("idempotency_key", idempotencyKey);
  const { data: event, error } = await query.maybeSingle();
  if (error) {
    console.error("sync-report lookup failed", error);
    return errorResponse("internal", "Lookup failed", 500, true);
  }
  if (!event) return errorResponse("not_found", "Sync event not found", 404);
  if (event.status === "completed") {
    return jsonResponse({ event_id: event.id, status: "completed", duplicate: true });
  }
  if (event.status === "conflict") {
    return jsonResponse(
      { error: { code: "conflict", message: "Event is in conflict state and cannot be overwritten by a report", retryable: false, event_id: event.id, status: "conflict" } },
      409,
    );
  }

  const isComplete = status === "completed";
  const attempts = (event.attempts ?? 0) + (isComplete ? 0 : 1);
  const patch: Record<string, unknown> = isComplete
    ? { status: "completed", error: null, next_retry_at: null }
    : {
        status: "failed",
        error: errText,
        attempts,
        next_retry_at: new Date(Date.now() + Math.min(2 ** attempts, 60) * 60000).toISOString(),
      };
  const { data: updated, error: upErr } = await admin
    .from("pdx_sync_events")
    .update(patch)
    .eq("id", event.id)
    .eq("status", event.status)
    .eq("attempts", event.attempts)
    .select("id,status,attempts,next_retry_at");
  if (upErr) return errorResponse("internal", "Update failed", 500, true);
  if (!updated || updated.length === 0) {
    const { data: fresh } = await admin
      .from("pdx_sync_events")
      .select("id,status,attempts,next_retry_at")
      .eq("id", event.id)
      .maybeSingle();
    return jsonResponse({ event_id: event.id, status: fresh?.status ?? event.status, attempts: fresh?.attempts ?? event.attempts, next_retry_at: fresh?.next_retry_at ?? null, duplicate: true });
  }
  if (isComplete) {
    await logActivity(admin, device.userId, "sync.completed", `Sync completed (${clientEventId ?? idempotencyKey})`, { file_id: event.file_id, device_node_id: device.nodeId });
  } else {
    await logActivity(admin, device.userId, "sync.failed", `Sync failed (${clientEventId ?? idempotencyKey}): ${errText ?? "unknown"}`, { file_id: event.file_id, attempts, device_node_id: device.nodeId });
  }
  return jsonResponse({ event_id: event.id, status: updated[0].status, attempts: updated[0].attempts, next_retry_at: updated[0].next_retry_at });
});
