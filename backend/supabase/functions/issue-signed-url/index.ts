// PDX Edge Function: issue-signed-url (Session 1, ratified contract).
// Device-token authenticated. Issues short-lived Storage signed URLs.
// upload: server builds <user_id>/<device_node_id>/<uuid>-<filename> so an
//   agent can never write outside its own prefix. The returned token is a
//   short-lived credential for that one path — treat it as secret, never log.
// download: by pdx_files id; ownership + tenant prefix rechecked server-side.
//   Previously issued URLs stay valid until expiry (<=10 min) even if the
//   device is later revoked — accepted, documented in docs/PDX_DEVICE_API.md.
import { authErrorResponse, authenticateDevice, errorResponse, getServiceClient, jsonResponse } from "../_shared/device.ts";

function safeName(name: string): string {
  const base = name.split(/[\\/]/).pop() ?? "file";
  return base.replace(/[^a-zA-Z0-9._-]/g, "_").slice(0, 120) || "file";
}

Deno.serve(async (req) => {
  if (req.method !== "POST") return errorResponse("method_not_allowed", "POST only", 405);
  const admin = getServiceClient();
  let body: Record<string, unknown> = {};
  try { body = await req.json(); } catch { /* auth still runs below */ }
  const hint = typeof body.device_id === "string" ? body.device_id : null;
  const auth = await authenticateDevice(req, admin, hint);
  const authErr = authErrorResponse(auth);
  if (authErr) return authErr;
  const device = auth.device;

  const mode = String(body.mode ?? "");
  const bucket = admin.storage.from("shared-files");

  if (mode === "upload") {
    const filename = safeName(String(body.filename ?? body.name ?? "file"));
    const path = `${device.userId}/${device.nodeId}/${crypto.randomUUID()}-${filename}`;
    const { data, error } = await bucket.createSignedUploadUrl(path);
    if (error || !data) {
      console.error("signed upload failed", error);
      return errorResponse("internal", "Could not create upload URL", 500, true);
    }
    return jsonResponse({ path: data.path, signed_url: data.signedUrl, token: data.token });
  }

  if (mode === "download") {
    const fileId = String(body.file_id ?? "");
    if (!fileId) return errorResponse("bad_request", "file_id required", 400);
    const { data: file, error } = await admin
      .from("pdx_files")
      .select("id,user_id,name,storage_path,deleted_at")
      .eq("id", fileId)
      .maybeSingle();
    if (error) {
      console.error("signed download lookup failed", error);
      return errorResponse("internal", "Lookup failed", 500, true);
    }
    if (!file || file.deleted_at || file.user_id !== device.userId) {
      return errorResponse("not_found", "File not found", 404);
    }
    const segs = String(file.storage_path).split("/");
    if (segs[0] !== device.userId || segs.some((s: string) => s === "" || s === "." || s === "..") || String(file.storage_path).includes("\\")) {
      return errorResponse("forbidden_path", "Stored path fails tenant checks", 403);
    }
    const { data, error: signErr } = await bucket.createSignedUrl(file.storage_path, 600, { download: file.name });
    if (signErr || !data) {
      console.error("signed download failed", signErr);
      return errorResponse("internal", "Could not create download URL", 500, true);
    }
    return jsonResponse({ signed_url: data.signedUrl, expires_in: 600 });
  }

  return errorResponse("bad_request", 'mode must be "upload" or "download"', 400);
});
