// req: FR-CLS-001 (classes of a school year by grade), FR-CLS-002 (homeroom), EXT-003 (track), API-CLS-01
"use client";

import { Info } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { PageHeader } from "@/components/app/page-header";
import { SchoolChoice, useSchoolHref, useSchoolId } from "@/components/app/school-choice";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Card, CardHeader, CardTitle } from "@/components/ui/card";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useYears } from "@/hooks/use-academic";
import { useAppLocale, useMe } from "@/hooks/use-me";
import { errorText } from "@/lib/errors";
import { formatNumber } from "@/lib/khmer";
import { can } from "@/lib/menu";
import type { ClassRow } from "@/lib/types";
import { ClassCreateDialog } from "./class-create-dialog";
import { isNoCurrentYear, useAcademicNames, useClassList } from "./shared";

/** The /classes screen: year select, classes grouped by grade, "New class". */
export function ClassListView() {
  const t = useTranslations();
  const locale = useAppLocale();
  const router = useRouter();
  const href = useSchoolHref();
  const { data: me } = useMe();
  const schoolId = useSchoolId();
  const years = useYears();
  const names = useAcademicNames();
  // undefined = the current year (the server picks it)
  const [yearId, setYearId] = useState<string>();
  const list = useClassList(schoolId, yearId);
  const shownYear = yearId ?? list.data?.academicYearId ?? years.data?.find((y) => y.current)?.id;

  const groups = new Map<number, ClassRow[]>();
  for (const c of list.data?.items ?? []) groups.set(c.gradeId, [...(groups.get(c.gradeId) ?? []), c]);

  return (
    <>
      <PageHeader
        title={t("classes.title")}
        description={t("classes.description")}
        actions={schoolId && shownYear && can(me, "CLASS_MANAGE") && (
          <ClassCreateDialog schoolId={schoolId} academicYearId={shownYear} />
        )}
      />
      <SchoolChoice />

      {schoolId && (
        <>
          <div className="flex items-center gap-2">
            <Select value={shownYear ?? ""} onValueChange={setYearId} disabled={!years.data?.length}>
              <SelectTrigger className="w-full sm:w-56" aria-label={t("classes.year")}>
                <SelectValue placeholder={t("classes.year")} />
              </SelectTrigger>
              <SelectContent>
                {years.data?.map((y) => (
                  <SelectItem key={y.id} value={y.id}>
                    {formatNumber(y.name, locale)}{y.current ? ` (${t("classes.current")})` : ""}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </div>

          {list.isPending && <Skeleton className="h-64 w-full" />}
          {list.isError && (isNoCurrentYear(list.error) ? (
            <Alert><Info /><AlertDescription>{t("classes.noCurrentYear")}</AlertDescription></Alert>
          ) : (
            <p className="text-destructive">{errorText(list.error, t)}</p>
          ))}
          {list.isSuccess && groups.size === 0 && (
            <Card className="text-muted-foreground p-8 text-center">{t("classes.noClasses")}</Card>
          )}

          {[...groups.entries()].map(([gradeId, rows]) => (
            <Card key={gradeId} className="gap-0 pb-0">
              <CardHeader className="pb-3">
                <CardTitle>{names.grade(gradeId)}</CardTitle>
              </CardHeader>
              <Table>
                <TableHeader>
                  <TableRow>
                    <TableHead>{t("classes.name")}</TableHead>
                    <TableHead className="hidden sm:table-cell">{t("classes.shift")}</TableHead>
                    <TableHead className="hidden md:table-cell">{t("classes.homeroom")}</TableHead>
                    <TableHead className="text-right">{t("classes.students")}</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {rows.map((c) => (
                    <TableRow key={c.id} className="cursor-pointer" onClick={() => router.push(href(`/classes/${c.id}`))}>
                      <TableCell>
                        <Link href={href(`/classes/${c.id}`)} className="font-medium hover:underline"
                          onClick={(e) => e.stopPropagation()}>
                          {c.name}
                        </Link>
                        {c.trackId && <div className="text-muted-foreground text-xs">{names.track(c.trackId)}</div>}
                        <div className="text-muted-foreground text-xs md:hidden">
                          <span className="sm:hidden">{t(`classes.shifts.${c.shift}`)} · </span>
                          {c.homeroomName ?? t("classes.noHomeroom")}
                        </div>
                      </TableCell>
                      <TableCell className="hidden sm:table-cell">{t(`classes.shifts.${c.shift}`)}</TableCell>
                      <TableCell className="hidden md:table-cell">
                        {c.homeroomName ?? <span className="text-muted-foreground">—</span>}
                      </TableCell>
                      <TableCell className="text-right tabular-nums">{formatNumber(c.students, locale)}</TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </Card>
          ))}
        </>
      )}
    </>
  );
}
