// req: S1-T14, NFR-USE-03 (phone-first), NFR-USE-04
"use client";

import { School } from "lucide-react";
import { useTranslations } from "next-intl";
import type { ReactNode } from "react";
import { LanguageSwitch, ThemeSwitch } from "@/components/app/switches";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";

/** Centered card used by the login and password pages. */
export function AuthFrame({ title, description, children }: {
  title: string;
  description: string;
  children: ReactNode;
}) {
  const t = useTranslations("app");
  return (
    <div className="from-primary/10 via-background to-background relative flex min-h-svh flex-col items-center justify-center bg-gradient-to-b p-4">
      <div className="absolute top-3 right-3 flex gap-1">
        <LanguageSwitch />
        <ThemeSwitch />
      </div>
      <div className="mb-6 flex flex-col items-center gap-2 text-center">
        <div className="bg-primary text-primary-foreground flex size-12 items-center justify-center rounded-xl shadow-sm">
          <School className="size-6" />
        </div>
        <div className="text-lg font-semibold">{t("name")}</div>
        <div className="text-muted-foreground max-w-xs text-sm">{t("tagline")}</div>
      </div>
      <Card className="w-full max-w-sm">
        <CardHeader>
          <CardTitle className="text-xl">{title}</CardTitle>
          <CardDescription>{description}</CardDescription>
        </CardHeader>
        <CardContent>{children}</CardContent>
      </Card>
    </div>
  );
}
