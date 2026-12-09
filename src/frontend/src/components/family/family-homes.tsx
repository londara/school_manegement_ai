// req: S5-T10, FR-PAR-002/003, API-PAR-01/05, NFR-USE-03 — the parent's home (child switcher, then the child) and
// the student's home (themself only).
"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { UserRound } from "lucide-react";
import { useTranslations } from "next-intl";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { Card } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import { useAppLocale } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { errorText } from "@/lib/errors";
import type { FamilyChild, StudentHome } from "@/lib/types";
import { cn } from "@/lib/utils";
import { ChildHome } from "./child-home";

function Heading({ title, body }: { title: string; body?: string }) {
  return (
    <div className="space-y-1">
      <h1 className="text-2xl font-semibold tracking-tight">{title}</h1>
      {body && <p className="text-muted-foreground text-sm">{body}</p>}
    </div>
  );
}

/** /my-children: the parent's children; with more than one, large buttons switch between them (?child=). */
export function ParentHome() {
  const t = useTranslations();
  const locale = useAppLocale();
  const router = useRouter();
  const pathname = usePathname();
  const params = useSearchParams();
  const children = useQuery({
    queryKey: ["family-children"],
    queryFn: () => api<FamilyChild[]>("/api/v1/me/children"),
    retry: false,
  });
  const list = children.data ?? [];
  const chosen = list.find((c) => c.studentId === params.get("child")) ?? list[0];
  const pick = (id: string) => router.replace(`${pathname}?child=${id}`);

  return (
    <div className="mx-auto w-full max-w-2xl space-y-4">
      <Heading title={t("nav.myChildren")} body={t("family.parentBody")} />
      {children.isPending && <Skeleton className="h-12 w-full rounded-xl" />}
      {children.isError && (
        <Card className="p-6 text-center"><p className="text-destructive">{errorText(children.error, t)}</p></Card>
      )}
      {children.isSuccess && list.length === 0 && (
        <Card className="items-center gap-3 p-8 text-center">
          <UserRound className="text-muted-foreground size-10" aria-hidden />
          <p className="text-muted-foreground">{t("family.noChildren")}</p>
        </Card>
      )}
      {list.length > 1 && (
        <div role="group" aria-label={t("family.chooseChild")} className="flex gap-2 overflow-x-auto pb-1">
          {list.map((c) => {
            const active = c.studentId === chosen?.studentId;
            return (
              <button key={c.studentId} type="button" aria-pressed={active} onClick={() => pick(c.studentId)}
                className={cn("focus-visible:ring-ring/50 min-h-12 shrink-0 rounded-xl border px-4 py-2 text-left outline-none focus-visible:ring-3",
                  active ? "bg-primary text-primary-foreground border-primary" : "bg-card hover:bg-muted")}>
                <span className="block font-medium">{c.nameKh}</span>
                <span className={cn("block text-xs", active ? "text-primary-foreground/80" : "text-muted-foreground")}>
                  {c.placement?.className ?? (locale === "en" ? c.nameLatin : "") ?? ""}
                </span>
              </button>
            );
          })}
        </div>
      )}
      {chosen && (
        <>
          {list.length === 1 && <h2 className="text-xl font-semibold">{chosen.nameKh}</h2>}
          <ChildHome key={chosen.studentId} studentId={chosen.studentId} />
        </>
      )}
    </div>
  );
}

/** /my-results: the student's own summary, attendance and report books. */
export function StudentHomeView() {
  const t = useTranslations();
  const client = useQueryClient();
  const home = useQuery({
    queryKey: ["family-student"],
    // the answer already holds the summary: the child screen uses it instead of asking again (mobile data)
    queryFn: async () => {
      const data = await api<StudentHome>("/api/v1/me/student");
      client.setQueryData(["family-summary", data.summary.child.studentId], data.summary);
      return data;
    },
    retry: false,
  });
  const child = home.data?.summary.child;
  return (
    <div className="mx-auto w-full max-w-2xl space-y-4">
      <Heading title={t("nav.myResults")} body={child?.nameKh} />
      {home.isPending && <Skeleton className="h-28 w-full rounded-xl" />}
      {home.isError && (
        <Card className="p-6 text-center"><p className="text-destructive">{errorText(home.error, t)}</p></Card>
      )}
      {child && <ChildHome studentId={child.studentId} />}
    </div>
  );
}
