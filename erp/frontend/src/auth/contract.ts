export const ERP_AUTH_PATH = "/api/v1/auth";
export const ERP_SESSION_COOKIE = "SOLOERP_ERP_SESSION";
export const LOGIN_ID_MAX_LENGTH = 160;
export const PASSWORD_MAX_LENGTH = 128;

export type StaffSession = {
  employeeId: string;
  displayName: string;
  roles: string[];
  locationIds: string[];
};

export function isStaffSession(value: unknown): value is StaffSession {
  if (typeof value !== "object" || value === null) return false;

  return (
    "employeeId" in value &&
    typeof value.employeeId === "string" &&
    "displayName" in value &&
    typeof value.displayName === "string" &&
    "roles" in value &&
    Array.isArray(value.roles) &&
    value.roles.every((role) => typeof role === "string") &&
    "locationIds" in value &&
    Array.isArray(value.locationIds) &&
    value.locationIds.every((location) => typeof location === "string")
  );
}
