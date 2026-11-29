/**
 * Firestore `files` collection helpers for the storage router.
 *
 * Record shape (per plan §7.2 / research):
 *   provider, url, delete_token, sha256, size, mime, expires_at, status,
 *   + ownerUid, kind, filename, key, createdAt, mirrored, previousProvider,
 *   previousUrl. `expires_at` is 0 for permanent providers, a unix-ms
 *   timestamp for expiring ones (Pixeldrain: +60 days).
 *
 * Only the Worker writes these rows (service account). The app reads the
 * URL only. No secret is ever stored in a record.
 */

function toValue(value) {
  if (value === null || value === undefined) return { nullValue: null };
  if (typeof value === "string") return { stringValue: value };
  if (typeof value === "boolean") return { booleanValue: value };
  if (Number.isInteger(value)) return { integerValue: String(value) };
  if (typeof value === "number") return { doubleValue: value };
  return { stringValue: String(value) };
}

export function recordToFirestoreFields(record) {
  return Object.fromEntries(
    Object.entries(record)
      .filter(([, value]) => value !== undefined)
      .map(([key, value]) => [key, toValue(value)])
  );
}

export function firestoreValueToJs(value) {
  if (!value) return null;
  if ("stringValue" in value) return value.stringValue;
  if ("integerValue" in value) return Number(value.integerValue);
  if ("doubleValue" in value) return value.doubleValue;
  if ("booleanValue" in value) return value.booleanValue;
  if ("timestampValue" in value) return Date.parse(value.timestampValue);
  if ("nullValue" in value) return null;
  if (value.arrayValue) return (value.arrayValue.values || []).map(firestoreValueToJs);
  if (value.mapValue) {
    return Object.fromEntries(
      Object.entries(value.mapValue.fields || {}).map(([k, v]) => [k, firestoreValueToJs(v)])
    );
  }
  return null;
}

export function firestoreDocToRecord(doc) {
  if (!doc || typeof doc !== "object") return null;
  const id = String(doc.name || "").split("/").pop() || null;
  const fields = Object.fromEntries(
    Object.entries(doc.fields || {}).map(([k, v]) => [k, firestoreValueToJs(v)])
  );
  return { id, ...fields };
}

async function firestoreFetch(projectId, path, token, { method = "GET", body } = {}) {
  const response = await fetch(
    `https://firestore.googleapis.com/v1/projects/${encodeURIComponent(projectId)}/databases/(default)/documents${path}`,
    {
      method,
      headers: {
        Authorization: `Bearer ${token}`,
        ...(body ? { "Content-Type": "application/json" } : {})
      },
      ...(body ? { body: JSON.stringify(body) } : {})
    }
  );
  return response;
}

/** Create/overwrite one files-row. Returns true on success. */
export async function writeFileRecord(projectId, token, recordId, record) {
  const fields = recordToFirestoreFields(record);
  const updateMask = Object.keys(fields).map(k => `updateMask.fieldPaths=${encodeURIComponent(k)}`).join("&");
  const response = await firestoreFetch(
    projectId,
    `/files/${encodeURIComponent(recordId)}?${updateMask}`,
    token,
    { method: "PATCH", body: { fields } }
  );
  return response.ok;
}

/** Read one files-row by id, or null. */
export async function readFileRecord(projectId, token, recordId) {
  const response = await firestoreFetch(projectId, `/files/${encodeURIComponent(recordId)}`, token);
  if (response.status === 404) return null;
  if (!response.ok) throw new Error(`Firestore files read failed (HTTP ${response.status})`);
  return firestoreDocToRecord(await response.json());
}

/**
 * List active files whose expires_at is within `withinMs` from `now`
 * (and not yet mirrored). Uses a structured query so the cron job only
 * fetches due rows instead of scanning the collection.
 */
export async function listExpiringFiles(projectId, token, { withinMs, now = Date.now(), pageSize = 50 } = {}) {
  const response = await fetch(
    `https://firestore.googleapis.com/v1/projects/${encodeURIComponent(projectId)}/databases/(default)/documents:runQuery`,
    {
      method: "POST",
      headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
      body: JSON.stringify({
        structuredQuery: {
          from: [{ collectionId: "files" }],
          where: {
            compositeFilter: {
              op: "AND",
              filters: [
                { fieldFilter: { field: { fieldPath: "status" }, op: "EQUAL", value: { stringValue: "active" } } },
                { fieldFilter: { field: { fieldPath: "mirrored" }, op: "EQUAL", value: { booleanValue: false } } },
                { fieldFilter: { field: { fieldPath: "expires_at" }, op: "LESS_THAN_OR_EQUAL", value: { integerValue: String(now + withinMs) } } },
                { fieldFilter: { field: { fieldPath: "expires_at" }, op: "GREATER_THAN", value: { integerValue: "0" } } }
              ]
            }
          },
          orderBy: [{ field: { fieldPath: "expires_at" }, direction: "ASCENDING" }],
          limit: pageSize
        }
      })
    }
  );
  if (!response.ok) throw new Error(`Firestore expiring-files query failed (HTTP ${response.status})`);
  const rows = await response.json().catch(() => []);
  return (Array.isArray(rows) ? rows : [])
    .map(row => firestoreDocToRecord(row.document))
    .filter(Boolean);
}
