// req: FR-AUTH-008 (role-based menus), Proposal §5.1 (menu tree), NFR-USE-03 (teacher phone-first)
import type { Me } from "./types";

/** Icon names resolved by the sidebar (lucide). */
export type MenuIcon =
  | "home" | "calendarCheck" | "clipboard" | "users" | "school" | "graduation" | "book" | "megaphone"
  | "chart" | "shield" | "map" | "child" | "staff";

export type MenuItem = {
  key: string;
  href: string;
  icon: MenuIcon;
  /** Sprint in which the screen arrives; undefined = available now. */
  sprint?: number;
};

export type MenuGroup = { key: string; items: MenuItem[] };

/** any: one of these permissions; all: every one of these; roles: one of these role codes. */
type Rule = { item: MenuItem; any?: string[]; all?: string[]; roles?: string[] };

const has = (me: Me, any?: string[], roles?: string[], all?: string[]) =>
  (!any || any.some((p) => me.permissions.includes(p))) &&
  (!all || all.every((p) => me.permissions.includes(p))) &&
  (!roles || me.roles.some((r) => roles.includes(r.code)));

const GROUPS: { key: string; rules: Rule[] }[] = [
  {
    key: "main",
    rules: [
      { item: { key: "home", href: "/", icon: "home" } },
      // S6-T09: everyone reads the announcements meant for them; ANNOUNCEMENT_MANAGE also writes
      { item: { key: "announcements", href: "/announcements", icon: "megaphone" } },
    ],
  },
  {
    // Teacher menu first and short: phone-first (Proposal §5.1)
    key: "teaching",
    rules: [
      { item: { key: "myClasses", href: "/teaching", icon: "book" }, roles: ["TEACHER"] },
      // S3-T08: the teacher takes attendance of their own classes
      { item: { key: "today", href: "/attendance/today", icon: "calendarCheck" }, roles: ["TEACHER"],
        all: ["ATTENDANCE_TAKE"] },
      // S3-T09: the whole school on one day (director, admin staff, offices)
      { item: { key: "attendance", href: "/attendance", icon: "calendarCheck" }, all: ["ATTENDANCE_VIEW"],
        any: ["CLASS_MANAGE", "REPORT_VIEW_SCHOOL", "REPORT_VIEW_DISTRICT", "REPORT_VIEW_PROVINCE", "REPORT_VIEW_NATIONAL"] },
      // S4-T06: teachers enter scores of their classes (S4-T07 adds the director's school view)
      { item: { key: "scores", href: "/scores", icon: "clipboard" }, any: ["SCORE_ENTER", "SCORE_APPROVE"] },
    ],
  },
  {
    key: "school",
    rules: [
      { item: { key: "students", href: "/students", icon: "graduation" }, any: ["STUDENT_EDIT"] },
      { item: { key: "classes", href: "/classes", icon: "book" }, any: ["CLASS_MANAGE"] },
      { item: { key: "staff", href: "/staff", icon: "staff" }, any: ["STAFF_MANAGE"] },
      // S5-T09: report books are opened from the ranking list (Scores); promotion at year end
      { item: { key: "promotion", href: "/classes/promotion", icon: "graduation" }, any: ["CLASS_MANAGE"] },
      // S7-T10: transfers between schools; national exam results of the school
      { item: { key: "transfers", href: "/transfers", icon: "school" }, any: ["TRANSFER_MANAGE"] },
      { item: { key: "nationalExams", href: "/national-exams", icon: "clipboard" }, any: ["STUDENT_EDIT"],
        all: ["RESULT_VIEW"] },
    ],
  },
  {
    key: "family",
    rules: [
      { item: { key: "myChildren", href: "/my-children", icon: "child" }, roles: ["PARENT"] },
      { item: { key: "myResults", href: "/my-results", icon: "clipboard" }, roles: ["STUDENT"] },
    ],
  },
  {
    key: "offices",
    rules: [
      { item: { key: "schools", href: "/schools", icon: "school" },
        any: ["SCHOOL_MANAGE", "REPORT_VIEW_DISTRICT", "REPORT_VIEW_PROVINCE", "REPORT_VIEW_NATIONAL"] },
      // S7-T11: dashboards and reports of the user's area
      { item: { key: "reports", href: "/reports", icon: "chart" },
        any: ["REPORT_VIEW_SCHOOL", "REPORT_VIEW_DISTRICT", "REPORT_VIEW_PROVINCE", "REPORT_VIEW_NATIONAL"] },
      { item: { key: "audit", href: "/audit", icon: "shield" }, any: ["AUDIT_VIEW"] },
    ],
  },
  {
    key: "admin",
    rules: [
      { item: { key: "users", href: "/users", icon: "users" }, any: ["USER_MANAGE"] },
      { item: { key: "roles", href: "/settings/roles", icon: "shield" }, any: ["SYSTEM_ADMIN"] },
      { item: { key: "academic", href: "/settings/academic", icon: "calendarCheck" },
        any: ["CURRICULUM_MANAGE", "SYSTEM_ADMIN"] },
      { item: { key: "locations", href: "/settings/locations", icon: "map" }, any: ["SYSTEM_ADMIN"] },
    ],
  },
];

/** The menu of the logged-in user: only the groups and items their roles allow. */
export function menuFor(me: Me): MenuGroup[] {
  return GROUPS.map((g) => ({
    key: g.key,
    items: g.rules.filter((r) => has(me, r.any, r.roles, r.all)).map((r) => r.item),
  })).filter((g) => g.items.length > 0);
}

/** Tells whether the user may open a page (used to hide buttons; the backend still enforces). */
export function can(me: Me | undefined, permission: string): boolean {
  return !!me && me.permissions.includes(permission);
}
