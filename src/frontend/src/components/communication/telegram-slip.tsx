// req: S6-T09, FR-PAR-001, UC-006 step 1 — the school gives a parent a printed slip with a Telegram link code
"use client";

import { Printer, Send } from "lucide-react";
import { useTranslations } from "next-intl";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { useAppLocale } from "@/hooks/use-me";
import { formatNumber, type Locale } from "@/lib/khmer";
import type { LinkCode } from "@/lib/types";

/** Clock time (hh:mm) in the reader's digits. */
export function formatTime(value: string, locale: Locale): string {
  const d = new Date(value);
  if (Number.isNaN(d.getTime())) return "";
  const pad = (n: number) => String(n).padStart(2, "0");
  return formatNumber(`${pad(d.getHours())}:${pad(d.getMinutes())}`, locale);
}

/**
 * 텔레그램 연결 코드 쪽지. Shows a one-time link code for a parent's login with the two steps to follow, a
 * button that opens the bot, and "Print". The code is kept only in memory and is gone when the dialog closes.
 */
export function TelegramSlipDialog({ name, code, onClose }: { name: string; code: LinkCode | null; onClose: () => void }) {
  const t = useTranslations();
  const ts = useTranslations("communication.slip");
  const locale = useAppLocale();
  const bot = code?.botUsername ? `@${code.botUsername}` : "";
  return (
    <Dialog open={code !== null} onOpenChange={(open) => { if (!open) onClose(); }}>
      <DialogContent className="print:shadow-none">
        <DialogHeader>
          <DialogTitle>{ts("title")}</DialogTitle>
          <DialogDescription>{ts("body", { name })}</DialogDescription>
        </DialogHeader>
        {code && (
          <div className="space-y-3">
            <div className="bg-muted rounded-lg p-4 text-center">
              <code className="font-mono text-3xl font-semibold tracking-[0.3em] select-all" data-testid="link-code">
                {code.code}
              </code>
              <p className="text-muted-foreground mt-1 text-sm">
                {ts("validUntil", { time: formatTime(code.expiresAt, locale) })}
              </p>
            </div>
            <ol className="list-decimal space-y-1 ps-5 text-sm">
              <li>{ts("step1", { bot })}</li>
              <li>{ts("step2")}</li>
            </ol>
          </div>
        )}
        <DialogFooter className="print:hidden">
          <Button variant="outline" onClick={() => window.print()}><Printer />{ts("print")}</Button>
          {code?.link && (
            <Button variant="outline" asChild>
              <a href={code.link} target="_blank" rel="noopener noreferrer"><Send />{ts("openBot")}</a>
            </Button>
          )}
          <Button onClick={onClose}>{t("common.close")}</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
