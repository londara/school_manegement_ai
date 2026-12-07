// req: FR-AUTH-008 — menu items for later sprints open this placeholder instead of a 404.
"use client";

import { Hourglass } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useParams } from "next/navigation";
import { MenuIcon } from "@/components/app/menu-icon";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { useAppLocale, useMe } from "@/hooks/use-me";
import { formatNumber } from "@/lib/khmer";
import { menuFor } from "@/lib/menu";

export default function SoonPage() {
  const t = useTranslations();
  const locale = useAppLocale();
  const { feature } = useParams<{ feature: string }>();
  const { data: me } = useMe();
  const item = me && menuFor(me).flatMap((g) => g.items).find((i) => i.href === `/soon/${feature}`);

  return (
    <Card className="mx-auto max-w-lg">
      <CardContent className="flex flex-col items-center gap-4 py-10 text-center">
        <div className="bg-primary/10 text-primary flex size-14 items-center justify-center rounded-2xl">
          {item ? <MenuIcon name={item.icon} className="size-7" /> : <Hourglass className="size-7" />}
        </div>
        {item && <div className="text-xl font-semibold">{t(`nav.${item.key}`)}</div>}
        <div className="font-medium">{t("soon.title")}</div>
        {item?.sprint && (
          <p className="text-muted-foreground text-sm">{t("soon.body", { n: formatNumber(item.sprint, locale) })}</p>
        )}
        <Button asChild variant="outline"><Link href="/">{t("common.back")}</Link></Button>
      </CardContent>
    </Card>
  );
}
