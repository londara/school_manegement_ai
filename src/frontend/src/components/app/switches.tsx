// req: NFR-USE-01 (language switch), NFR-USE-04 (light / dark)
"use client";

import { Languages, Monitor, Moon, Sun } from "lucide-react";
import { useTranslations } from "next-intl";
import { useTheme } from "next-themes";
import { Button } from "@/components/ui/button";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuRadioGroup,
  DropdownMenuRadioItem,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { useAppLocale } from "@/hooks/use-me";
import type { Locale } from "@/lib/khmer";
import { setLocale } from "@/lib/locale-store";

/** Khmer / English switch. {@code onChange} lets the caller also save the choice to the profile. */
export function LanguageSwitch({ onChange }: { onChange?: (locale: Locale) => void }) {
  const t = useTranslations("common");
  const locale = useAppLocale();
  const choose = (value: string) => {
    const next = value as Locale;
    if (next === locale) return;
    setLocale(next);
    onChange?.(next);
  };
  return (
    <DropdownMenu>
      <DropdownMenuTrigger asChild>
        <Button variant="ghost" size="sm" aria-label={t("language")}>
          <Languages />
          <span className="text-sm">{locale === "km" ? "ខ្មែរ" : "EN"}</span>
        </Button>
      </DropdownMenuTrigger>
      <DropdownMenuContent align="end">
        <DropdownMenuRadioGroup value={locale} onValueChange={choose}>
          <DropdownMenuRadioItem value="km" lang="km">ភាសាខ្មែរ</DropdownMenuRadioItem>
          <DropdownMenuRadioItem value="en" lang="en">English</DropdownMenuRadioItem>
        </DropdownMenuRadioGroup>
      </DropdownMenuContent>
    </DropdownMenu>
  );
}

/** Light / dark / system theme switch. */
export function ThemeSwitch() {
  const t = useTranslations("common");
  const { theme, setTheme } = useTheme();
  return (
    <DropdownMenu>
      <DropdownMenuTrigger asChild>
        <Button variant="ghost" size="icon-sm" aria-label={t("theme")}>
          <Sun className="dark:hidden" />
          <Moon className="hidden dark:block" />
        </Button>
      </DropdownMenuTrigger>
      <DropdownMenuContent align="end">
        <DropdownMenuRadioGroup value={theme ?? "system"} onValueChange={setTheme}>
          <DropdownMenuRadioItem value="light"><Sun />{t("light")}</DropdownMenuRadioItem>
          <DropdownMenuRadioItem value="dark"><Moon />{t("dark")}</DropdownMenuRadioItem>
          <DropdownMenuRadioItem value="system"><Monitor />{t("system")}</DropdownMenuRadioItem>
        </DropdownMenuRadioGroup>
      </DropdownMenuContent>
    </DropdownMenu>
  );
}
