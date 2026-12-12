// PDX Edge Function: device-heartbeat (Session 1, ratified contract).
// Accepts the exact Session-2 collect_status() payload (nested memory /
// storage[] / battery{} objects) AND the flat Jio Termux payload
// (storage_free_bytes, memory_free_bytes, capabilities{}). Stores the full
// payload in device_heartbeats.payload plus flattened columns the existing
// JARVIS dashboard already renders, refreshes device identity fields from
// the registration-time values when present, and returns any queued
// sync_jobs for this device (dashboard "Request status" creates one).
// Jobs are NOT claimed here: the agent has not acknowledged them, so they
// stay queued until a future ack protocol exists.
import { authErrorResponse, authenticateDevice, errorResponse, getServiceClient, jsonResponse } from "../_shared/device.ts";

const MAX_BODY_BYTES = 32768;

function intAtLeast0(v: unknown): number | null {
  return typeof v === "number" && Number.isSafeInteger(v) && v >= 0 ? v : null;
}
function mbToBytes(v: unknown): number | null {
  return typeof v === "number" && Number.isFinite(v) && v >= 0 ? Math.round(v * 1024 * 1024) : null;
}

Deno.serve(async (req) => {
  if (req.method !== "POST") return errorResponse("method_not_allowed", "POST only", 405);
  const admin = getServiceClient();

  let raw = "";
  let body: Record<string, unknown> = {};
  try {
    raw = await req.text();
    if (raw.length > MAX_BODY_BYTES) return errorResponse("payload_too_large", "Heartbeat payload exceeds 32 KB", 413);
    body = raw ? (JSON.parse(raw) as Record<string, unknown>) : {};
  } catch {
    body = {};
  }

  const hint = typeof body.device_id === "string" ? body.device_id : null;
  const auth = await authenticateDevice(req, admin, hint);
  const authErr = authErrorResponse(auth);
  if (authErr) return authErr;
  const device = auth.device;

  // --- flatten Session-2 nested payload ---
  const battery = (body.battery && typeof body.battery === "object" && !Array.isArray(body.battery))
    ? (body.battery as Record<string, unknown>) : {};
  const batteryPctRaw = battery.percentage ?? body.battery_pct ?? body.battery_percent;
  const batteryPercent = typeof batteryPctRaw === "number" && Number.isSafeInteger(batteryPctRaw) && batteryPctRaw >= 0 && batteryPctRaw <= 100
    ? batteryPctRaw : null;

  const memory = (body.memory && typeof body.memory === "object" && !Array.isArray(body.memory))
    ? (body.memory as Record<string, unknown>) : {};
  const memoryTotal = mbToBytes(memory.total_mb) ?? intAtLeast0(body.memory_total_bytes);
  const memoryAvail = mbToBytes(memory.available_mb) ?? intAtLeast0(body.memory_free_bytes) ?? intAtLeast0(body.memory_available_bytes);

  let storageTotal: number | null = intAtLeast0(body.storage_total_bytes);
  let storageFree: number | null = intAtLeast0(body.storage_free_bytes);
  if (Array.isArray(body.storage) && body.storage.length > 0) {
    const first = body.storage[0] as Record<string, unknown>;
    storageTotal = mbToBytes(first?.total_mb) ?? storageTotal;
    storageFree = mbToBytes(first?.free_mb) ?? storageFree;
  }

  const networkState = typeof body.ip === "string" && body.ip
    ? `lan:${body.ip.slice(0, 80)}`
    : (typeof body.network_state === "string" ? body.network_state.slice(0, 80) : null);
  const cpuArch = typeof body.cpu_abi === "string" ? body.cpu_abi.slice(0, 64)
    : (typeof body.cpu_arch === "string" ? body.cpu_arch.slice(0, 64) : null);

  const { error: hbErr } = await admin.from("device_heartbeats").insert({
    device_id: device.nodeId,
    battery_percent: batteryPercent,
    storage_total_bytes: storageTotal,
    storage_free_bytes: storageFree,
    memory_total_bytes: memoryTotal,
    memory_available_bytes: memoryAvail,
    network_state: networkState,
    cpu_arch: cpuArch,
    payload: body,
  });
  if (hbErr) {
    console.error("heartbeat insert failed", hbErr);
    return errorResponse("internal", "Heartbeat failed", 500, true);
  }

  // Refresh identity fields the agent legitimately owns (never display_name:
  // the dashboard owner may have renamed the node).
  const nodePatch: Record<string, unknown> = {};
  if (typeof body.agent_version === "string" && body.agent_version) nodePatch.agent_version = body.agent_version.slice(0, 64);
  if (typeof body.os === "string" && body.os) nodePatch.os_version = body.os.slice(0, 120);
  if (Object.keys(nodePatch).length > 0) {
    const { error: nodeErr } = await admin.from("device_nodes").update(nodePatch).eq("id", device.nodeId);
    if (nodeErr) console.error("device_nodes heartbeat refresh failed", nodeErr);
  }

  const { data: jobs, error: jobsErr } = await admin
    .from("sync_jobs")
    .select("id,job_type,payload,created_at")
    .eq("device_id", device.nodeId)
    .eq("status", "queued")
    .order("created_at", { ascending: true })
    .limit(5);
  if (jobsErr) console.error("pending sync_jobs lookup failed", jobsErr);

  return jsonResponse({
    ok: true,
    server_time: new Date().toISOString(),
    device_id: device.nodeId,
    device_key: device.deviceKey,
    pending_jobs: jobs ?? [],
  });
});
