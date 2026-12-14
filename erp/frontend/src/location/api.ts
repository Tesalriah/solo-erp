import { requestAdmin, writeAdmin, type Page, type Reference } from "../catalog/api";

export const locationTypes = {
  HEAD_OFFICE: "본사",
  WAREHOUSE: "물류센터",
  STORE: "매장",
} as const;

export type LocationType = keyof typeof locationTypes;
export type Location = Reference & { type: LocationType };

export function listLocations(q: string, page: number, signal: AbortSignal) {
  const params = new URLSearchParams({ page: String(page), size: "20" });
  if (q) params.set("q", q);
  return requestAdmin<Page<Location>>("locations?" + params, { signal });
}

export function getLocation(id: string, signal: AbortSignal) {
  return requestAdmin<Location>("locations/" + encodeURIComponent(id), { signal });
}

export function createLocation(input: Pick<Location, "code" | "name" | "type">) {
  return writeAdmin<Location>("locations", "POST", input);
}

export function updateLocation(id: string, input: Partial<Pick<Location, "name" | "active">>) {
  return writeAdmin<Location>("locations/" + encodeURIComponent(id), "PATCH", input);
}
