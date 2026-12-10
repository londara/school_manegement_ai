// req: S1-T14, FR-AUTH-008 (home shows the user's roles and their menu as quick links), FR-RPT-001 (school dashboard, S7-T11)
"use client";

import { ArrowRight } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { MenuIcon } from "@/components/app/menu-icon";
import { PageHeader } from "@/components/app/page-header";
import { callerSchool } from "@/components/app/role-fields";
import { SchoolDashboard } from "@/components/reports/school-dashboard";
import { Badge } from "@/components/ui/badge";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { useAppLocale, useMe } from "@/hooks/use-me";
import { formatNumber } from "@/lib/khmer";
import { menuFor } from "@/lib/menu";

export default function HomePage() {
  const t = useTranslations();
  const locale = useAppLocale();
  const { data: me } = useMe();
  if (!me) return null;

  const links = menuFor(me).flatMap((g) => g.items).filter((i) => i.href !== "/");
  const homeSchool = me.permissions.includes("REPORT_VIEW_SCHOOL") ? callerSchool(me) : undefined;
  const scopeText = (type: string, id: string | null) =>
    t(`home.scope.${type}` as "home.scope.SYSTEM", { id: id ? formatNumber(id, locale) : "" });

  return (
    <>
      <PageHeader title={t("home.welcome", { name: me.displayName })} />

      {/* S7-T11: the director (and school admin) sees the school dashboard on the home page */}
      {homeSchool && <SchoolDashboard schoolId={homeSchool} />}

      <Card>
        <CardHeader>
          <CardTitle>{t("home.yourRoles")}</CardTitle>
        </CardHeader>
        <CardContent className="flex flex-wrap gap-2">
          {me.roles.length === 0 && <p className="text-muted-foreground text-sm">{t("home.noRole")}</p>}
          {me.roles.map((r) => (
            <Badge key={`${r.code}-${r.scopeId}`} variant="secondary" className="h-auto gap-1.5 py-1 text-sm">
              <span className="font-medium">{locale === "km" ? r.nameKh : r.nameEn}</span>
              <span className="text-muted-foreground">· {scopeText(r.scopeType, r.scopeId)}</span>
            </Badge>
          ))}
        </CardContent>
      </Card>

      {links.length > 0 && (
        <section className="space-y-3">
          <h2 className="text-lg font-semibold">{t("home.quickLinks")}</h2>
          <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
            {links.map((item) => (
              <Link key={item.key} href={item.href} className="group focus-visible:outline-none">
                <Card className="group-hover:border-primary/50 group-focus-visible:ring-ring/50 h-full transition-colors group-focus-visible:ring-3">
                  <CardHeader className="flex flex-row items-center gap-3">
                    <div className="bg-primary/10 text-primary flex size-10 shrink-0 items-center justify-center rounded-lg">
                      <MenuIcon name={item.icon} className="size-5" />
                    </div>
                    <div className="min-w-0 flex-1 space-y-1">
                      <CardTitle className="truncate">{t(`nav.${item.key}`)}</CardTitle>
                      {item.sprint && (
                        <CardDescription>
                          {t("home.comingSoon")} · {t("nav.sprint", { n: formatNumber(item.sprint, locale) })}
                        </CardDescription>
                      )}
                    </div>
                    <ArrowRight className="text-muted-foreground size-4 transition-transform group-hover:translate-x-0.5" />
                  </CardHeader>
                </Card>
              </Link>
            ))}
          </div>
        </section>
      )}
    </>
  );
}
