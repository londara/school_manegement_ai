// req: S4-T07, FR-RES-003, API-RES-03, NFR-USE-05 (Khmer digits) — a class's ranking list: rank / class size, total,
// average, percent, mention; printable.
"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowLeft, Printer } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { PageHeader } from "@/components/app/page-header";
import { useSchoolHref } from "@/components/app/school-choice";
import { Button } from "@/components/ui/button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useAppLocale } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { formatDate, formatNumber } from "@/lib/khmer";
import type { RankingList, ResultType } from "@/lib/types";
import { cn } from "@/lib/utils";
import { StateRows } from "../academic/shared";
import { useClassDetail } from "../classes/shared";

/** Which results to list: the type and its period or semester (a year needs neither). */
export type RankingTarget = { type: ResultType; periodId?: string; semesterId?: string };

export function RankingView({ classId, target }: { classId: string; target: RankingTarget }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const schoolHref = useSchoolHref();
  const cls = useClassDetail(classId);
  const ranking = useQuery({
    queryKey: ["ranking", classId, target.type, target.periodId ?? "", target.semesterId ?? ""],
    queryFn: () => api<RankingList>(`/api/v1/classes/${classId}/results`, {
      query: { resultType: target.type, assessmentPeriodId: target.periodId, semesterId: target.semesterId },
    }),
    retry: false,
  });
  const r = ranking.data;
  const n = (v: number | string) => formatNumber(v, locale);
  const fixed = (v: number) => n(v.toFixed(2));
  const className = r?.className ?? cls.data?.name;

  return (
    <>
      <PageHeader
        title={className ? `${t("scores.ranking.title")} · ${className}` : t("scores.ranking.title")}
        description={(
          <>
            {t(`scores.ranking.${target.type}`)}
            {r?.calculatedAt && ` · ${t("scores.ranking.calculatedAt", { date: formatDate(r.calculatedAt, locale) })}`}
          </>
        )}
        actions={(
          <div className="flex gap-2 print:hidden">
            <Button variant="outline" asChild>
              <Link href={schoolHref("/scores")}><ArrowLeft />{t("scores.ranking.back")}</Link>
            </Button>
            <Button variant="outline" onClick={() => window.print()} disabled={!r || r.rows.length === 0}>
              <Printer />{t("scores.ranking.print")}
            </Button>
          </div>
        )}
      />
      <div className="overflow-x-auto rounded-md border print:overflow-visible print:border-0">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead className="w-20">{t("scores.ranking.rank")}</TableHead>
              <TableHead className="hidden sm:table-cell print:table-cell">{t("scores.ranking.code")}</TableHead>
              <TableHead>{t("scores.ranking.name")}</TableHead>
              <TableHead className="text-right">{t("scores.ranking.total")}</TableHead>
              <TableHead className="text-right">{t("scores.ranking.average")}</TableHead>
              <TableHead className="hidden text-right sm:table-cell print:table-cell">{t("scores.ranking.percent")}</TableHead>
              <TableHead>{t("scores.ranking.mention")}</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            <StateRows query={ranking} colSpan={7} empty={false} />
            {r && r.rows.length === 0 && (
              <TableRow>
                <TableCell colSpan={7} className="text-muted-foreground py-8 text-center">
                  {t("scores.ranking.notCalculated")}
                </TableCell>
              </TableRow>
            )}
            {r?.rows.map((row) => (
              <TableRow key={row.enrollmentId}>
                <TableCell className="font-semibold tabular-nums">
                  {t("scores.ranking.of", { rank: n(row.rank), size: n(row.classSize) })}
                </TableCell>
                <TableCell className="hidden font-mono text-xs sm:table-cell print:table-cell">{row.studentCode}</TableCell>
                <TableCell>
                  <span className="font-medium">{row.nameKh}</span>
                  {row.nameLatin && locale === "en" && (
                    <span className="text-muted-foreground block text-xs">{row.nameLatin}</span>
                  )}
                </TableCell>
                <TableCell className="text-right tabular-nums">{fixed(row.total)}</TableCell>
                <TableCell className="text-right font-semibold tabular-nums">{fixed(row.average)}</TableCell>
                <TableCell className="hidden text-right tabular-nums sm:table-cell print:table-cell">
                  {fixed(row.percent)}
                </TableCell>
                <TableCell className={cn(row.passing === false && "text-destructive")}>
                  {(locale === "en" ? row.mentionEn : row.mentionKh) ?? row.mentionKh ?? ""}
                  {row.letterGrade && ` (${row.letterGrade})`}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
    </>
  );
}
