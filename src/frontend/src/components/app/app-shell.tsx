// req: S1-T14, FR-AUTH-005 (logout), FR-AUTH-008 (role-based menu), NFR-USE-03 (phone-first)
"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { ChevronsUpDown, LogOut, MonitorSmartphone, School, UserRound } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { useEffect, type ReactNode } from "react";
import { MenuIcon } from "@/components/app/menu-icon";
import { NotificationBell } from "@/components/communication/notification-bell";
import { LanguageSwitch, ThemeSwitch } from "@/components/app/switches";
import { Avatar, AvatarFallback } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import {
  Sidebar,
  SidebarContent,
  SidebarFooter,
  SidebarGroup,
  SidebarGroupLabel,
  SidebarHeader,
  SidebarInset,
  SidebarMenu,
  SidebarMenuBadge,
  SidebarMenuButton,
  SidebarMenuItem,
  SidebarProvider,
  SidebarRail,
  SidebarTrigger,
  useSidebar,
} from "@/components/ui/sidebar";
import { Skeleton } from "@/components/ui/skeleton";
import { ME_KEY, useAppLocale, useMe } from "@/hooks/use-me";
import { api, ApiError, LOGIN_REQUIRED } from "@/lib/api";
import { errorText, toastError } from "@/lib/errors";
import { formatNumber, type Locale } from "@/lib/khmer";
import { menuFor, type MenuItem } from "@/lib/menu";
import type { Me } from "@/lib/types";

function isActive(pathname: string, href: string) {
  return href === "/" ? pathname === "/" : pathname === href || pathname.startsWith(`${href}/`);
}

function initials(name: string) {
  return name.trim().split(/\s+/).slice(0, 2).map((p) => p[0]).join("").toUpperCase();
}

function NavItem({ item, pathname }: { item: MenuItem; pathname: string }) {
  const t = useTranslations("nav");
  const locale = useAppLocale();
  const { isMobile, setOpenMobile } = useSidebar();
  const label = t(item.key);
  return (
    <SidebarMenuItem>
      <SidebarMenuButton asChild isActive={isActive(pathname, item.href)} tooltip={label}>
        <Link href={item.href} onClick={() => isMobile && setOpenMobile(false)}>
          <MenuIcon name={item.icon} />
          <span>{label}</span>
        </Link>
      </SidebarMenuButton>
      {item.sprint && (
        <SidebarMenuBadge className="text-muted-foreground font-normal">
          {t("sprint", { n: formatNumber(item.sprint, locale) })}
        </SidebarMenuBadge>
      )}
    </SidebarMenuItem>
  );
}

function UserMenu({ me }: { me: Me }) {
  const t = useTranslations("nav");
  const router = useRouter();
  const client = useQueryClient();
  const logout = useMutation({
    mutationFn: (everywhere: boolean) =>
      api<void>(everywhere ? "/api/v1/auth/logout-all" : "/api/v1/auth/logout", { method: "POST" }),
    onSettled: () => {
      client.clear();
      router.replace("/login");
    },
  });
  return (
    <SidebarMenu>
      <SidebarMenuItem>
        <DropdownMenu>
          <DropdownMenuTrigger asChild>
            <SidebarMenuButton size="lg" className="data-[state=open]:bg-sidebar-accent">
              <Avatar className="size-8 rounded-lg">
                <AvatarFallback className="rounded-lg">{initials(me.displayName)}</AvatarFallback>
              </Avatar>
              <div className="grid flex-1 text-left text-sm leading-tight">
                <span className="truncate font-medium">{me.displayName}</span>
                <span className="text-muted-foreground truncate text-xs">{me.username}</span>
              </div>
              <ChevronsUpDown className="ml-auto size-4" />
            </SidebarMenuButton>
          </DropdownMenuTrigger>
          <DropdownMenuContent side="top" align="start" className="w-(--radix-dropdown-menu-trigger-width) min-w-56">
            <DropdownMenuLabel className="font-normal">
              <div className="font-medium">{me.displayName}</div>
              <div className="text-muted-foreground text-xs">{me.username}</div>
            </DropdownMenuLabel>
            <DropdownMenuSeparator />
            <DropdownMenuItem asChild>
              <Link href="/me"><UserRound />{t("profile")}</Link>
            </DropdownMenuItem>
            <DropdownMenuSeparator />
            <DropdownMenuItem onSelect={() => logout.mutate(false)}>
              <LogOut />{t("logout")}
            </DropdownMenuItem>
            <DropdownMenuItem variant="destructive" onSelect={() => logout.mutate(true)}>
              <MonitorSmartphone />{t("logoutAll")}
            </DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>
      </SidebarMenuItem>
    </SidebarMenu>
  );
}

function AppSidebar({ me }: { me: Me }) {
  const t = useTranslations();
  const pathname = usePathname();
  const groups = menuFor(me);
  return (
    <Sidebar collapsible="icon">
      <SidebarHeader>
        <SidebarMenu>
          <SidebarMenuItem>
            <SidebarMenuButton size="lg" asChild>
              <Link href="/">
                <div className="bg-primary text-primary-foreground flex aspect-square size-8 items-center justify-center rounded-lg">
                  <School className="size-4" />
                </div>
                <div className="grid flex-1 text-left leading-tight">
                  <span className="truncate font-semibold">{t("app.name")}</span>
                  <span className="text-muted-foreground truncate text-xs">{t("app.tagline")}</span>
                </div>
              </Link>
            </SidebarMenuButton>
          </SidebarMenuItem>
        </SidebarMenu>
      </SidebarHeader>
      <SidebarContent>
        {groups.map((g) => (
          <SidebarGroup key={g.key}>
            <SidebarGroupLabel>{t(`nav.groups.${g.key}`)}</SidebarGroupLabel>
            <SidebarMenu>
              {g.items.map((item) => <NavItem key={item.key} item={item} pathname={pathname} />)}
            </SidebarMenu>
          </SidebarGroup>
        ))}
      </SidebarContent>
      <SidebarFooter>
        <UserMenu me={me} />
      </SidebarFooter>
      <SidebarRail />
    </Sidebar>
  );
}

function ShellSkeleton() {
  return (
    <div className="flex min-h-svh">
      <div className="bg-sidebar hidden w-64 flex-col gap-3 border-r p-4 md:flex">
        <Skeleton className="h-10 w-full" />
        {Array.from({ length: 6 }, (_, i) => <Skeleton key={i} className="h-8 w-full" />)}
      </div>
      <div className="flex-1 space-y-4 p-6">
        <Skeleton className="h-8 w-48" />
        <Skeleton className="h-32 w-full" />
      </div>
    </div>
  );
}

/**
 * Layout for every logged-in page: checks the session, forces the first-login password change,
 * and shows the menu the user's roles allow. The backend still checks every request.
 */
export function AppShell({ children }: { children: ReactNode }) {
  const t = useTranslations("common");
  const tn = useTranslations("nav");
  const router = useRouter();
  const me = useMe();
  const client = useQueryClient();
  const mustChange = me.data?.mustChangePassword;

  useEffect(() => {
    if (mustChange) router.replace("/change-password");
  }, [mustChange, router]);

  const saveLanguage = (locale: Locale) =>
    api<Me>("/api/v1/me", { method: "PATCH", body: { preferredLanguage: locale } })
      .then((updated) => client.setQueryData(ME_KEY, updated))
      .catch((e) => toastError(e, t));

  if (me.isPending || mustChange) return <ShellSkeleton />;
  if (me.isError) {
    // The query cache already sends login-required errors to the login page.
    if (me.error instanceof ApiError && LOGIN_REQUIRED.has(me.error.code)) return <ShellSkeleton />;
    return (
      <div className="flex min-h-svh flex-col items-center justify-center gap-4 p-6 text-center">
        <p className="text-muted-foreground max-w-md">{errorText(me.error, t)}</p>
        <Button onClick={() => me.refetch()}>{t("retry")}</Button>
      </div>
    );
  }

  return (
    <SidebarProvider>
      <AppSidebar me={me.data} />
      <SidebarInset>
        <header className="bg-background/80 sticky top-0 z-10 flex h-14 shrink-0 print:hidden items-center gap-2 border-b px-4 backdrop-blur">
          <SidebarTrigger className="-ml-1" aria-label={tn("openMenu")} />
          <div className="ml-auto flex items-center gap-1">
            <NotificationBell />
            <LanguageSwitch onChange={saveLanguage} />
            <ThemeSwitch />
          </div>
        </header>
        <div className="mx-auto w-full max-w-6xl flex-1 space-y-6 p-4 md:p-6">{children}</div>
      </SidebarInset>
    </SidebarProvider>
  );
}
