// PDX Edge Function: file-upsert (Session 1, ratified contract).
// Device-token authenticated. Call AFTER bytes are uploaded via a signed
// upload URL from issue-signed-url. Validates inputs, verifies the object
// exists in Storage with matching size, then performs the write atomically
// via pdx_file_upsert_tx() (dedupe, version/conflict, file row, sync event,
// audit in one transaction).
// Accepts the Session-2 queue shape {client_event_id (= queue event uuid),
// idempotency_key, relative_path, size, sha256, storage_path} and derives
// name/folder_path from relative_path; file_id+base_version are optional
// (explicit-version update mode).
import { authErrorResponse, authenticateDevice, errorResponse, getServiceClient, jsonResponse } from "../_shared/device.ts";

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

function cleanSegments(path: string): string[] | null {
  if (!path || path.includes("\\") || path.includes("%")) return null;
  const segs = path.split("/");
  if (segs.some((s) => s === "" || s === "." || s === "..")) return null;
  return segs;
}
function validFolderPath(p: string): boolean {
  if (p.length > 500) return false;
  if (p === "") return true;
  if (p.startsWith("/") || p.endsWith("/")) return false;
  return p.split("/").every((s) => s !== "" && s !== "." && s !== ".." && !s.includes("\\"));
}
function validBasename(name: string): boolean {
  return name.length >= 1 && name.length <= 200 && !name.includes("/") && !name.includes("\\") && name !== "." && name !== "..";
}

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
  const relativePath = String(body.relative_path ?? body.path ?? body.name ?? "");
  const storagePath = String(body.storage_path ?? "");
  const sizeBytes = body.size_bytes ?? body.size;
  const sha256 = String(body.sha256 ?? "").toLowerCase();
  const fileIdIn = body.file_id ? String(body.file_id) : null;
  const hasBase = body.base_version !== null && body.base_version !== undefined;
  const baseVersion = hasBase ? Number(body.base_version) : null;

  // Derive name/folder from the agent's relative path when not supplied.
  const relSegs = cleanSegments(relativePath);
  if (!relSegs) return errorResponse("bad_request", "relative_path must be a clean relative path", 400);
  const name = body.name ? String(body.name) : relSegs[relSegs.length - 1];
  const folderPath = (body.folder_path === undefined || body.folder_path === null)
    ? relSegs.slice(0, -1).join("/")
    : String(body.folder_path);

  if (clientEventId !== null && !UUID_RE.test(clientEventId)) return errorResponse("bad_request", "client_event_id must be a UUID when present", 400);
  if (clientEventId === null && idempotencyKey === null) return errorResponse("bad_request", "client_event_id or idempotency_key is required", 400);
  if (fileIdIn !== null && !UUID_RE.test(fileIdIn)) return errorResponse("bad_request", "file_id must be a UUID", 400);
  if (baseVersion !== null && !(Number.isSafeInteger(baseVersion) && baseVersion >= 1)) return errorResponse("bad_request", "base_version must be a positive integer", 400);
  if (!validBasename(name)) return errorResponse("bad_request", "name must be a plain filename (no path separators)", 400);
  if (!validFolderPath(folderPath)) return errorResponse("bad_request", "folder_path must be a clean relative path", 400);
  if (folderPath !== relSegs.slice(0, -1).join("/") || name !== relSegs[relSegs.length - 1]) {
    return errorResponse("bad_request", "name/folder_path must match relative_path", 400);
  }
  if (typeof sizeBytes !== "number" || !Number.isSafeInteger(sizeBytes) || sizeBytes < 0) {
    return errorResponse("bad_request", "size_bytes must be a non-negative integer", 400);
  }
  if (!/^[0-9a-f]{64}$/.test(sha256)) return errorResponse("bad_request", "sha256 must be 64 hex characters", 400);

  const segs = cleanSegments(storagePath);
  if (!segs || segs[0] !== device.userId) {
    return errorResponse("bad_request", "storage_path must start with your user prefix and contain no traversal segments", 400);
  }
  if (segs.length !== 3 || segs[1] !== device.nodeId) {
    return errorResponse("bad_request", "storage_path must be a path issued to this device by issue-signed-url", 400);
  }

  // Verify the object actually exists in Storage with the claimed size.
  const dir = segs.slice(0, -1).join("/");
  const base = segs[segs.length - 1];
  const { data: listing, error: listErr } = await admin.storage.from("shared-files").list(dir, { search: base, limit: 100 });
  const obj = (listing ?? []).find((o: any) => o.name === base);
  if (listErr || !obj) {
    return errorResponse("object_not_found", "Uploaded object not found in storage — upload bytes first, then call file-upsert", 422, true);
  }
  const objSize = Number(obj.metadata?.size ?? NaN);
  if (Number.isFinite(objSize) && objSize !== sizeBytes) {
    return errorResponse("checksum_mismatch", `Object size ${objSize} != claimed ${sizeBytes}`, 422);
  }

  let oldPath: string | null = null;
  if (fileIdIn) {
    const { data: prev } = await admin.from("pdx_files").select("storage_path").eq("id", fileIdIn).maybeSingle();
    oldPath = prev?.storage_path ?? null;
  } else {
    const { data: prev } = await admin.from("pdx_files")
      .select("storage_path").eq("user_id", device.userId).eq("folder_path", folderPath).eq("name", name)
      .is("deleted_at", null).maybeSingle();
    oldPath = prev?.storage_path ?? null;
  }

  const { data: result, error } = await admin.rpc("pdx_file_upsert_tx", {
    p_user_id: device.userId,
    p_device_node_id: device.nodeId,
    p_device_key: device.deviceKey,
    p_file_id: fileIdIn,
    p_name: name,
    p_folder_path: folderPath,
    p_relative_path: relativePath,
    p_storage_path: storagePath,
    p_size_bytes: sizeBytes,
    p_sha256: sha256,
    p_base_version: baseVersion,
    p_client_event_id: clientEventId,
    p_idempotency_key: idempotencyKey,
  });
  if (error) {
    console.error("pdx_file_upsert_tx failed", error);
    return errorResponse("internal", "File upsert failed", 500, true);
  }
  const outcome = (result as any)?.outcome as string | undefined;
  if (outcome === "not_found") return errorResponse("not_found", "File not found", 404);
  if (outcome === "conflict") {
    return jsonResponse(
      { error: { code: "conflict", message: "Server version moved on; your copy was preserved as a conflict", retryable: false, server_version: (result as any).version, event_id: (result as any).event_id, file_id: (result as any).file_id } },
      409,
    );
  }
  if (outcome === "duplicate") {
    return jsonResponse({ event_id: (result as any).event_id, file_id: (result as any).file_id, version: (result as any).version, duplicate: true });
  }
  if (outcome === "updated" && oldPath && oldPath !== storagePath) {
    const { error: rmErr } = await admin.storage.from("shared-files").remove([oldPath]);
    if (rmErr) console.error("old object cleanup failed (orphan left)", oldPath, rmErr);
  }
  return jsonResponse({ event_id: (result as any).event_id, file_id: (result as any).file_id, version: (result as any).version }, outcome === "created" ? 201 : 200);
});
