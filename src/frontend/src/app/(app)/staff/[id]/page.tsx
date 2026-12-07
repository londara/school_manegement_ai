// req: FR-ADM-004, API-STF-02 (details + assignment history), API-STF-04 (edit with version), API-STF-06 (end)
"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowLeft } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useParams } from "next/navigation";
import { PageHeader } from "@/components/app/page-header";
import { useSchoolHref } from "@/components/app/school-choice";
import { StaffAssignments } from "@/components/people/staff-assignments";
import { staffKey, StaffForm } from "@/components/people/staff-form";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { useAppLocale, useMe } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { errorText } from "@/lib/errors";
import { formatNumber } from "@/lib/khmer";
import { can } from "@/lib/menu";
import type { Staff } from "@/lib/types";

export default function StaffMemberPage() {
  const t = useTranslations();
  const locale = useAppLocale();
  const href = useSchoolHref();
  const { id } = useParams<{ id: string }>();
  const { data: me } = useMe();
  const canManage = can(me, "STAFF_MANAGE");
  const staff = useQuery({ queryKey: staffKey(id), queryFn: () => api<Staff>(`/api/v1/staff/${id}`) });
  const s = staff.data;
  const current = s?.assignments.find((a) => !a.endDate);
  return (
    <>
      <PageHeader
        title={s?.nameKh ?? t("people.staff.title")}
        description={s && (
          <span className="flex flex-wrap items-center gap-2">
            {s.nameLatin && <span>{s.nameLatin}</span>}
            {s.staffCode && <span className="font-mono">{formatNumber(s.staffCode, locale)}</span>}
            {current && (
              <Badge variant="secondary">{t(`people.positions.${current.position}` as "people.positions.TEACHER")}</Badge>
            )}
            {s.userId && <Badge variant="outline">{t("people.staff.hasLogin")}</Badge>}
          </span>
        )}
        actions={<Button variant="outline" asChild><Link href={href("/staff")}><ArrowLeft />{t("common.back")}</Link></Button>}
      />
      {staff.isPending && <Skeleton className="h-96 w-full" />}
      {staff.isError && <p className="text-destructive">{errorText(staff.error, t)}</p>}
      {s && (
        <div className="space-y-6">
          <StaffForm key={s.version} staff={s} readOnly={!canManage} />
          <StaffAssignments staff={s} canManage={canManage} />
        </div>
      )}
    </>
  );
}
