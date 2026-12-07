// req: S1-T15, FR-ORG-001, API-SCH-01 (keyset list in scope), NFR-PERF (25 rows per page, no COUNT)
"use client";

import { Plus, Search } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { LoadMore } from "@/components/app/dialogs";
import { PageHeader } from "@/components/app/page-header";
import { ALL, PlaceSelect } from "@/components/app/place-select";
import { ActiveBadge, StatusFilter } from "@/components/app/status";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Skeleton } from "@/components/ui/skeleton";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useAppLocale, useMe } from "@/hooks/use-me";
import { nameOf, useDebounced, useDistricts, usePaged, useProvinces } from "@/hooks/use-reference";
import { errorText } from "@/lib/errors";
import { formatNumber, toWesternDigits } from "@/lib/khmer";
import { can } from "@/lib/menu";
import type { SchoolRow } from "@/lib/types";

export default function SchoolsPage() {
  const t = useTranslations();
  const locale = useAppLocale();
  const router = useRouter();
  const { data: me } = useMe();
  const [q, setQ] = useState("");
  const [provinceId, setProvinceId] = useState<string>();
  const [districtId, setDistrictId] = useState<string>();
  const [status, setStatus] = useState(ALL);
  const search = useDebounced(toWesternDigits(q.trim()));

  const provinces = useProvinces();
  const districts = useDistricts(provinceId);
  const list = usePaged<SchoolRow>("schools", "/api/v1/schools", {
    q: search,
    provinceId,
    districtId,
    isActive: status === ALL ? undefined : status,
  });
  const rows = list.data?.pages.flatMap((p) => p.items) ?? [];
  const provinceName = (id: string) => nameOf(provinces.data?.find((p) => p.id === id), locale);

  return (
    <>
      <PageHeader
        title={t("schools.title")}
        actions={can(me, "SCHOOL_MANAGE") && (
          <Button asChild><Link href="/schools/new"><Plus />{t("schools.new")}</Link></Button>
        )}
      />

      <div className="grid gap-2 sm:flex sm:flex-wrap">
        <div className="relative sm:w-64">
          <Search className="text-muted-foreground absolute top-1/2 left-2.5 size-4 -translate-y-1/2" />
          <Input className="pl-8" placeholder={t("schools.searchPlaceholder")} value={q}
            onChange={(e) => setQ(e.target.value)} aria-label={t("common.search")} />
        </div>
        <PlaceSelect places={provinces.data} value={provinceId} allowAll className="w-full sm:w-44" label={t("schools.province")}
          onChange={(v) => { setProvinceId(v); setDistrictId(undefined); }} />
        {provinceId && (
          <PlaceSelect places={districts.data} value={districtId} allowAll className="w-full sm:w-44" label={t("schools.district")}
            onChange={setDistrictId} />
        )}
        <StatusFilter value={status} onChange={setStatus} />
      </div>

      <Card className="py-0">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>{t("schools.nameKh")}</TableHead>
              <TableHead className="hidden sm:table-cell">{t("schools.emisCode")}</TableHead>
              <TableHead className="hidden md:table-cell">{t("schools.province")}</TableHead>
              <TableHead className="text-right">{t("schools.status")}</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {list.isPending && Array.from({ length: 5 }, (_, i) => (
              <TableRow key={i}><TableCell colSpan={4}><Skeleton className="h-5 w-full" /></TableCell></TableRow>
            ))}
            {list.isError && (
              <TableRow><TableCell colSpan={4} className="text-destructive py-8 text-center">
                {errorText(list.error, t)}
              </TableCell></TableRow>
            )}
            {list.isSuccess && rows.length === 0 && (
              <TableRow><TableCell colSpan={4} className="text-muted-foreground py-8 text-center">
                {t("common.nothingFound")}
              </TableCell></TableRow>
            )}
            {rows.map((s) => (
              <TableRow key={s.id} className="cursor-pointer" onClick={() => router.push(`/schools/${s.id}`)}>
                <TableCell>
                  <Link href={`/schools/${s.id}`} className="font-medium hover:underline" onClick={(e) => e.stopPropagation()}>
                    {s.nameKh}
                  </Link>
                  {s.nameEn && <div className="text-muted-foreground text-xs">{s.nameEn}</div>}
                </TableCell>
                <TableCell className="hidden sm:table-cell">{s.emisCode ? formatNumber(s.emisCode, locale) : "—"}</TableCell>
                <TableCell className="hidden md:table-cell">{provinceName(s.provinceId)}</TableCell>
                <TableCell className="text-right"><ActiveBadge active={s.active} /></TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </Card>
      <LoadMore hasMore={!!list.hasNextPage} loading={list.isFetchingNextPage} onClick={() => list.fetchNextPage()} />
    </>
  );
}
