// req: FR-CLS-003 (class roster: enroll, move, repeater), FR-CLS-004 (drop-out), API-CLS-05..08
"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { ArrowRightLeft, EllipsisVertical, Repeat, UserMinus } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { Skeleton } from "@/components/ui/skeleton";
import { useAppLocale } from "@/hooks/use-me";
import { api, ApiError } from "@/lib/api";
import { errorText, toastError } from "@/lib/errors";
import { formatNumber } from "@/lib/khmer";
import type { ClassDetail, ClassStudent } from "@/lib/types";
import { DropOutDialog } from "./drop-out-dialog";
import { EnrollDialog } from "./enroll-dialog";
import { MoveDialog } from "./move-dialog";
import { studentsChanged, useClassStudents } from "./shared";

/** Students of a class. With {@code editable} (CLASS_MANAGE) each row has move / drop-out / repeater actions. */
export function ClassStudents({ cls, editable }: { cls: ClassDetail; editable: boolean }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const students = useClassStudents(cls.id);
  const [moving, setMoving] = useState<ClassStudent | null>(null);
  const [leaving, setLeaving] = useState<ClassStudent | null>(null);

  const repeater = useMutation({
    mutationFn: (s: ClassStudent) =>
      api<ClassStudent[]>(`/api/v1/enrollments/${s.enrollmentId}`, {
        method: "PATCH",
        body: { version: s.version, isRepeater: !s.repeater },
      }),
    onSuccess: (list) => {
      studentsChanged(client, cls.id, list);
      toast.success(t("classes.repeaterSaved"));
    },
    onError: (e) => {
      toastError(e, t);
      if (e instanceof ApiError && (e.code === "VERSION_CONFLICT" || e.code === "ENROLLMENT_NOT_ACTIVE")) {
        studentsChanged(client, cls.id);
      }
    },
  });

  const rows = students.data ?? [];
  return (
    <div className="space-y-3">
      {editable && <div className="flex justify-end"><EnrollDialog cls={cls} /></div>}
      <Card className="gap-0 py-0">
        <ul className="divide-y">
          {students.isPending && Array.from({ length: 5 }, (_, i) => (
            <li key={i} className="p-3"><Skeleton className="h-10 w-full" /></li>
          ))}
          {students.isError && <li className="text-destructive p-6 text-center">{errorText(students.error, t)}</li>}
          {students.isSuccess && rows.length === 0 && (
            <li className="text-muted-foreground p-6 text-center">{t("classes.noStudents")}</li>
          )}
          {rows.map((s, i) => (
            <li key={s.enrollmentId} className="flex min-h-14 items-center gap-3 px-3 py-2">
              <span className="text-muted-foreground w-7 shrink-0 text-right text-sm tabular-nums">
                {formatNumber(i + 1, locale)}
              </span>
              <div className="min-w-0 flex-1">
                <div className="flex flex-wrap items-center gap-2">
                  <span className="font-medium">{s.nameKh}</span>
                  {s.gender === "F" && <Badge variant="outline">{t("classes.female")}</Badge>}
                  {s.repeater && <Badge variant="secondary">{t("classes.repeater")}</Badge>}
                </div>
                <div className="text-muted-foreground truncate text-xs">
                  {formatNumber(s.studentCode, locale)}{s.nameLatin ? ` · ${s.nameLatin}` : ""}
                </div>
              </div>
              {editable && (
                <DropdownMenu>
                  <DropdownMenuTrigger asChild>
                    <Button variant="ghost" size="icon-lg" aria-label={t("classes.studentActions", { name: s.nameKh })}>
                      <EllipsisVertical />
                    </Button>
                  </DropdownMenuTrigger>
                  <DropdownMenuContent align="end">
                    <DropdownMenuItem onSelect={() => setMoving(s)}>
                      <ArrowRightLeft />{t("classes.move")}
                    </DropdownMenuItem>
                    <DropdownMenuItem onSelect={() => repeater.mutate(s)} disabled={repeater.isPending}>
                      <Repeat />{s.repeater ? t("classes.unmarkRepeater") : t("classes.markRepeater")}
                    </DropdownMenuItem>
                    <DropdownMenuSeparator />
                    <DropdownMenuItem variant="destructive" onSelect={() => setLeaving(s)}>
                      <UserMinus />{t("classes.dropOut")}
                    </DropdownMenuItem>
                  </DropdownMenuContent>
                </DropdownMenu>
              )}
            </li>
          ))}
        </ul>
      </Card>
      {editable && (
        <>
          <MoveDialog cls={cls} student={moving} onClose={() => setMoving(null)} />
          <DropOutDialog classId={cls.id} student={leaving} onClose={() => setLeaving(null)} />
        </>
      )}
    </div>
  );
}
