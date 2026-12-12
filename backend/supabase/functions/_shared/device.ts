// Shared helpers for PDX Session-1 Edge Functions (service role only).
// Device authentication accepts BOTH deployed agent protocols, resolved to
// the same credential row (public.pdx_device_credentials):
//   Session-2 phone agent: Authorization: Bearer <device_token> (+ apikey:
//     publishable key), body.device_id = "pdx-<hex>".
//   Jio Termux heartbeat:  X-Device-Id + X-Device-Token headers, and
//     Authorization: Bearer <publishable key> (ignored if it is the apikey).
// The Supabase service-role key is used here server-side only and is never
// sent to a device; devices only ever hold their per-device token.
import { createClient, type SupabaseClient } from "jsr:@supabase/supabase-js@2";

export function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

export function errorResponse(code: string, message: string, status: number, retryable = false): Response {
  return jsonResponse({ error: { code, message, retryable } }, status);
}

export async function sha256Hex(input: string | Uint8Array): Promise<string> {
  const data = typeof input === "string" ? new TextEncoder().encode(input) : input;
  const digest = await crypto.subtle.digest("SHA-256", data);
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

export function randomToken(bytes = 32): string {
  const buf = new Uint8Array(bytes);
  crypto.getRandomValues(buf);
  return btoa(String.fromCharCode(...buf)).replaceAll("+", "-").replaceAll("/", "_").replaceAll("=", "");
}

export function randomDeviceKey(): string {
  const buf = new Uint8Array(8);
  crypto.getRandomValues(buf);
  return "pdx-" + [...buf].map((b) => b.toString(16).padStart(2, "0")).join("");
}

export function getServiceClient(): SupabaseClient {
  const url = Deno.env.get("SUPABASE_URL");
  const key = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!url || !key) throw new Error("Missing SUPABASE_URL / SUPABASE_SERVICE_ROLE_KEY");
  return createClient(url, key, { auth: { persistSession: false } });
}

export interface DeviceAuth {
  nodeId: string;      // public.device_nodes.id (uuid)
  userId: string;      // owner auth user id
  deviceKey: string;   // agent key: "pdx-<hex>" (or node:<uuid> if none issued)
  displayName: string;
}

export type AuthResult = { device: DeviceAuth } | { error: "unauthorized" | "revoked" };

const DEVICE_KEY_RE = /^pdx-[0-9a-z]{4,64}$/i;
export function isDeviceKey(v: unknown): v is string {
  return typeof v === "string" && DEVICE_KEY_RE.test(v);
}

/** Extract the opaque per-device token from either agent protocol. */
function extractToken(req: Request): string {
  const xToken = req.headers.get("x-device-token") ?? "";
  if (xToken.length >= 32) return xToken;
  const apikey = req.headers.get("apikey") ?? "";
  const auth = req.headers.get("authorization") ?? "";
  const bearer = /^Bearer\s+(.+)$/i.exec(auth)?.[1]?.trim() ?? "";
  // Session-2 sends the device token as Bearer; Jio sends the publishable
  // key as Bearer (same value as apikey) and the token in X-Device-Token.
  if (bearer && bearer !== apikey && !bearer.startsWith("sb_publishable_") && !bearer.startsWith("sb_secret_")) {
    return bearer;
  }
  return "";
}

/**
 * Validate a device token. `identityHint` is any claimed id (header
 * X-Device-Id or body device_id); when present it must match this
 * credential's node id or device key, so a token cannot be replayed as a
 * different device.
 */
export async function authenticateDevice(
  req: Request,
  admin: SupabaseClient,
  identityHint?: string | null,
): Promise<AuthResult> {
  const token = extractToken(req);
  if (token.length < 32) return { error: "unauthorized" };
  const tokenHash = await sha256Hex(token);
  const { data: cred, error } = await admin
    .from("pdx_device_credentials")
    .select("device_node_id,user_id,device_key,revoked_at")
    .eq("token_hash", tokenHash)
    .maybeSingle();
  if (error) {
    console.error("device auth lookup failed", error);
    return { error: "unauthorized" };
  }
  if (!cred) return { error: "unauthorized" };

  const { data: node, error: nodeErr } = await admin
    .from("device_nodes")
    .select("id,display_name,revoked_at,device_key")
    .eq("id", cred.device_node_id)
    .maybeSingle();
  if (nodeErr || !node) return { error: "unauthorized" };

  const hint = (identityHint ?? req.headers.get("x-device-id") ?? "").trim();
  if (hint && hint !== node.id && hint !== cred.device_key && hint !== node.device_key) {
    return { error: "unauthorized" };
  }
  if (cred.revoked_at || node.revoked_at) return { error: "revoked" };

  // Best-effort audit touch; never fail authentication on it.
  const { error: touchErr } = await admin
    .from("pdx_device_credentials")
    .update({ last_used_at: new Date().toISOString() })
    .eq("device_node_id", cred.device_node_id);
  if (touchErr) console.error("credential last_used_at update failed", touchErr);

  return {
    device: {
      nodeId: node.id as string,
      userId: cred.user_id as string,
      deviceKey: (cred.device_key as string) || (node.device_key as string) || "",
      displayName: node.display_name as string,
    },
  };
}

export function authErrorResponse(auth: AuthResult): Response | null {
  if (!("error" in auth)) return null;
  return auth.error === "revoked"
    ? errorResponse("revoked", "Device has been revoked", 403)
    : errorResponse("unauthorized", "Invalid device token", 401);
}

/** Write to the existing JARVIS audit table (public.activity_logs). */
export async function logActivity(
  admin: SupabaseClient,
  userId: string,
  eventType: string,
  summary: string,
  metadata: Record<string, unknown> = {},
): Promise<boolean> {
  const { error } = await admin.from("activity_logs").insert({ user_id: userId, event_type: eventType, summary, metadata });
  if (error) {
    console.error("activity_logs insert failed", eventType, error);
    return false;
  }
  return true;
}
