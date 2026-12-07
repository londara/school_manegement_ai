// req: FR-ADM-004, API-STF-01 (current staff of a school, keyset paged), API-STF-05 (add from another school),
//      NFR-PERF (25 rows per page, no COUNT)
"use client";

import { FileUp, KeyRound, Plus, Search } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { LoadMore } from "@/components/app/dialogs";
import { PageHeader } from "@/components/app/page-header";
import { ALL } from "@/components/app/place-select";
import { SchoolChoice, useSchoolHref, useSchoolId } from "@/components/app/school-choice";
import { AddStaffDialog } from "@/components/people/add-staff-dialog";
import { formatDay, POSITIONS } from "@/components/people/fields";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useAppLocale, useMe } from "@/hooks/use-me";
import { useDebounced, usePaged } from "@/hooks/use-reference";
import { errorText } from "@/lib/errors";
import { formatNumber, toWesternDigits } from "@/lib/khmer";
import { can } from "@/lib/menu";
import type { StaffRow } from "@/lib/types";

function StaffList({ schoolId }: { schoolId: string }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const router = useRouter();
  const href = useSchoolHref();
  const [q, setQ] = useState("");
  const [position, setPosition] = useState(ALL);
  const search = useDebounced(toWesternDigits(q.trim()));
  const list = usePaged<StaffRow>("staff", `/api/v1/schools/${schoolId}/staff`, {
    q: search,
    position: position === ALL ? undefined : position,
  });
  const rows = list.data?.pages.flatMap((p) => p.items) ?? [];
  const position_ = (p: string) => t(`people.positions.${p}` as "people.positions.TEACHER");

  return (
    <>
      <div className="grid gap-2 sm:flex sm:flex-wrap">
        <div className="relative sm:w-64">
          <Search className="text-muted-foreground absolute top-1/2 left-2.5 size-4 -translate-y-1/2" />
          <Input className="pl-8" placeholder={t("people.staff.searchPlaceholder")} value={q}
            onChange={(e) => setQ(e.target.value)} aria-label={t("common.search")} />
        </div>
        <Select value={position} onValueChange={setPosition}>
          <SelectTrigger className="w-full sm:w-52" aria-label={t("people.staff.position")}><SelectValue /></SelectTrigger>
          <SelectContent>
            <SelectItem value={ALL}>{t("people.staff.allPositions")}</SelectItem>
            {POSITIONS.map((p) => <SelectItem key={p} value={p}>{position_(p)}</SelectItem>)}
          </SelectContent>
        </Select>
      </div>

      <Card className="py-0">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>{t("people.nameKh")}</TableHead>
              <TableHead className="hidden sm:table-cell">{t("people.staff.position")}</TableHead>
              <TableHead className="hidden md:table-cell">{t("people.staff.staffCode")}</TableHead>
              <TableHead className="hidden lg:table-cell">{t("people.staff.startDate")}</TableHead>
              <TableHead className="text-right"><span className="sr-only">{t("people.staff.hasLogin")}</span></TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {list.isPending && Array.from({ length: 5 }, (_, i) => (
              <TableRow key={i}><TableCell colSpan={5}><Skeleton className="h-5 w-full" /></TableCell></TableRow>
            ))}
            {list.isError && (
              <TableRow><TableCell colSpan={5} className="text-destructive py-8 text-center whitespace-normal">
                {errorText(list.error, t)}
              </TableCell></TableRow>
            )}
            {list.isSuccess && rows.length === 0 && (
              <TableRow><TableCell colSpan={5} className="text-muted-foreground py-8 text-center">
                {t("common.nothingFound")}
              </TableCell></TableRow>
            )}
            {rows.map((s) => {
              const link = href(`/staff/${s.staffId}`);
              return (
                <TableRow key={s.assignmentId} className="cursor-pointer" onClick={() => router.push(link)}>
                  <TableCell className="whitespace-normal">
                    <Link href={link} className="font-medium hover:underline" onClick={(e) => e.stopPropagation()}>
                      {s.nameKh}
                    </Link>
                    {s.nameLatin && <div className="text-muted-foreground text-xs">{s.nameLatin}</div>}
                    <div className="text-muted-foreground text-xs sm:hidden">{position_(s.position)}</div>
                  </TableCell>
                  <TableCell className="hidden sm:table-cell">{position_(s.position)}</TableCell>
                  <TableCell className="hidden font-mono md:table-cell">
                    {s.staffCode ? formatNumber(s.staffCode, locale) : "—"}
                  </TableCell>
                  <TableCell className="hidden lg:table-cell">{formatDay(s.startDate, locale)}</TableCell>
                  <TableCell className="text-right">
                    {s.hasLogin && (
                      <Badge variant="secondary"><KeyRound />{t("people.staff.hasLogin")}</Badge>
                    )}
                  </TableCell>
                </TableRow>
              );
            })}
          </TableBody>
        </Table>
      </Card>
      <LoadMore hasMore={!!list.hasNextPage} loading={list.isFetchingNextPage} onClick={() => list.fetchNextPage()} />
    </>
  );
}

export default function StaffPage() {
  const t = useTranslations();
  const { data: me } = useMe();
  const schoolId = useSchoolId();
  const href = useSchoolHref();
  const canManage = can(me, "STAFF_MANAGE");
  return (
    <>
      <PageHeader
        title={t("people.staff.title")}
        actions={canManage && schoolId && (
          <>
            <Button asChild><Link href={href("/staff/new")}><Plus />{t("people.staff.new")}</Link></Button>
            <Button variant="outline" asChild><Link href={href("/staff/import")}><FileUp />{t("people.staff.import")}</Link></Button>
            <AddStaffDialog schoolId={schoolId} />
          </>
        )}
      />
      <SchoolChoice />
      {schoolId && <StaffList key={schoolId} schoolId={schoolId} />}
    </>
  );
}
