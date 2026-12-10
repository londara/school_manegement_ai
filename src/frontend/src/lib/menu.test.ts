// req: FR-AUTH-008 (role-based menus)
import { describe, expect, it } from "vitest";
import { can, menuFor } from "./menu";
import type { Me } from "./types";

function user(permissions: string[], roles: string[] = []): Me {
  return {
    id: "1", username: "u", displayName: "U", phone: null, email: null, preferredLanguage: "km",
    mustChangePassword: false, permissions,
    roles: roles.map((code) => ({ code, nameKh: code, nameEn: code, scopeType: "SCHOOL", scopeId: "1" })),
  };
}

const keys = (me: Me) => menuFor(me).flatMap((g) => g.items.map((i) => i.key));

describe("menuFor", () => {
  it("gives a teacher the short teaching menu first", () => {
    const groups = menuFor(user(["ATTENDANCE_TAKE", "ATTENDANCE_VIEW", "SCORE_ENTER"], ["TEACHER"]));
    expect(groups.map((g) => g.key)).toEqual(["main", "teaching"]);
    expect(groups[1].items.map((i) => i.key)).toEqual(["myClasses", "today", "scores"]);
    expect(groups[1].items[1]).toEqual({ key: "today", href: "/attendance/today", icon: "calendarCheck" });
  });

  it("gives the school daily attendance to directors and offices, not to teachers", () => {
    const director = keys(user(["ATTENDANCE_TAKE", "ATTENDANCE_VIEW", "CLASS_MANAGE"], ["SCHOOL_DIRECTOR"]));
    expect(director).toContain("attendance");
    expect(director).not.toContain("today");
    expect(keys(user(["ATTENDANCE_VIEW", "REPORT_VIEW_DISTRICT"], ["DISTRICT_OFFICER"]))).toContain("attendance");
    expect(keys(user(["REPORT_VIEW_DISTRICT"]))).not.toContain("attendance");
  });

  it("shows admin screens only with the right permissions", () => {
    expect(keys(user(["USER_MANAGE"]))).toContain("users");
    expect(keys(user(["USER_MANAGE"]))).not.toContain("roles");
    expect(keys(user(["SYSTEM_ADMIN", "SCHOOL_MANAGE"]))).toEqual(
      expect.arrayContaining(["schools", "roles", "locations"]));
  });

  it("gives parents and students their own menu by role", () => {
    expect(keys(user([], ["PARENT"]))).toContain("myChildren");
    expect(keys(user([], ["STUDENT"]))).toContain("myResults");
    expect(keys(user([], ["STUDENT"]))).not.toContain("myChildren");
  });

  it("drops empty groups; everyone gets announcements (S6-T09)", () => {
    const groups = menuFor(user([]));
    expect(groups.map((g) => g.key)).toEqual(["main"]);
    expect(groups[0].items.map((i) => i.key)).toEqual(["home", "announcements"]);
    expect(groups[0].items[1]).toEqual({ key: "announcements", href: "/announcements", icon: "megaphone" });
  });

  it("Reports is a real screen now, and the audit log needs AUDIT_VIEW (S7-T11)", () => {
    const groups = menuFor(user(["REPORT_VIEW_SCHOOL"]));
    expect(groups.find((g) => g.key === "offices")?.items).toEqual([{ key: "reports", href: "/reports", icon: "chart" }]);
    const director = menuFor(user(["REPORT_VIEW_SCHOOL", "AUDIT_VIEW"]));
    expect(director.find((g) => g.key === "offices")?.items.map((i) => i.key)).toEqual(["reports", "audit"]);
  });

  it("Transfers follow the API's permission, TRANSFER_MANAGE, not STUDENT_EDIT (S7-T14 review m-5)", () => {
    const keys = (perms: string[]) => menuFor(user(perms)).flatMap((g) => g.items.map((i) => i.key));
    expect(keys(["STUDENT_EDIT"])).not.toContain("transfers");
    expect(keys(["TRANSFER_MANAGE"])).toContain("transfers");
  });

  it("can() is false without a user", () => {
    expect(can(undefined, "USER_MANAGE")).toBe(false);
    expect(can(user(["USER_MANAGE"]), "USER_MANAGE")).toBe(true);
  });
});
