// req: FR-STU-001, FR-STU-002 (temporary IDs to replace), FR-STU-008 (search), API-STU-01 (keyset list with
//      filters), NFR-PERF (25 rows per page, no COUNT)
"use client";

import { FileUp, Plus, Search } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { LoadMore } from "@/components/app/dialogs";
import { PageHeader } from "@/components/app/page-header";
import { ALL } from "@/components/app/place-select";
import { SchoolChoice, useSchoolHref, useSchoolId } from "@/components/app/school-choice";
import { formatDay } from "@/components/people/fields";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import { Field, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useGrades } from "@/hooks/use-academic";
import { useAppLocale, useMe } from "@/hooks/use-me";
import { nameOf, useDebounced, usePaged } from "@/hooks/use-reference";
import { errorText } from "@/lib/errors";
import { formatNumber, toWesternDigits } from "@/lib/khmer";
import { can } from "@/lib/menu";
import type { StudentRow } from "@/lib/types";

function StudentList({ schoolId }: { schoolId: string }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const router = useRouter();
  const href = useSchoolHref();
  const [q, setQ] = useState("");
  const [gradeId, setGradeId] = useState(ALL);
  const [gender, setGender] = useState(ALL);
  const [temporaryOnly, setTemporaryOnly] = useState(false);
  const search = useDebounced(toWesternDigits(q.trim()));
  const grades = useGrades();
  const list = usePaged<StudentRow>("students", `/api/v1/schools/${schoolId}/students`, {
    q: search,
    gradeId: gradeId === ALL ? undefined : gradeId,
    gender: gender === ALL ? undefined : gender,
    temporaryOnly: temporaryOnly || undefined,
  });
  const rows = list.data?.pages.flatMap((p) => p.items) ?? [];

  return (
    <>
      <div className="grid gap-2 sm:flex sm:flex-wrap sm:items-center">
        <div className="relative sm:w-64">
          <Search className="text-muted-foreground absolute top-1/2 left-2.5 size-4 -translate-y-1/2" />
          <Input className="pl-8" placeholder={t("people.students.searchPlaceholder")} value={q}
            onChange={(e) => setQ(e.target.value)} aria-label={t("common.search")} />
        </div>
        <div className="grid grid-cols-2 gap-2 sm:flex">
          <Select value={gradeId} onValueChange={setGradeId}>
            <SelectTrigger className="w-full sm:w-40" aria-label={t("people.students.grade")}><SelectValue /></SelectTrigger>
            <SelectContent>
              <SelectItem value={ALL}>{t("people.students.allGrades")}</SelectItem>
              {grades.data?.map((g) => <SelectItem key={g.id} value={String(g.id)}>{nameOf(g, locale)}</SelectItem>)}
            </SelectContent>
          </Select>
          <Select value={gender} onValueChange={setGender}>
            <SelectTrigger className="w-full sm:w-36" aria-label={t("people.gender")}><SelectValue /></SelectTrigger>
            <SelectContent>
              <SelectItem value={ALL}>{t("people.students.allGenders")}</SelectItem>
              <SelectItem value="M">{t("people.genders.M")}</SelectItem>
              <SelectItem value="F">{t("people.genders.F")}</SelectItem>
            </SelectContent>
          </Select>
        </div>
        <Field orientation="horizontal" className="w-auto">
          <Switch id="temporaryOnly" checked={temporaryOnly} onCheckedChange={setTemporaryOnly} />
          <FieldLabel htmlFor="temporaryOnly" className="font-normal">{t("people.students.temporaryOnly")}</FieldLabel>
        </Field>
      </div>

      <Card className="py-0">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>{t("people.nameKh")}</TableHead>
              <TableHead className="hidden sm:table-cell">{t("people.students.studentCode")}</TableHead>
              <TableHead className="hidden md:table-cell">{t("people.gender")}</TableHead>
              <TableHead className="hidden lg:table-cell">{t("people.dateOfBirth")}</TableHead>
              <TableHead className="text-right">{t("people.students.class")}</TableHead>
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
              const link = href(`/students/${s.id}`);
              const code = (
                <span className="inline-flex flex-wrap items-center gap-1">
                  <span className="font-mono">{formatNumber(s.studentCode, locale)}</span>
                  {s.temporary && <Badge variant="outline">{t("people.students.temporary")}</Badge>}
                </span>
              );
              return (
                <TableRow key={s.id} className="cursor-pointer" onClick={() => router.push(link)}>
                  <TableCell className="whitespace-normal">
                    <Link href={link} className="font-medium hover:underline" onClick={(e) => e.stopPropagation()}>
                      {s.nameKh}
                    </Link>
                    {s.nameLatin && <div className="text-muted-foreground text-xs">{s.nameLatin}</div>}
                    <div className="text-muted-foreground text-xs sm:hidden">{code}</div>
                  </TableCell>
                  <TableCell className="hidden sm:table-cell">{code}</TableCell>
                  <TableCell className="hidden md:table-cell">{t(`people.genders.${s.gender}`)}</TableCell>
                  <TableCell className="hidden lg:table-cell">{formatDay(s.dateOfBirth, locale)}</TableCell>
                  <TableCell className="text-right">
                    {s.className ?? <span className="text-muted-foreground">—</span>}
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

export default function StudentsPage() {
  const t = useTranslations();
  const { data: me } = useMe();
  const schoolId = useSchoolId();
  const href = useSchoolHref();
  return (
    <>
      <PageHeader
        title={t("people.students.title")}
        actions={can(me, "STUDENT_EDIT") && schoolId && (
          <>
            <Button asChild><Link href={href("/students/new")}><Plus />{t("people.students.new")}</Link></Button>
            <Button variant="outline" asChild>
              <Link href={href("/students/import")}><FileUp />{t("people.students.import")}</Link>
            </Button>
          </>
        )}
      />
      <SchoolChoice />
      {schoolId && <StudentList key={schoolId} schoolId={schoolId} />}
    </>
  );
}
