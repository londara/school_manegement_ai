// req: S1-T15, FR-AUTH-006, API-USR-01 (users in the caller's scope, keyset paging)
"use client";

import { Lock, Plus, Search } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { LoadMore } from "@/components/app/dialogs";
import { PageHeader } from "@/components/app/page-header";
import { ALL } from "@/components/app/place-select";
import { ActiveBadge, StatusFilter } from "@/components/app/status";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Skeleton } from "@/components/ui/skeleton";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useAppLocale, useMe } from "@/hooks/use-me";
import { useDebounced, usePaged } from "@/hooks/use-reference";
import { errorText } from "@/lib/errors";
import { formatNumber, toWesternDigits } from "@/lib/khmer";
import { can } from "@/lib/menu";
import type { UserRow } from "@/lib/types";

export default function UsersPage() {
  const t = useTranslations();
  const locale = useAppLocale();
  const { data: me } = useMe();
  const router = useRouter();
  const [q, setQ] = useState("");
  const [status, setStatus] = useState(ALL);
  const search = useDebounced(toWesternDigits(q.trim()));
  const list = usePaged<UserRow>("users", "/api/v1/users", {
    q: search,
    isActive: status === ALL ? undefined : status,
  });
  const rows = list.data?.pages.flatMap((p) => p.items) ?? [];

  return (
    <>
      <PageHeader
        title={t("users.title")}
        actions={can(me, "USER_MANAGE") && (
          <Button asChild><Link href="/users/new"><Plus />{t("users.new")}</Link></Button>
        )}
      />
      <div className="grid gap-2 sm:flex">
        <div className="relative sm:w-72">
          <Search className="text-muted-foreground absolute top-1/2 left-2.5 size-4 -translate-y-1/2" />
          <Input className="pl-8" placeholder={t("users.searchPlaceholder")} value={q}
            onChange={(e) => setQ(e.target.value)} aria-label={t("common.search")} />
        </div>
        <StatusFilter value={status} onChange={setStatus} />
      </div>

      <Card className="py-0">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>{t("users.displayName")}</TableHead>
              <TableHead className="hidden sm:table-cell">{t("users.username")}</TableHead>
              <TableHead className="hidden md:table-cell">{t("users.phone")}</TableHead>
              <TableHead className="text-right">{t("users.status")}</TableHead>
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
            {rows.map((u) => (
              <TableRow key={u.id} className="cursor-pointer" onClick={() => router.push(`/users/${u.id}`)}>
                <TableCell>
                  <Link href={`/users/${u.id}`} className="font-medium hover:underline" onClick={(e) => e.stopPropagation()}>
                    {u.displayName}
                  </Link>
                  <div className="text-muted-foreground text-xs sm:hidden">{u.username}</div>
                </TableCell>
                <TableCell className="hidden font-mono text-sm sm:table-cell">{u.username}</TableCell>
                <TableCell className="hidden md:table-cell">{u.phoneMasked ? formatNumber(u.phoneMasked, locale) : "—"}</TableCell>
                <TableCell className="space-x-1 text-right">
                  {u.locked && <Badge variant="destructive"><Lock />{t("users.locked")}</Badge>}
                  <ActiveBadge active={u.active} />
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </Card>
      <LoadMore hasMore={!!list.hasNextPage} loading={list.isFetchingNextPage} onClick={() => list.fetchNextPage()} />
    </>
  );
}
