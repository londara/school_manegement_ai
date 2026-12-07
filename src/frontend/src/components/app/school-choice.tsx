// req: API §4 (scope), NFR-USE-03 — school screens work on one school: the user's own, or one chosen by
// nationwide users (super admin, officers). The choice lives in the URL (?school=) so links keep it.
"use client";

import { useTranslations } from "next-intl";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { callerSchool, SchoolPicker } from "@/components/app/role-fields";
import { Card, CardContent } from "@/components/ui/card";
import { useMe } from "@/hooks/use-me";

/** The school the screen works on: {@code ?school=} or the user's own school role. */
export function useSchoolId(): string | undefined {
  const params = useSearchParams();
  const { data: me } = useMe();
  return params.get("school") ?? callerSchool(me);
}

/** Adds {@code ?school=} to a link when the user picked a school (nationwide users). */
export function useSchoolHref() {
  const params = useSearchParams();
  const school = params.get("school");
  return (path: string) => (school ? `${path}${path.includes("?") ? "&" : "?"}school=${school}` : path);
}

/**
 * For users without a school role: a school picker that sets {@code ?school=}. Renders nothing for school
 * staff (their school is fixed by their role).
 */
export function SchoolChoice() {
  const t = useTranslations();
  const router = useRouter();
  const pathname = usePathname();
  const params = useSearchParams();
  const { data: me } = useMe();
  if (!me || callerSchool(me)) return null;
  const value = params.get("school") ?? undefined;
  return (
    <Card className="py-3">
      <CardContent className="space-y-2 px-3">
        <p className="text-muted-foreground text-sm">{t("schools.choose")}</p>
        <SchoolPicker value={value} onChange={(id) => {
          const next = new URLSearchParams(params.toString());
          if (id) next.set("school", id); else next.delete("school");
          router.replace(`${pathname}?${next.toString()}`);
        }} />
      </CardContent>
    </Card>
  );
}
