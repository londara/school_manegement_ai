// req: S1-T14, NFR-USE-03 (phone-first), NFR-USE-04, NFR-USE-02 / QA C-2 (WCAG 2.4.1: main landmark and h1)
"use client";

import { School } from "lucide-react";
import { useTranslations } from "next-intl";
import type { ReactNode } from "react";
import { LanguageSwitch, ThemeSwitch } from "@/components/app/switches";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";

/** Centered card used by the login and password pages: the page's main landmark, with the title as its h1. */
export function AuthFrame({ title, description, children }: {
  title: string;
  description: string;
  children: ReactNode;
}) {
  const t = useTranslations("app");
  return (
    <main className="from-primary/10 via-background to-background relative flex min-h-svh flex-col items-center justify-center bg-gradient-to-b p-4">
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
          {/* the only heading of the page (axe bypass: a page needs a heading, landmark or skip link) */}
          <CardTitle className="text-xl"><h1>{title}</h1></CardTitle>
          <CardDescription>{description}</CardDescription>
        </CardHeader>
        <CardContent>{children}</CardContent>
      </Card>
    </main>
  );
}
