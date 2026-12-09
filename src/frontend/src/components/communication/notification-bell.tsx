// req: S6-T09/T10, FR-COM-002, API-COM-04/05 (in-app notifications, unread count, mark read)
"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Bell, CheckCheck, Megaphone } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { Button } from "@/components/ui/button";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { useAppLocale } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { toastError } from "@/lib/errors";
import { formatDate, formatNumber } from "@/lib/khmer";
import type { NotificationPage } from "@/lib/types";

export const NOTIFICATIONS_KEY = ["notifications"] as const;

/** Unread count shown on the bell: "99+" above 99 (the API caps it). */
export function badgeText(n: number, locale: "km" | "en"): string {
  return n > 98 ? `${formatNumber(99, locale)}+` : formatNumber(n, locale);
}

/**
 * The bell in the top bar: my latest notifications, the unread count (notifications and new announcements),
 * and "mark all as read". Refreshed when the window gets focus and every 5 minutes (cheap: one indexed query).
 */
export function NotificationBell() {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const page = useQuery({
    queryKey: NOTIFICATIONS_KEY,
    queryFn: () => api<NotificationPage>("/api/v1/me/notifications", { query: { limit: 10 } }),
    refetchInterval: 5 * 60_000,
    refetchOnWindowFocus: true,
  });
  const markAll = useMutation({
    mutationFn: () => api<void>("/api/v1/me/notifications/read", { method: "POST", body: { all: true } }),
    onSuccess: () => client.invalidateQueries({ queryKey: NOTIFICATIONS_KEY }),
    onError: (e) => toastError(e, t),
  });
  const markOne = useMutation({
    mutationFn: (id: string) =>
      api<void>("/api/v1/me/notifications/read", { method: "POST", body: { ids: [Number(id)] } }),
    onSuccess: () => client.invalidateQueries({ queryKey: NOTIFICATIONS_KEY }),
    onError: (e) => toastError(e, t),
  });
  const data = page.data;
  const total = (data?.unread ?? 0) + (data?.announcements ?? 0);
  const label = total > 0
    ? `${t("communication.bell.label")} (${t("communication.bell.unread", { n: badgeText(total, locale) })})`
    : t("communication.bell.label");

  return (
    <DropdownMenu>
      <DropdownMenuTrigger asChild>
        <Button variant="ghost" size="icon" className="relative" aria-label={label}>
          <Bell />
          {total > 0 && (
            <span data-testid="bell-count"
              className="bg-destructive text-destructive-foreground absolute -top-0.5 -right-0.5 flex h-4 min-w-4 items-center justify-center rounded-full px-1 text-[10px] leading-none font-medium">
              {badgeText(total, locale)}
            </span>
          )}
        </Button>
      </DropdownMenuTrigger>
      <DropdownMenuContent align="end" className="w-80 max-w-[calc(100vw-2rem)]">
        <DropdownMenuLabel className="flex items-center justify-between gap-2">
          <span>{t("communication.bell.label")}</span>
          {total > 0 && (
            <Button variant="ghost" size="sm" className="h-7" disabled={markAll.isPending}
              onClick={(e) => { e.preventDefault(); markAll.mutate(); }}>
              <CheckCheck />{t("communication.bell.markAll")}
            </Button>
          )}
        </DropdownMenuLabel>
        <DropdownMenuSeparator />
        {(data?.announcements ?? 0) > 0 && (
          <DropdownMenuItem asChild>
            <Link href="/announcements" className="font-medium">
              <Megaphone />{t("communication.bell.newAnnouncements", { n: badgeText(data!.announcements, locale) })}
            </Link>
          </DropdownMenuItem>
        )}
        {data && data.items.length === 0 && data.announcements === 0 && (
          <p className="text-muted-foreground px-2 py-6 text-center text-sm">{t("communication.bell.none")}</p>
        )}
        <div className="max-h-80 overflow-y-auto">
          {data?.items.map((n) => (
            <DropdownMenuItem key={n.id} className="flex flex-col items-start gap-0.5 whitespace-normal"
              onSelect={() => { if (!n.read) markOne.mutate(n.id); }}>
              <span className={n.read ? "text-muted-foreground" : "font-medium"}>{n.message}</span>
              <span className="text-muted-foreground text-xs">{formatDate(n.createdAt, locale)}</span>
            </DropdownMenuItem>
          ))}
        </div>
        <DropdownMenuSeparator />
        <DropdownMenuItem asChild>
          <Link href="/announcements"><Megaphone />{t("communication.bell.allAnnouncements")}</Link>
        </DropdownMenuItem>
      </DropdownMenuContent>
    </DropdownMenu>
  );
}
