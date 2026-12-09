// req: S6-T10, FR-PAR-001, UC-006, API-COM-06/07 — link my Telegram (code or button that opens the bot), see that
//      it is linked, unlink
"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { CheckCircle2, LoaderCircle, RefreshCw, Send, Unlink } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { ConfirmButton } from "@/components/app/dialogs";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardFooter, CardHeader, CardTitle } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import { useAppLocale } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { errorText, toastError } from "@/lib/errors";
import { formatDate } from "@/lib/khmer";
import type { LinkCode, LinkStatus } from "@/lib/types";

export const TELEGRAM_KEY = ["me", "telegram"] as const;

/**
 * 내 텔레그램 연결 카드. Not linked: "Link Telegram" makes a 6-digit code (10 minutes) with a button that opens
 * the bot with the code filled in; while the code is shown the card checks every few seconds whether the bot has
 * linked the account. Linked: since when, and "Unlink" (asks first).
 */
export function TelegramLinkCard() {
  const t = useTranslations();
  const tt = useTranslations("communication.telegram");
  const locale = useAppLocale();
  const client = useQueryClient();
  const [code, setCode] = useState<LinkCode | null>(null);
  const status = useQuery({
    queryKey: TELEGRAM_KEY,
    queryFn: () => api<LinkStatus>("/api/v1/me/telegram"),
    // while a code is waiting to be sent, look for the link now and then (cheap: one row by key)
    refetchInterval: (q) => (code && !q.state.data?.linked ? 5_000 : false),
  });
  const linked = status.data?.linked ?? false;
  const makeCode = useMutation({
    mutationFn: () => api<LinkCode>("/api/v1/me/telegram/link-code", { method: "POST" }),
    onSuccess: setCode,
    onError: (e) => toastError(e, t),
  });
  const unlink = useMutation({
    mutationFn: () => api<void>("/api/v1/me/telegram", { method: "DELETE" }),
    onSuccess: () => {
      setCode(null);
      toast.success(tt("unlinked"));
      client.invalidateQueries({ queryKey: TELEGRAM_KEY });
    },
    onError: (e) => toastError(e, t),
  });
  const bot = (code?.botUsername ?? status.data?.botUsername) ? `@${code?.botUsername ?? status.data?.botUsername}` : "";

  return (
    <Card>
      <CardHeader className="flex flex-row items-center justify-between gap-2">
        <CardTitle className="flex items-center gap-2"><Send className="size-4" />{tt("title")}</CardTitle>
        {linked && <Badge><CheckCircle2 />{tt("linked")}</Badge>}
      </CardHeader>
      <CardContent className="space-y-3 text-sm">
        {status.isPending && <Skeleton className="h-10 w-full" />}
        {status.isError && <p className="text-destructive">{errorText(status.error, t)}</p>}
        {status.isSuccess && (linked
          ? <p>{tt("linkedSince", { date: formatDate(status.data.linkedAt, locale) })}</p>
          : <p className="text-muted-foreground">{tt("notLinked")}</p>)}
        {!linked && code && (
          <div className="bg-muted space-y-2 rounded-lg p-3 text-center">
            <code className="block font-mono text-3xl font-semibold tracking-[0.3em] select-all" data-testid="my-link-code">
              {code.code}
            </code>
            <p className="text-muted-foreground text-xs">{tt("codeHint", { bot })}</p>
          </div>
        )}
      </CardContent>
      {status.isSuccess && (
        <CardFooter className="flex flex-wrap gap-2">
          {linked ? (
            <ConfirmButton destructive title={tt("confirmUnlink")} onConfirm={() => unlink.mutate()}
              trigger={<Button variant="outline" disabled={unlink.isPending}><Unlink />{tt("unlink")}</Button>} />
          ) : code ? (
            <>
              {code.link && (
                <Button asChild className="flex-1">
                  <a href={code.link} target="_blank" rel="noopener noreferrer"><Send />{tt("openBot")}</a>
                </Button>
              )}
              <Button variant="outline" onClick={() => status.refetch()} disabled={status.isFetching}>
                {status.isFetching ? <LoaderCircle className="animate-spin" /> : <CheckCircle2 />}{tt("check")}
              </Button>
              <Button variant="ghost" onClick={() => makeCode.mutate()} disabled={makeCode.isPending}>
                <RefreshCw />{tt("newCode")}
              </Button>
            </>
          ) : (
            <Button className="w-full sm:w-auto" onClick={() => makeCode.mutate()} disabled={makeCode.isPending}>
              {makeCode.isPending ? <LoaderCircle className="animate-spin" /> : <Send />}{tt("getCode")}
            </Button>
          )}
        </CardFooter>
      )}
    </Card>
  );
}
