// PDX Edge Function: register-device (Session 1, ratified contract).
// Atomically claims a one-time pairing code via
// pdx_register_device_from_pairing(), then returns the per-device token
// exactly once. Accepts both the Session-2 proposal shape
// {pairing_code, device_id(pdx-...), device_name, model, os, agent_version,
//  supported_operations[]} and the Jio/scaffold shape
// {code, device_name, platform, agent_version, capabilities}.
// Service role only; pairing codes and token hashes never leave the server
// except the one-time plain token in this response.
import {
  errorResponse, getServiceClient, isDeviceKey, jsonResponse,
  randomDeviceKey, randomToken, sha256Hex,
} from "../_shared/device.ts";

function str(v: unknown, max: number): string {
  return typeof v === "string" ? v.trim().slice(0, max) : "";
}

Deno.serve(async (req) => {
  if (req.method !== "POST") return errorResponse("method_not_allowed", "POST only", 405);
  let body: Record<string, unknown>;
  try {
    body = await req.json();
  } catch {
    return errorResponse("bad_request", "JSON body required", 400);
  }

  const rawCode = str(body.pairing_code ?? body.code ?? "", 64);
  const code = rawCode.toUpperCase().replace(/[\s-]/g, "");
  const displayName = str(body.device_name ?? body.name ?? "", 120);
  if (!code || !displayName) return errorResponse("bad_request", "pairing_code and device_name are required", 400);

  // device_key: phone agents generate their own persistent pdx-<hex>; other
  // agents (Jio) may omit it and receive a server-generated one.
  const claimedKey = isDeviceKey(body.device_id) ? (body.device_id as string)
    : isDeviceKey(body.device_key) ? (body.device_key as string)
    : null;
  const deviceKey = claimedKey ?? randomDeviceKey();

  const platform = str(body.platform ?? (body.os ? "Android" : ""), 80) || "unknown";
  const osVersionRaw = str(body.os ?? body.os_version ?? "", 120);
  const osVersion = osVersionRaw ? osVersionRaw : null;
  const agentVersion = str(body.agent_version ?? "", 64) || null;

  const capabilities: string[] = [];
  if (Array.isArray(body.supported_operations)) {
    for (const op of body.supported_operations) {
      const s = str(op, 80);
      if (s) capabilities.push(s);
    }
  }
  if (body.capabilities && typeof body.capabilities === "object" && !Array.isArray(body.capabilities)) {
    for (const k of Object.keys(body.capabilities as Record<string, unknown>)) {
      if (str(k, 80)) capabilities.push(str(k, 80));
    }
  }
  if (typeof body.model === "string" && body.model.trim()) capabilities.push("model:" + body.model.trim().slice(0, 60));

  const admin = getServiceClient();
  const codeHash = await sha256Hex(code);
  const deviceToken = randomToken(32);
  const tokenHash = await sha256Hex(deviceToken);

  const { data, error } = await admin.rpc("pdx_register_device_from_pairing", {
    p_code_hash: codeHash,
    p_device_key: deviceKey,
    p_display_name: displayName,
    p_platform: platform,
    p_os_version: osVersion,
    p_agent_version: agentVersion,
    p_token_hash: tokenHash,
    p_capabilities: capabilities.slice(0, 32),
  });
  if (error) {
    const msg = error.message ?? "";
    if (msg.includes("pairing_expired")) return errorResponse("pairing_expired", "Pairing code expired — create a new one in the dashboard", 410);
    if (msg.includes("pairing_used")) return errorResponse("pairing_used", "Pairing code already used", 401);
    if (msg.includes("pairing_invalid")) return errorResponse("pairing_invalid", "Unknown pairing code", 401);
    console.error("register-device rpc failed", error);
    return errorResponse("internal", "Registration failed", 500, true);
  }

  const result = (data ?? {}) as { device_node_id?: string };
  // Token is returned exactly once, only after the atomic claim succeeded.
  // device_id is the server node uuid; device_key is the agent's pdx- id
  // (phones keep using theirs as body.device_id; Jio persists both).
  return jsonResponse(
    { device_id: result.device_node_id ?? null, device_key: deviceKey, device_token: deviceToken },
    201,
  );
});
